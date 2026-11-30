"""графики и отчёт только для полной проверенной серии первого этапа"""

from __future__ import annotations

import csv
import hashlib
import json
import math
import os
from pathlib import Path
import statistics

CPP = Path(__file__).resolve().parent
os.environ.setdefault("MPLCONFIGDIR", str(CPP / "out" / ".matplotlib"))
import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt


COLORS = {"static": "tab:blue", "pool": "tab:orange"}


def checksum(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def describe(config):
    result = f"{config['impl']}, потоков: {config['threads']}"
    if config["impl"] == "pool":
        result += f", chunk={config['chunk']}"
    return result


def render(root, manifest, records):
    parameters = manifest["parameters"]
    cpus = manifest["machine"]["cpus"]
    threads = parameters["threads"]
    chosen = manifest["selected_chunk"]
    heavy = parameters["grain_query"]
    lookup = {(r["impl"], r["query"], r["threads"], r["chunk"]): r for r in records}
    graphs = {}
    artifact_root = root / "plots"

    def save(fig, name):
        target = artifact_root / name
        target.parent.mkdir(parents=True, exist_ok=True)
        paths = {}
        for extension in ("png", "svg"):
            path = target.with_suffix("." + extension)
            fig.savefig(path, dpi=180)
            paths[extension] = str(path.relative_to(root))
        plt.close(fig)
        return paths

    def row(impl, query, count, chunk=0):
        return lookup[(impl, query, count, chunk)]

    report = [
        "# Этап 1. Последовательный поиск и два способа распараллеливания", "",
        "## Условия и методика", "",
        f"- CPU: {manifest['machine']['model']}; доступно P = {cpus} логических CPU по nproc",
        f"- Система: {manifest['machine']['platform']}",
        f"- Компилятор: {manifest['compiler']}",
        "- Сборка: C++20, -O2, -Wall, -Wextra, -pthread",
        f"- Сетка потоков: {', '.join(map(str, threads))}",
        f"- Запросы: {', '.join('Q'+str(q) for q in parameters['queries'])}",
        f"- Для каждой конфигурации: прогревов — {parameters['warmup']}, затем измерений — {parameters['repeats']}",
        "- Один процесс на конфигурацию; все повторы одного запроса идут подряд",
        "- Индексы построены один раз до замеров; запросы между собой не распараллеливаются",
        "- ms измеряется steady_clock; вывод и запись файлов происходят после остановки таймера",
        "- static создаёт работников и делает join внутри каждого измеряемого поиска",
        "- pool создаётся перед первым поиском и сохраняется между повторами; его запуск не входит в ms",
        "- Расписание, запросы, бинарник и исходники зафиксированы контрольными суммами в manifest.json",
        "- Каждый ответ, включая прогрев, проверен по числу маршрутов и всему top-10", "",
        "Ручное деление выбрано как простой способ с фиксированными диапазонами. "
        "Пул выбран для проверки динамического распределения ветвей разной стоимости. "
        "Обе версии используют одинаковые индексы, search_range и правила объединения результатов.", "",
        "## Проверка корректности", "",
        "| Реализация | Stage1Check |", "|---|---:|",
    ]
    report += [f"| {impl} | {manifest['checks'][impl]} |" for impl in ("seq", "static", "pool")]
    report += ["", "## Сравнение при P потоках", "",
               f"Для линии pool используется фиксированный chunk={chosen}, выбранный по медиане Q{heavy} при P={cpus}.", "",
               "| Запрос | seq, мс | static, мс | Ускорение static | pool, мс | Ускорение pool |",
               "|---|---:|---:|---:|---:|---:|"]
    comparison = []
    for query in parameters["queries"]:
        seq = row("seq", query, 1)["median_ms"]
        static = row("static", query, cpus)["median_ms"]
        pool = row("pool", query, cpus, chosen)["median_ms"]
        comparison.append({"query": query, "seq_ms": seq, "static_ms": static, "pool_ms": pool,
                           "static_speedup": seq / static, "pool_speedup": seq / pool})
        report.append(f"| Q{query} | {seq:.3f} | {static:.3f} | {seq/static:.3f} | {pool:.3f} | {seq/pool:.3f} |")
    with (root / "comparison-at-P.csv").open("w", newline="") as stream:
        writer = csv.DictWriter(stream, fieldnames=list(comparison[0]))
        writer.writeheader()
        writer.writerows(comparison)

    report.append("")
    for point in comparison:
        if point["query"] not in (1, 2, 6):
            continue
        difference = 100 * (point["pool_ms"] / point["static_ms"] - 1)
        relation = "ниже" if difference < 0 else "выше"
        report += [
            f"**Q{point['query']} при P={cpus}.** Медиана static — {point['static_ms']:.3f} мс, "
            f"pool — {point['pool_ms']:.3f} мс: время pool {relation} на {abs(difference):.2f}% "
            "относительно static.", "",
        ]
    report += [
        "При ручном делении диапазоны закреплены за работниками заранее: если их стоимость различается, "
        "поиск ждёт самый долгий диапазон. Пул выдаёт очередную пачку освободившемуся работнику, "
        "поэтому может уменьшить этот дисбаланс; при этом добавляются операции с очередью, "
        "а работа внутри одной уже запущенной задачи остаётся неделимой.", "",
        f"Для Q{heavy} снимки работников ниже позволяют сопоставить времена с распределением маршрутов. "
        "Число найденных маршрутов служит показателем объёма работы, но не измеряет загрузку CPU. "
        "Для остальных тяжёлых запросов отдельных снимков нет, поэтому точную причину различий "
        "эти замеры не устанавливают: времена отражают совместное влияние распределения работы, "
        "накладных расходов и условий выполнения. Создание потоков входит в время static, "
        "тогда как pool переиспользует заранее созданных работников.", "",
    ]

    report += ["", "## Ускорение от числа потоков", ""]
    for query in parameters["queries"]:
        baseline = row("seq", query, 1)["median_ms"]
        fig, ax = plt.subplots(figsize=(8, 4.8), layout="constrained")
        curves = {}
        for impl in ("static", "pool"):
            chunk = chosen if impl == "pool" else 0
            times = [row(impl, query, count, chunk)["median_ms"] for count in threads]
            curves[impl] = times
            ax.plot(threads, [baseline / value for value in times], marker="o",
                    color=COLORS[impl], label=impl + (f", chunk={chosen}" if impl == "pool" else ""))
        ax.plot([0, max(threads)], [0, max(threads)], "--", color="0.5", label="Идеальное y = x")
        ax.set(title=f"Q{query}: ускорение относительно последовательной версии",
               xlabel="Число потоков", ylabel="Ускорение")
        ax.set_xticks(threads)
        ax.set_xlim(left=0)
        ax.set_ylim(bottom=0)
        ax.grid(alpha=0.25)
        ax.legend()
        paths = save(fig, f"speedup/Q{query}")
        static_best = min(zip(threads, curves["static"]), key=lambda item: item[1])
        pool_best = min(zip(threads, curves["pool"]), key=lambda item: item[1])
        over_static = row("static", query, 2 * cpus)["median_ms"] / row("static", query, cpus)["median_ms"]
        over_pool = row("pool", query, 2 * cpus, chosen)["median_ms"] / row("pool", query, cpus, chosen)["median_ms"]
        caption = [
            f"Наибольшее ускорение static — {baseline/static_best[1]:.2f} при {static_best[0]} потоках, "
            f"pool — {baseline/pool_best[1]:.2f} при {pool_best[0]} потоках.",
            f"При переходе от P к 2P время static изменилось в {over_static:.3f} раза, pool — в {over_pool:.3f} раза.",
            f"Доступных логических CPU остаётся {cpus}: дополнительные работники делят те же ресурсы, "
            "а отдельная ветвь первого рейса остаётся неделимой; график показывает суммарный эффект этих ограничений и накладных расходов.",
        ]
        graphs[f"speedup-Q{query}"] = {"files": paths, "caption": caption}
        report += [f"### Q{query}", "", f"![Ускорение Q{query}]({paths['png']})", "", " ".join(caption), ""]

    sizes = parameters["chunks"]
    values = [row("pool", heavy, cpus, size)["median_ms"] for size in sizes]
    fig, ax = plt.subplots(figsize=(8, 4.8), layout="constrained")
    ax.plot(sizes, values, marker="o", color=COLORS["pool"])
    ax.set_xscale("log", base=2)
    ax.set_xticks(sizes, [str(size) for size in sizes])
    ax.set(title=f"Q{heavy}: размер задачи, pool, {cpus} потоков",
           xlabel="Число первых рейсов в задаче (chunk), логарифмическая шкала",
           ylabel="Медиана времени поиска, мс")
    ax.grid(alpha=0.25)
    paths = save(fig, f"chunks/Q{heavy}-t{cpus}")
    first = json.loads((root / "checks" / "seq" / "metadata.json").read_text())["first_flights"][str(heavy)]
    caption = [
        f"Минимальная медиана — {min(values):.3f} мс при chunk={chosen}.",
        f"Число задач при chunk={sizes[0]} — {math.ceil(first/sizes[0])}, "
        f"при chunk={sizes[-1]} — {math.ceil(first/sizes[-1])}.",
        "Размер пачки меняет соотношение числа операций с очередью и возможностей балансировки; "
        "измеренные времена характеризуют их общий эффект, а отдельные затраты синхронизации здесь не профилировались.",
    ]
    graphs["chunks"] = {"files": paths, "caption": caption}
    report += ["## Время от размера задачи", "", f"![Размер задачи]({paths['png']})", "", " ".join(caption), ""]

    workers = {}
    for role in ("simple", "fastest"):
        config = manifest["worker_comparison"][role]
        folder = root / config["impl"] / f"Q{config['query']}" / f"t{config['threads']}"
        if config["impl"] == "pool":
            folder /= f"chunk-{config['chunk']}"
        folder /= "workers"
        with (folder / "workers.csv").open(newline="") as stream:
            rows = [{"worker": int(r["worker"]), "first_flights": int(r["first_flights"]),
                     "routes": int(r["routes"]), "work_ms": float(r["work_ms"])} for r in csv.DictReader(stream)]
        selection = json.loads((folder / "selection.json").read_text())
        if (len(rows) != config["threads"]
            or [r["worker"] for r in rows] != list(range(config["threads"]))
            or sum(r["routes"] for r in rows) != selection["route_count"]
            or sum(r["first_flights"] for r in rows) != selection["first_flights"]):
            raise ValueError("неверная статистика работников")
        workers[role] = (config, rows, selection)
    # отдельные изображения и общая картинка с двумя соседними графиками используют один снимок
    def draw_workers(ax, role):
        config, rows, _ = workers[role]
        title = "Простая версия" if role == "simple" else "Самая быстрая из измеренных"
        ax.bar([r["worker"] for r in rows], [r["routes"] / 1e6 for r in rows], color=COLORS[config["impl"]])
        step = max(1, math.ceil(len(rows) / 20))
        ax.set_xticks([r["worker"] for r in rows][::step])
        ax.tick_params(axis="x", labelsize=8)
        ax.set(title=title + "\n" + describe(config), xlabel="Номер работника")
        ax.grid(axis="y", alpha=0.25)
        ax.set_axisbelow(True)

    for role, (config, rows, selection) in workers.items():
        fig, ax = plt.subplots(figsize=(8, 4.8), layout="constrained")
        draw_workers(ax, role)
        ax.set_ylabel("Найденные маршруты, млн")
        paths = save(fig, f"workers/Q{heavy}-{role}")
        counts = [r["routes"] for r in rows]
        ratio = max(counts) / statistics.mean(counts)
        mechanism = ("Диапазоны закреплены заранее, поэтому закончивший работник ожидает остальные диапазоны."
                     if config["impl"] == "static" else
                     "Работники берут новые пачки по мере освобождения, но уже запущенная ветвь не делится между ними.")
        caption = [
            f"Показан один измеряемый повтор Q{heavy}, ближайший к медиане со статистикой: "
            f"номер ответа {selection['output_query']}, время запроса {selection['query_ms']:.3f} мс.",
            f"На работника пришлось от {min(counts):,} до {max(counts):,} маршрутов, "
            f"максимум/среднее = {ratio:.2f}; {mechanism[0].lower() + mechanism[1:]}",
        ]
        graphs[f"workers-{role}"] = {"files": paths, "caption": caption, "config": config,
                                    "snapshot": selection}
    fig, axes = plt.subplots(1, 2, figsize=(14, 4.8), sharey=True, layout="constrained")
    for ax, role in zip(axes, ("simple", "fastest")):
        draw_workers(ax, role)
    axes[0].set_ylabel("Найденные маршруты, млн")
    fig.suptitle(f"Q{heavy}: работа каждого потока")
    comparison_image = save(fig, f"workers/Q{heavy}-comparison")
    report += ["## Работа каждого потока", "",
               "Простая конфигурация — static при P потоках. Самая быстрая выбрана по минимальной медиане "
               f"Q{heavy} среди настроек обязательной матрицы, включая исследование чанков.", "",
               f"![Сравнение работников]({comparison_image['png']})", ""]
    for role, title in (("simple", "Простая версия"), ("fastest", "Самая быстрая измеренная конфигурация")):
        report += [f"**{title}: {describe(workers[role][0])}.**", "", " ".join(graphs[f"workers-{role}"]["caption"]), ""]
    report += ["## Файлы и повторный запуск", "",
               "- measurements.csv — все обязательные конфигурации с медианами",
               "- comparison-at-P.csv — сравнение при P для Q1, Q2, Q6 и лёгкого запроса",
               "- каталоги реализация/Q*/t*/chunk-* содержат исходный вывод и все повторы",
               "- workers внутри выбранных конфигураций содержит все снимки и выбранный workers.csv",
               "- plots/index.json содержит семь обязательных графиков, подписи и контрольные суммы", "",
               f"Повтор команды python3 lab3/student-cpp/bench_stage1.py full --series {root.name} "
               "продолжает ту же серию; plot перестраивает отчёт только после проверки полноты.", ""]
    (root / "report.md").write_text("\n".join(report))
    if len(graphs) != 7 or any(not 2 <= len(graph["caption"]) <= 3 for graph in graphs.values()):
        raise ValueError("неполный набор обязательных графиков и подписей")
    for graph in graphs.values():
        graph["checksums"] = {extension: checksum(root / path) for extension, path in graph["files"].items()}
    index = {"required_graphs": graphs, "worker_comparison": comparison_image}
    (artifact_root / "index.json").write_text(json.dumps(index, ensure_ascii=False, indent=2) + "\n")
    validation = {
        "status": "complete", "cpus": cpus, "thread_grid": threads,
        "queries": parameters["queries"], "warmup": parameters["warmup"], "repeats": parameters["repeats"],
        "chunk_values": sizes, "selected_chunk": chosen, "timing_configurations": len(records),
        "correctness": manifest["checks"], "required_graphs": len(graphs),
        "captions_per_graph": {name: len(graph["caption"]) for name, graph in graphs.items()},
        "worker_comparison": manifest["worker_comparison"],
    }
    (root / "validation.json").write_text(json.dumps(validation, ensure_ascii=False, indent=2) + "\n")
