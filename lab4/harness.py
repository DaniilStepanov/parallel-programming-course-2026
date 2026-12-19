#!/usr/bin/env python3
"""ЛР 4. Локальный брокер заказов и проверка отчёта. Только стандартная библиотека."""
import argparse
from collections import Counter, defaultdict, deque
import random
import re
import socket
import socketserver
import subprocess
import sys
import threading


CATEGORIES = 'books toys electronics groceries clothing home sports beauty'.split()
FAULTS = {10: 'APPEND', 55: 'APPEND', 105: 'APPEND', 42: 'ACK', 84: 'ACK', 126: 'ACK'}
POINTS = {1: 40, 2: 20, 3: 20, 4: 20}


def dataset(seed, dirty):
    rng = random.Random(seed)
    rows = [[] for _ in range(150)]
    expected = defaultdict(Counter)
    paid = Counter()
    invalid = {}
    for i in range(50000):
        chunk = i * len(rows) // 50000
        cat, price = rng.choice(CATEGORIES), rng.randint(100, 20000)
        status = rng.choice(('PAID', 'PAID', 'PAID', 'PAID', 'PENDING', 'CANCELLED'))
        rows[chunk].append(f'ord_{i},{cat},{price},{status}')
        if status == 'PAID':
            expected[chunk][cat] += price
            paid[chunk] += 1
    if dirty:
        for i in range(15):
            chunk = 9 + 8 * i
            raw = (f'broken_{i}', f'bad_{i},books,120abc,PAID', f'bad_{i},toys,-10,PAID',
                   f'bad_{i},,125,PAID', f'bad_{i},toys,10,INVALID')[i % 5]
            rows[chunk].insert(0, raw)
            invalid[raw] = chunk
    return ['|'.join(r) for r in rows], expected, paid, invalid


