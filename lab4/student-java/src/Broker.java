import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * Клиент брокера сообщений стенда {@code harness.py}. Через брокер Map- и
 * Reduce-воркеры обмениваются данными в распределённом MapReduce.
 *
 * <p>Map-воркер получает пачки заказов из очереди {@code map_chunks}, публикует
 * вклады в журнал {@code shuffle}, отправляет битые строки в DLQ и подтверждает
 * обработку пачек. Reduce-воркер читает свою партицию журнала, сохраняет позицию
 * чтения и отправляет итоговые суммы по категориям.</p>
 *
 * <p>Каждый экземпляр обслуживает одно TCP-соединение и предназначен для одного
 * воркера. При обрыве связи неподтверждённая пачка может быть выдана повторно.
 * Уже записанные вклады сохраняются в журнале. Переподключение Map-воркера
 * выполняет {@code Main}.</p>
 */
final class Broker implements AutoCloseable {
    /**
     * Пачка исходных заказов, выданная Map-воркеру.
     *
     * @param tag тег текущей попытки доставки. Меняется при повторной выдаче
     *            пачки и используется для {@link Broker#ack(long)}
     * @param id постоянный идентификатор пачки, например {@code chunk_0042}.
     *           Сохраняется при повторной доставке и пригоден для формирования ключей вкладов
     * @param rows исходные CSV-строки в формате {@code order_id,category,amount,status}.
     *             Могут содержать битые записи, которые нужно отправить в DLQ без изменений
     */
    record Chunk(long tag, @NotNull String id, @NotNull List<@NotNull String> rows) {}

    /**
     * Запись вклада в одной партиции журнала {@code shuffle}.
     *
     * @param offset порядковый номер записи в партиции, начиная с нуля
     * @param key идентификатор вклада, по которому можно распознавать дубликаты
     * @param category категория товара
     * @param value сумма вклада в копейках
     */
    record Record(int offset, @NotNull String key, @NotNull String category, long value) {}

    /** Состояние журнала при чтении очередной пачки записей. */
    enum State {
        /** Получена непустая пачка записей. */
        RECORDS,
        /** Новых записей пока нет, но обработка входных пачек продолжается. */
        WAIT,
        /** Все входные пачки подтверждены, партиция прочитана до конца. */
        EOF
    }

    /**
     * Результат чтения партиции журнала.
     *
     * @param state состояние чтения
     * @param records полученные записи журнала, непустые только при {@link State#RECORDS}
     */
    record Batch(@NotNull State state, @NotNull List<@NotNull Record> records) {}

    private final @NotNull Socket socket;
    private final @NotNull BufferedReader in;
    private final @NotNull BufferedWriter out;

    /**
     * Открывает TCP-соединение с брокером.
     *
     * @param host адрес брокера
     * @param port порт брокера
     * @throws IOException если соединение установить не удалось
     */
    Broker(@NotNull String host, int port) throws IOException {
        socket = new Socket(host, port);
        socket.setTcpNoDelay(true);
        in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
    }

    private @NotNull String request(@NotNull String command) throws IOException {
        out.write(command);
        out.write('\n');
        out.flush();
        @Nullable String reply = in.readLine();
        if (reply == null) throw new EOFException("Брокер закрыл соединение");
        if (reply.startsWith("ERR")) throw new IllegalStateException(reply);
        return reply;
    }

    private static void expect(@NotNull String reply, @NotNull String expected) {
        if (!reply.equals(expected)) throw new IllegalStateException("Ожидалось " + expected + ", получено: " + reply);
    }

    /**
     * Проверяет доступность брокера.
     *
     * @throws IOException при ошибке соединения
     */
    void ping() throws IOException { expect(request("PING"), "PONG"); }

    /**
     * Получает следующую входную пачку из очереди {@code map_chunks}.
     * Если очередь временно пуста, ожидает появления пачки.
     * Перед получением следующей пачки необходимо подтвердить предыдущую.
     *
     * @return выданная пачка или {@code null}, если все входные пачки подтверждены
     * @throws IOException при ошибке соединения
     * @throws InterruptedException если поток прерван во время ожидания
     */
    @Nullable Chunk poll() throws IOException, InterruptedException {
        while (true) {
            String reply = request("POLL map_chunks");
            if (reply.equals("DONE")) return null;
            if (reply.equals("EMPTY")) { Thread.sleep(5); continue; }
            String[] f = reply.split(" ", 4);
            expect(f[0], "MSG");
            return new Chunk(Long.parseLong(f[1]), f[2], Arrays.asList(f[3].split("\\|", -1)));
        }
    }

