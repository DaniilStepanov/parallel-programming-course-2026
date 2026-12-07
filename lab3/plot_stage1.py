import argparse
import csv
import os
import statistics
from collections import defaultdict
from pathlib import Path

os.environ.setdefault('MPLCONFIGDIR', str(Path('.cache/matplotlib').resolve()))

import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt


QUERIES = ['Q1', 'Q2', 'Q6', 'Q11']
IMPLEMENTATIONS = ['parallel-static', 'parallel-dynamic']
COLORS = {'parallel-static': '#345995', 'parallel-dynamic': '#d86632'}


def read_csv(path):
    with path.open() as file:
        return list(csv.DictReader(file))


def group_key(row):
    return (row['experiment'], row['query'], row['implementation'],
            int(row['threads']), int(row['grain']))


def load_results(directory):
    settings = {}
    for line in (directory / 'stage1-settings.txt').read_text().splitlines():
        key, value = line.split('=')
        settings[key] = int(value)
    groups = defaultdict(list)
    for row in read_csv(directory / 'stage1-times.csv'):
        row['ms'] = float(row['ms'])
        row['repeat'] = int(row['repeat'])
        groups[group_key(row)].append(row)

    cpus = settings['cpus']
    threads = []
    count = 1
    while count < cpus:
        threads.append(count)
        count *= 2
    threads += [cpus, 2 * cpus]
    expected = {('scaling', query, 'seq', 1, 1) for query in QUERIES}
    expected.update(('scaling', q, impl, t, 1)
                    for q in QUERIES for impl in IMPLEMENTATIONS for t in threads)
    expected.update(('grain', 'Q6', 'parallel-dynamic', cpus, grain)
                    for grain in [1, 2, 4, 8, 16, 32, 64])
    if set(groups) != expected:
        raise ValueError('incomplete benchmark matrix')
    if settings['repeats'] < 5 or settings['warmup'] < 1:
        raise ValueError('warmup and at least five repeats are required')
    for rows in groups.values():
        if sorted(row['repeat'] for row in rows) != list(range(1, settings['repeats'] + 1)):
            raise ValueError('incomplete repeats')

    workers = defaultdict(list)
    for row in read_csv(directory / 'stage1-workers.csv'):
        for field in ['worker', 'first_flights', 'routes', 'repeat']:
            row[field] = int(row[field])
        row['ms'] = float(row['ms'])
        workers[group_key(row) + (row['repeat'],)].append(row)

    first_counts = {}
    for key, rows in groups.items():
        query = key[1]
        baseline = groups[('scaling', query, 'seq', 1, 1)][0]
        for row in rows:
            if row['count'] != baseline['count']:
                raise ValueError('route count mismatch')
            if key[2] == 'seq':
                continue
            part = workers[key + (row['repeat'],)]
            if sorted(r['worker'] for r in part) != list(range(key[3])):
                raise ValueError('missing or duplicate worker')
            if sum(r['routes'] for r in part) != int(row['count']):
                raise ValueError('worker route count mismatch')
            count = sum(r['first_flights'] for r in part)
            if query in first_counts and count != first_counts[query]:
                raise ValueError('worker first flight count mismatch')
            first_counts[query] = count
    return settings, groups, workers, threads, first_counts


def median_ms(rows):
    return statistics.median(row['ms'] for row in rows)


def finish_plot(fig, path):
    fig.tight_layout()
    fig.savefig(path, dpi=180)
    plt.close(fig)


def plot_scaling(directory, groups, threads):
    for query in QUERIES:
        baseline = median_ms(groups[('scaling', query, 'seq', 1, 1)])
        fig, ax = plt.subplots(figsize=(7, 4.3))
        for impl in IMPLEMENTATIONS:
            speedups = [baseline / median_ms(groups[('scaling', query, impl, t, 1)])
                        for t in threads]
            ax.plot(threads, speedups, 'o-', label=impl, color=COLORS[impl])
        ax.plot(threads, threads, '--', color='#888888', label='Идеальное ускорение')
        ax.set(title=query, xlabel='Потоки', ylabel='Ускорение', ylim=(0, max(threads) + 1))
        ax.set_xticks(threads)
        ax.grid(alpha=0.25)
        ax.legend()
        finish_plot(fig, directory / f'stage1-speedup-{query}.png')