class Broker:
    def __init__(self, level, seed, partitions):
        self.level = level
        self.payloads, self.expected, self.paid, self.invalid = dataset(seed, level >= 3)
        self.queue = deque(range(len(self.payloads)))
        self.attempts = Counter()
        self.done = set()
        self.tag = 0
        self.logs = [[] for _ in range(partitions)]
        self.offsets = [0] * partitions
        self.eof = set()
        self.results = {}
        self.routes = {}
        self.dlq = Counter()
        self.faults = {}
        self.witness = []
        self.pings = 0
        self.error = None
        self.lock = threading.Lock()

    def dispatch(self, client, line):
        op, *args = line.split(' ')
        if op == 'PING' and not args:
            self.pings += 1
            return 'PONG'
        if op == 'POLL' and args == ['map_chunks']:
            if client.chunk is not None:
                raise ValueError('предыдущая пачка ещё не подтверждена')
            if not self.queue:
                return 'DONE' if len(self.done) == len(self.payloads) else 'EMPTY'
            c = client.chunk = self.queue.popleft()
            self.attempts[c] += 1
            self.tag += 1
            client.tag = self.tag
            client.sums = Counter()
            client.counts = Counter()
            return f'MSG {self.tag} chunk_{c + 1:04} {self.payloads[c]}'
        if op in ('ACK', 'APPEND', 'DLQ'):
            c = client.chunk
            if c is None:
                raise ValueError(f'{op}: нет неподтверждённой пачки')
            if op == 'DLQ':
                raw = line[4:]
                if self.invalid.get(raw) != c:
                    raise ValueError(f'DLQ: не битая строка этой пачки: {raw[:96]}')
                self.dlq[raw] += 1
                return 'OK'
            if op == 'APPEND' and len(args) == 5 and args[0] == 'shuffle':
                _, part, key, cat, raw = args
                p = self.partition(part)
                if not re.fullmatch(r'[^,;|\s]+', key) or cat not in self.expected[c]:
                    raise ValueError('APPEND: пустой/недопустимый ключ или неизвестная категория пачки')
                if self.routes.setdefault(cat, p) != p:
                    raise ValueError(f'{cat}: записи пришли в разные партиции')
                value = int(raw)
                log = self.logs[p]
                off = len(log)
                log.append((off, key, cat, value))
                if self.level == 4 and c == 41 and cat == 'books':
                    self.witness.append((self.attempts[c], client.tag, p, off, key, value))
                client.sums[cat] += value
                client.counts[cat] += 1
                if self.level == 4 and FAULTS.get(c+1) == 'APPEND' and c not in self.faults and sum(client.counts.values()) == 3:
                    self.faults[c] = 'APPEND'
                    return None  # Запись уже в логе; ответ на неё не попадёт клиенту.
                return f'OK {off}'
            if op == 'ACK' and args == ['map_chunks', str(client.tag)]:
                if client.sums != self.expected[c]:
                    raise ValueError(f'ACK для chunk_{c+1:04}: в shuffle ещё нет верных сумм этой пачки')
                if self.level == 1 and sum(client.counts.values()) != self.paid[c]:
                    raise ValueError('уровень 1: публикуйте одну запись на оплаченный заказ для сравнения')
                if self.level >= 2 and any(n != 1 for n in client.counts.values()):
                    raise ValueError('несколько записей одной категории за попытку: сложите цены до отправки')
                if self.level == 4 and FAULTS.get(c+1) == 'ACK' and c not in self.faults:
                    self.faults[c] = 'ACK'
                    return None  # Все суммы приняты, но ACK не зафиксирован.
                self.done.add(c)
                client.chunk = None
                return 'OK'
        if op in ('OFFSET', 'READ', 'COMMIT', 'RESULT') and args:
            p = self.partition(args[0])
            if op == 'OFFSET' and len(args) == 1:
                return f'OFFSET {self.offsets[p]}'
            if op == 'READ' and len(args) == 3:
                off, limit = map(int, args[1:])
                log = self.logs[p]
                if not 0 <= off <= len(log) or not 1 <= limit <= 256:
                    raise ValueError('READ: позиция вне журнала или размер пачки не в [1,256]')
                if off != client.cursor.get(p, self.offsets[p]):
                    raise ValueError(f'READ: пропуск или повтор позиции в партиции {p}')
                records = log[off:off+limit]
                if records:
                    client.cursor[p] = off + len(records)
                    encoded = ';'.join(f'{o},{k},{cat},{v}' for o,k,cat,v in records)
                    return f'RECORDS {len(records)} {encoded}'
                if len(self.done) == len(self.payloads):
                    self.eof.add(p)
                    return 'EOF'
                return 'WAIT'
            if op == 'COMMIT' and len(args) == 2:
                off = int(args[1])
                if not self.offsets[p] <= off <= client.cursor.get(p, self.offsets[p]):
                    raise ValueError(f'COMMIT: позиция {off} не соответствует прочитанному в партиции {p}')
                self.offsets[p] = off
                return 'OK'
            if op == 'RESULT' and len(args) == 3:
                cat, value = args[1:]
                if p not in self.eof or self.routes.get(cat) != p or cat in self.results:
                    raise ValueError(f'RESULT: проверьте партицию, EOF и повтор результата для {cat}')
                self.results[cat] = int(value)
                return 'OK'
        raise ValueError(f'неверная команда: {line[:100]}')

    def partition(self, raw):
        p = int(raw)
        if not 0 <= p < len(self.logs):
            raise ValueError(f'нет партиции {p}')
        return p

    def check(self):
        if self.error:
            return self.error
        if self.level == 0:
            return None if self.pings else 'нет ответа на проверку соединения'
        if len(self.done) != len(self.payloads):
            return f'подтверждено {len(self.done)} из {len(self.payloads)} пачек'
        if len(set(self.routes.values())) < min(2, len(self.logs)):
            return 'все категории направлены в одну партицию'
        if set(self.dlq) != set(self.invalid) or (self.level != 4 and any(n != 1 for n in self.dlq.values())):
            return f'DLQ: уникальных битых строк {len(self.dlq)}, ожидалось {len(self.invalid)}; проверьте также повторы'
        if self.level == 4 and len(self.faults) != len(FAULTS):
            return 'не все предусмотренные обрывы произошли'
        totals = Counter()
        for sums in self.expected.values():
            totals.update(sums)
        for cat, val in totals.items():
            if self.results.get(cat) != val:
                return f'{cat}: ожидалось {val}, получено {self.results.get(cat, "нет результата")}'
        for p, log in enumerate(self.logs):
            if p not in self.eof or self.offsets[p] != len(log):
                return f'партиция {p}: нужен EOF и commit до конца ({self.offsets[p]}/{len(log)})'
        return None


