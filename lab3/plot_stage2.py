import argparse
import csv
import json
import os
from collections import defaultdict
from pathlib import Path

os.environ.setdefault('MPLCONFIGDIR', str(Path('.cache/matplotlib').resolve()))

import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt


def load_series(directory):
    groups = defaultdict(list)
    with (directory / 'summary.csv').open() as file:
        for row in csv.DictReader(file):
            label = row['implementation']
            if label == 'blocking':
                label += f' ({row["pool"]})'
            groups[label].append(row)
    for label, rows in groups.items():
        rows.sort(key=lambda row: float(row['rate']))
        if rows[-1]['status'] != 'fails':
            raise ValueError(f'{label}: first fails point is missing')
        if not any(row['status'] == 'HOLDS' for row in rows):
            raise ValueError(f'{label}: no HOLDS point')
        if any(int(row[key]) != 0 for row in rows for key in ('wrong', 'orphans', 'limit')):
            raise ValueError('correctness failure in measurements')
    starts = {rows[0]['rate'] for rows in groups.values()}
    if len(starts) != 1:
        raise ValueError('series must have a common starting rate')
    return groups


def plot_metric(directory, groups, metric, ylabel, threshold, filename):
    colors = ['#345995', '#7296c9', '#d86632']
    markers = [('o', 10), ('s', 7), ('^', 4)]
    fig, ax = plt.subplots(figsize=(8, 4.8))
    for (label, rows), color, (marker, size) in zip(groups.items(), colors, markers):
        rates = [float(row['rate']) for row in rows]
        values = [float(row[metric]) for row in rows]
        ax.plot(rates, values, marker=marker, markersize=size, markerfacecolor='white',
                color=color, label=label)
        failed = rows[-1]
        ax.scatter(float(failed['rate']), float(failed[metric]), marker='x',
                   s=130, linewidths=2.5, color=color, zorder=5)
    ax.axhline(threshold, color='#888888', linestyle='--', label=f'Порог {threshold:g}')
    ax.plot([], [], marker='x', linestyle='', color='#444444', label='Первый fails')
    ax.set(xlabel='Поиски/с', ylabel=ylabel)
    if metric == 'p99_ms':
        ax.set_ylim(0, max(320, ax.get_ylim()[1]))
    ax.grid(alpha=0.25)
    ax.legend()
    fig.tight_layout()
    fig.savefig(directory / filename, dpi=180)
    plt.close(fig)


def write_diagnostics(directory, groups):
    fields = ['implementation', 'pool', 'rate', 'airline', 'limit', 'peak',
              'started', 'expired', 'mean_service_ms', 'mean_queue_ms',
              'mean_active', 'utilization']
    with (directory / 'airlines.csv').open('w', newline='') as file:
        writer = csv.DictWriter(file, fieldnames=fields)
        writer.writeheader()
        for rows in groups.values():
            for row in rows:
                label = row['implementation']
                if label == 'blocking':
                    label += '-' + row['pool']
                path = directory / f'{label}-rate-{row["rate"]}-metrics.txt'
                records = [json.loads(line[8:]) for line in path.read_text().splitlines()
                           if line.startswith('METRICS ')]
                if len(records) != 1:
                    raise ValueError(f'invalid diagnostics: {path}')
                metrics = records[0]
                if metrics['transport_errors'] != 0:
                    raise ValueError('transport errors in diagnostics')
                if metrics['keys'] != metrics['started'] + metrics['expired_queue']:
                    raise ValueError('lost requests in diagnostics')
                for airline in metrics['airlines']:
                    if airline['peak'] > airline['limit']:
                        raise ValueError('airline limit exceeded')
                    started = max(1, airline['started'])
                    active = airline['service_ms'] / (metrics['seconds'] * 1000)
                    writer.writerow({
                        'implementation': row['implementation'], 'pool': row['pool'],
                        'rate': row['rate'], 'airline': airline['name'],
                        'limit': airline['limit'], 'peak': airline['peak'],
                        'started': airline['started'], 'expired': airline['expired'],
                        'mean_service_ms': airline['service_ms'] / started,
                        'mean_queue_ms': airline['queue_ms'] / started,
                        'mean_active': active, 'utilization': active / airline['limit'],
                    })


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--results', type=Path, default=Path('results/stage2'))
    args = parser.parse_args()
    groups = load_series(args.results)
    write_diagnostics(args.results, groups)
    plt.rcParams.update({'font.size': 11, 'axes.spines.top': False, 'axes.spines.right': False})
    plot_metric(args.results, groups, 'p99_ms', 'p99, мс', 300, 'latency.png')
    plot_metric(args.results, groups, 'answered_pct', 'answered, %', 98, 'answered.png')
    for label, rows in groups.items():
        good = [row['rate'] for row in rows if row['status'] == 'HOLDS']
        print(label, 'last HOLDS', good[-1], 'first fails', rows[-1]['rate'])


if __name__ == '__main__':
    main()