def plot_grain(directory, groups, cpus):
    keys = sorted((key for key in groups if key[0] == 'grain'), key=lambda key: key[4])
    grains = [key[4] for key in keys]
    medians = [median_ms(groups[key]) for key in keys]
    lower = [m - min(row['ms'] for row in groups[key]) for key, m in zip(keys, medians)]
    upper = [max(row['ms'] for row in groups[key]) - m for key, m in zip(keys, medians)]
    fig, ax = plt.subplots(figsize=(7, 4.3))
    ax.errorbar(grains, medians, yerr=[lower, upper], fmt='o-', capsize=4,
                color=COLORS['parallel-dynamic'], label='parallel-dynamic')
    ax.set_xscale('log', base=2)
    ax.set_xticks(grains, labels=grains)
    ax.set(title=f'Q6, {cpus} потоков', xlabel='Размер порции', ylabel='Время, мс')
    ax.grid(alpha=0.25)
    ax.legend()
    finish_plot(fig, directory / 'stage1-grain.png')


def representative_workers(key, groups, workers):
    ordered = sorted(groups[key], key=lambda row: row['ms'])
    representative = ordered[len(ordered) // 2]
    rows = sorted(workers[key + (representative['repeat'],)], key=lambda row: row['worker'])
    return representative, rows


def plot_workers(directory, groups, workers, cpus):
    static_key = ('scaling', 'Q6', 'parallel-static', cpus, 1)
    candidates = [key for key in groups if key[1] == 'Q6' and key[3] == cpus
                  and key[2] != 'seq']
    fastest_key = min(candidates, key=lambda key: median_ms(groups[key]))
    fig, axes = plt.subplots(1, 2, figsize=(11, 4.4), sharey=True)
    for ax, key in zip(axes, [static_key, fastest_key]):
        representative, rows = representative_workers(key, groups, workers)
        ax.bar([r['worker'] for r in rows], [r['routes'] / 1e6 for r in rows],
               color=COLORS[key[2]])
        title = key[2]
        if key[2] == 'parallel-dynamic':
            title += f', grain={key[4]}'
        ax.set(title=title, xlabel='Поток')
        ax.set_xticks(range(cpus))
        ax.grid(axis='y', alpha=0.25)
    axes[0].set_ylabel('Маршруты, млн')
    fig.suptitle(f'Q6, {cpus} потоков')
    finish_plot(fig, directory / 'stage1-workers.png')
    return static_key, fastest_key


def write_tables(directory, groups):
    with (directory / 'stage1-medians.csv').open('w', newline='') as file:
        writer = csv.writer(file)
        writer.writerow(['experiment', 'query', 'implementation', 'threads', 'grain',
                         'median_ms', 'min_ms', 'max_ms', 'speedup'])
        for key in sorted(groups):
            rows = groups[key]
            baseline = median_ms(groups[('scaling', key[1], 'seq', 1, 1)])
            median = median_ms(rows)
            writer.writerow([*key, f'{median:.6f}',
                             f'{min(r["ms"] for r in rows):.6f}',
                             f'{max(r["ms"] for r in rows):.6f}', f'{baseline / median:.6f}'])


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--results', type=Path, default=Path('results'))
    args = parser.parse_args()
    settings, groups, workers, threads, first_counts = load_results(args.results)
    plt.rcParams.update({'font.size': 11, 'axes.spines.top': False, 'axes.spines.right': False})
    plot_scaling(args.results, groups, threads)
    plot_grain(args.results, groups, settings['cpus'])
    keys = plot_workers(args.results, groups, workers, settings['cpus'])
    write_tables(args.results, groups)
    print(f'Validated {len(groups)} configurations, {settings["repeats"]} repeats each')
    print('First flights:', first_counts)
    for query in QUERIES:
        print(query, {impl: round(median_ms(groups[("scaling", query, impl, t, 1)]), 3)
                      for impl, t in [('seq', 1), ('parallel-static', settings['cpus']),
                                      ('parallel-dynamic', settings['cpus'])]})
    for key in keys:
        representative, rows = representative_workers(key, groups, workers)
        print('Worker chart:', key, 'repeat', representative['repeat'],
              'total_ms', representative['ms'], 'worker_ms', [round(r['ms'], 2) for r in rows],
              'first_flights', [r['first_flights'] for r in rows])


if __name__ == '__main__':
    main()