class Handler(socketserver.StreamRequestHandler):
    def handle(self):
        b = self.server.broker
        self.chunk = None
        self.cursor = {}
        self.request.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        try:
            for raw in self.rfile:
                with b.lock:
                    try:
                        response = b.dispatch(self, raw.decode().rstrip('\r\n'))
                    except ValueError as exc:
                        b.error = b.error or str(exc)
                        response = 'ERR ' + str(exc)
                if response is None:
                    return
                self.wfile.write((response+'\n').encode())
        except (ConnectionError, BrokenPipeError):
            pass
        finally:
            with b.lock:
                if self.chunk is not None:
                    b.queue.appendleft(self.chunk)


class Server(socketserver.ThreadingTCPServer):
    daemon_threads = True
    request_queue_size = 128


def run(args, level):
    b = Broker(level, args.seed, args.partitions)
    with Server(('127.0.0.1', 0), Handler) as server:
        server.broker = b
        thread = threading.Thread(target=server.serve_forever, args=(0.05,), daemon=True)
        thread.start()
        try:
            host, port = server.server_address
            cmd = args.cmd + [host, str(port), str(args.map_workers), str(args.partitions), str(level)]
            worker = subprocess.run(cmd, timeout=args.timeout)
        except (OSError, subprocess.TimeoutExpired) as exc:
            return str(exc)
        finally:
            server.shutdown()
            thread.join()
    if worker.returncode:
        return b.error or f'воркер завершился с кодом {worker.returncode}'
    error = b.check()
    if level:
        print('  отчёт (коп.): ' + ', '.join(f'{c}={v}' for c,v in sorted(b.results.items())))
        print(f'  PAID={sum(b.paid.values())}  shuffle={sum(map(len,b.logs))}  '
              f'по партициям={[len(log) for log in b.logs]}  DLQ={sum(b.dlq.values())} '
              f'(уникальных {len(b.dlq)})  повторных выдач={sum(n-1 for n in b.attempts.values())}', flush=True)
        if b.faults:
            print('  обрывы: ' + ', '.join(f'chunk_{c+1:04} на {op}' for c,op in sorted(b.faults.items())))
            for attempt, tag, p, off, key, value in b.witness:
                print(f'  chunk_0042/books: попытка={attempt} tag={tag} → shuffle[{p}][{off}] key={key} value={value}')
    return error


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--level', type=int, choices=range(5), help='0: соединение; 1–4: этап задания; по умолчанию все этапы')
    ap.add_argument('--seed', type=int, default=404, help='начальное значение генератора заказов')
    ap.add_argument('--map-workers', type=int, default=4)
    ap.add_argument('--partitions', type=int, default=4)
    ap.add_argument('--timeout', type=float, default=120, help='секунд на этап; не критерий скорости')
    ap.add_argument('--cmd', nargs=argparse.REMAINDER, required=True, help='команда воркера со всеми аргументами; укажите последней')
    args = ap.parse_args()
    if not args.cmd or min(args.map_workers, args.partitions, args.timeout) <= 0:
        ap.error('нужны команда воркера и положительные значения параметров')
    names = ('соединение', 'заказы', 'локальные суммы', 'битые строки', 'повторная доставка')
    score = 0
    for level in ([args.level] if args.level is not None else range(1, 5)):
        print(f'{level}. {names[level]} (seed={args.seed}, map={args.map_workers}, partitions={args.partitions})', flush=True)
        error = run(args, level)
        if error:
            print('FAIL: '+error, file=sys.stderr)
            return 1
        pts = POINTS.get(level, 0)
        score += pts
        print(f'PASS — {pts} баллов' if pts else 'PASS — воркер подключился к брокеру')
    if args.level is None:
        print(f'Итого: {score}/100')
    return 0


if __name__ == '__main__':
    sys.exit(main())