    /**
     * Подтверждает полную обработку текущей пачки. Вызывать только после всех
     * необходимых вызовов {@link #append(int, String, String, long)} и {@link #dlq(String)}.
     *
     * @param tag тег текущей попытки доставки из {@link Chunk#tag()}
     * @throws IOException при ошибке соединения
     */
    void ack(long tag) throws IOException { expect(request("ACK map_chunks " + tag), "OK"); }

    /**
     * Отправляет битую строку текущей пачки в очередь ошибок (Dead Letter Queue).
     *
     * @param raw исходная CSV-строка целиком, без изменений
     * @throws IOException при ошибке соединения
     */
    void dlq(@NotNull String raw) throws IOException { expect(request("DLQ " + raw), "OK"); }

    /**
     * Добавляет вклад в заданную партицию журнала {@code shuffle}.
     * Все записи одной категории должны направляться в одну партицию.
     * При повторной доставке пачки на уровне 4 ключ одного и того же вклада
     * должен оставаться постоянным, чтобы Reduce-воркер мог распознать дубликат.
     *
     * @param part номер партиции от 0 до числа партиций минус 1
     * @param key непустой ASCII-идентификатор вклада без пробельных символов и разделителей
     *            {@code ,}, {@code ;}, {@code |}
     * @param category категория товара
     * @param value сумма вклада в копейках
     * @throws IOException при ошибке соединения
     */
    void append(int part, @NotNull String key, @NotNull String category, long value) throws IOException {
        String r = request("APPEND shuffle " + part + " " + key + " " + category + " " + value);
        if (!r.startsWith("OK ")) throw new IllegalStateException(r);
    }

    /**
     * Возвращает сохранённую позицию чтения в партиции журнала.
     *
     * @param part номер партиции
     * @return офсет следующей записи, изначально 0
     * @throws IOException при ошибке соединения
     */
    int offset(int part) throws IOException {
        String[] f = request("OFFSET " + part).split(" ");
        expect(f[0], "OFFSET");
        return Integer.parseInt(f[1]);
    }

    /**
     * Читает пачку последовательных записей заданной партиции журнала.
     * При {@link State#RECORDS} возвращаются записи с указанного офсета.
     * При {@link State#WAIT} следует подождать 5–10 мс и повторить чтение
     * с того же офсета. При {@link State#EOF} чтение завершено.
     *
     * @param part номер партиции
     * @param offset офсет следующей ожидаемой записи
     * @param limit максимальное число записей в пачке, от 1 до 256
     * @return пачка записей и состояние чтения
     * @throws IOException при ошибке соединения
     */
    @NotNull Batch read(int part, int offset, int limit) throws IOException {
        String r = request("READ " + part + " " + offset + " " + limit);
        if (r.equals("WAIT")) return new Batch(State.WAIT, List.of());
        if (r.equals("EOF")) return new Batch(State.EOF, List.of());
        String[] head = r.split(" ", 3);
        expect(head[0], "RECORDS");
        List<Record> records = new ArrayList<>();
        for (String raw : head[2].split(";")) {
            String[] f = raw.split(",", -1);
            records.add(new Record(Integer.parseInt(f[0]), f[1], f[2], Long.parseLong(f[3])));
        }
        if (records.size() != Integer.parseInt(head[1])) throw new IllegalStateException("Неверный размер пачки");
        return new Batch(State.RECORDS, records);
    }

    /**
     * Сохраняет следующую ожидаемую позицию чтения в партиции журнала.
     * Офсет продвигается после каждой обработанной записи, включая дубликаты.
     *
     * @param part номер партиции
     * @param next офсет последней обработанной записи плюс 1
     * @throws IOException при ошибке соединения
     */
    void commit(int part, int next) throws IOException { expect(request("COMMIT " + part + " " + next), "OK"); }

    /**
     * Отправляет итоговую выручку по категории. Вызывается после получения
     * {@link State#EOF} и сохранения позиции чтения в конце партиции,
     * один раз для каждой категории с ненулевой суммой.
     *
     * @param part номер партиции категории
     * @param category категория товара
     * @param total итоговая сумма в копейках
     * @throws IOException при ошибке соединения
     */
    void result(int part, @NotNull String category, long total) throws IOException {
        expect(request("RESULT " + part + " " + category + " " + total), "OK");
    }

    /**
     * Закрывает TCP-соединение с брокером.
     *
     * @throws IOException при ошибке закрытия соединения
     */
    public void close() throws IOException { socket.close(); }
}
