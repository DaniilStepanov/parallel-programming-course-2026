import java.io.*;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.*;

final class Broker implements AutoCloseable {
    record Chunk(long tag, String id, List<String> rows) {}
    record Record(int offset, String key, String category, long value) {}
    enum State { RECORDS, WAIT, EOF }
    record Batch(State state, List<Record> records) {}

    private final Socket socket;
    private final BufferedReader in;
    private final BufferedWriter out;

    Broker(String host, int port) throws IOException {
        socket = new Socket(host, port);
        socket.setTcpNoDelay(true);
        in = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        out = new BufferedWriter(new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
    }

    private String request(String command) throws IOException {
        out.write(command);
        out.write('\n');
        out.flush();
        String reply = in.readLine();
        if (reply == null) throw new EOFException("Брокер закрыл соединение");
        if (reply.startsWith("ERR")) throw new IllegalStateException(reply);
        return reply;
    }

    private static void expect(String reply, String expected) {
        if (!reply.equals(expected)) throw new IllegalStateException("Ожидалось " + expected + ", получено: " + reply);
    }

    void ping() throws IOException { expect(request("PING"), "PONG"); }

    Chunk poll() throws IOException, InterruptedException {
        while (true) {
            String reply = request("POLL map_chunks");
            if (reply.equals("DONE")) return null;
            if (reply.equals("EMPTY")) { Thread.sleep(5); continue; }
            String[] f = reply.split(" ", 4);
            expect(f[0], "MSG");
            return new Chunk(Long.parseLong(f[1]), f[2], Arrays.asList(f[3].split("\\|", -1)));
        }
    }

    void ack(long tag) throws IOException { expect(request("ACK map_chunks " + tag), "OK"); }
    void dlq(String raw) throws IOException { expect(request("DLQ " + raw), "OK"); }
    void append(int part, String key, String category, long value) throws IOException {
        String r = request("APPEND shuffle " + part + " " + key + " " + category + " " + value);
        if (!r.startsWith("OK ")) throw new IllegalStateException(r);
    }
    int offset(int part) throws IOException {
        String[] f = request("OFFSET " + part).split(" ");
        expect(f[0], "OFFSET");
        return Integer.parseInt(f[1]);
    }
    Batch read(int part, int offset, int limit) throws IOException {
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
    void commit(int part, int next) throws IOException { expect(request("COMMIT " + part + " " + next), "OK"); }
    void result(int part, String category, long total) throws IOException {
        expect(request("RESULT " + part + " " + category + " " + total), "OK");
    }
    public void close() throws IOException { socket.close(); }
}
