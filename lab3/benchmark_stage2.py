import argparse
import csv
import json
import subprocess
from pathlib import Path


COLUMNS = ['rate', 'n', 'p50_ms', 'p99_ms', 'max_ms', 'late_pct', 'partial_pct',
           'answered_pct', 'wrong', 'orphans', 'limit', 'requests_per_search',
           'threads', 'rss_mb', 'status']


def run_point(args, implementation, pool, rate):
    label = implementation
    if pool:
        label += f'-{pool}'
    name = f'{label}-rate-{rate}'
    output = args.output / f'{name}.txt'
    diagnostics = args.output / f'{name}-metrics.txt'
    command = [str(args.binary.resolve()), '--data', str(args.data),
               '--impl', implementation, '--port', str(args.port), '--rate', str(rate),
               '--seconds', str(args.seconds), '--warmup', str(args.warmup)]
    if pool:
        command += ['--opt', f'pool={pool}']
    print(f'{label}: {rate} searches/s', flush=True)
    with output.open('w') as stdout, diagnostics.open('w') as stderr:
        subprocess.run(command, stdout=stdout, stderr=stderr, check=True,
                       timeout=args.seconds + args.warmup + 30)

    lines = [line.split() for line in output.read_text().splitlines()
             if line.split() and line.split()[-1] in ('HOLDS', 'fails')]
    if len(lines) != 1 or len(lines[0]) != len(COLUMNS):
        raise ValueError(f'cannot parse result: {output}')
    row = dict(zip(COLUMNS, lines[0]))
    row.update(implementation=implementation, pool=pool, seconds=args.seconds, warmup=args.warmup)
    records = [json.loads(line[8:]) for line in diagnostics.read_text().splitlines()
               if line.startswith('METRICS ')]
    if len(records) != 1:
        raise ValueError(f'cannot parse metrics: {diagnostics}')
    metrics = records[0]
    if any(int(row[key]) != 0 for key in ('wrong', 'orphans', 'limit')) or metrics['transport_errors']:
        raise RuntimeError(f'correctness failure: {output}')
    started = metrics['started']
    row['keys_per_search'] = metrics['keys'] / metrics['searches']
    row['service_ms'] = metrics['service_ms'] / max(1, started)
    row['queue_ms'] = metrics['queue_ms'] / max(1, started)
    row['expired_queue'] = metrics['expired_queue']
    row['peak_active'] = metrics['peak_active']
    row['busy_workers'] = metrics['service_ms'] / (metrics['seconds'] * 1000)
    print(f'  {row["status"]}, p99={row["p99_ms"]}, answered={row["answered_pct"]}%', flush=True)
    return row


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--binary', type=Path, default=Path('build/stage2'))
    parser.add_argument('--data', type=Path, default=Path('data'))
    parser.add_argument('--output', type=Path, default=Path('results/stage2'))
    parser.add_argument('--port', type=int, default=7700)
    parser.add_argument('--seconds', type=int, default=20)
    parser.add_argument('--warmup', type=int, default=5)
    parser.add_argument('--rates', default='25,35,50,75,100,150,200,300,400,600,800,1200')
    parser.add_argument('--pools', default='128,256')
    args = parser.parse_args()
    rates = [int(value) for value in args.rates.split(',')]
    pools = [int(value) for value in args.pools.split(',')]
    if rates != sorted(set(rates)) or min(rates) <= 0 or min(pools) <= 0:
        parser.error('rates must increase; rates and pools must be positive')
    if args.seconds <= 0 or args.warmup < 0:
        parser.error('seconds must be positive and warmup nonnegative')
    args.output.mkdir(parents=True, exist_ok=True)
    configs = [('blocking', pool) for pool in pools] + [('async', 0)]
    fields = ['implementation', 'pool', 'seconds', 'warmup', *COLUMNS,
              'keys_per_search', 'service_ms', 'queue_ms', 'expired_queue',
              'peak_active', 'busy_workers']
    with (args.output / 'summary.csv').open('w', newline='') as file:
        writer = csv.DictWriter(file, fieldnames=fields)
        writer.writeheader()
        for implementation, pool in configs:
            failed = False
            for rate in rates:
                row = run_point(args, implementation, pool, rate)
                writer.writerow(row)
                file.flush()
                if row['status'] == 'fails':
                    failed = True
                    break
            if not failed:
                raise RuntimeError(f'{implementation}, pool={pool}: extend rates to reach fails')


if __name__ == '__main__':
    main()
