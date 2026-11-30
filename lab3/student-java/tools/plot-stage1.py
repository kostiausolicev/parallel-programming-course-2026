import argparse
import csv
from collections import defaultdict
from pathlib import Path
from statistics import median

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt
from matplotlib.ticker import FuncFormatter


MODES = {
    "fixed": ("Фиксированный пул", "#14686b", "o"),
    "forkjoin": ("Fork/Join", "#a84f25", "s"),
}


def read_csv(path):
    with path.open(newline="", encoding="utf-8") as source:
        return list(csv.DictReader(source))


def summarize(samples):
    timings = defaultdict(list)
    for row in samples:
        key = row["scenario"], row["query"], row["mode"], int(row["threads"]), int(row["threshold"])
        timings[key].append(int(row["nanos"]))
    baseline = {
        query: median(times)
        for (_, query, mode, _, _), times in timings.items()
        if mode == "sequential"
    }
    return [
        {
            "scenario": scenario,
            "query": query,
            "mode": mode,
            "threads": threads,
            "threshold": threshold,
            "samples": len(times),
            "median_ms": median(times) / 1e6,
            "min_ms": min(times) / 1e6,
            "max_ms": max(times) / 1e6,
            "speedup": baseline[query] / median(times),
        }
        for (scenario, query, mode, threads, threshold), times in sorted(timings.items())
    ]


def plot_scaling(rows, query, processors, output):
    fig, axis = plt.subplots(figsize=(7.1, 4.2), layout="constrained")
    scaling = [row for row in rows if row["scenario"] == "scaling" and row["query"] == query]
    thread_counts = sorted({row["threads"] for row in scaling})
    axis.plot([0, thread_counts[-1]], [0, thread_counts[-1]], "--", color="#78828d", label="Идеал y = x")
    for mode, (label, color, marker) in MODES.items():
        selected = sorted((row for row in scaling if row["mode"] == mode), key=lambda row: row["threads"])
        axis.plot([row["threads"] for row in selected], [row["speedup"] for row in selected],
                  label=label, color=color, marker=marker)
    axis.axvline(processors, color="#cdd4db", zorder=0)
    axis.set_xticks(thread_counts, [f"{n} (P)" if n == processors else str(n) for n in thread_counts])
    axis.set_ylim(bottom=0)
    axis.set(title=f"{query} · Ускорение от числа потоков", xlabel="Число потоков", ylabel="Ускорение, раз")
    axis.legend(loc="upper left")
    fig.savefig(output / f"speedup-{query.lower()}.png")
    plt.close(fig)


def plot_threshold(rows, output):
    points = sorted((row for row in rows if row["scenario"] == "threshold"), key=lambda row: row["threshold"])
    query = points[0]["query"]
    thresholds = [row["threshold"] for row in points]
    fig, axis = plt.subplots(figsize=(7.1, 4.2), layout="constrained")
    axis.plot(thresholds, [row["median_ms"] for row in points], "s-", color=MODES["forkjoin"][1])
    axis.set_xscale("log", base=2)
    axis.set_xticks(thresholds, [str(value) for value in thresholds])
    axis.set(title=f"{query} · Порог Fork/Join при {points[0]['threads']} потоках",
             xlabel="Максимум первых рейсов на задачу (логарифмическая шкала)", ylabel="Медиана, мс")
    fig.savefig(output / f"threshold-{query.lower()}.png")
    plt.close(fig)


def plot_workers(workers, output):
    fig, axes = plt.subplots(1, 2, sharey=True, figsize=(9.2, 4.1), layout="constrained")
    query = workers[0]["query"]
    for axis, (role, title) in zip(axes, (("simplest", "Простая версия"), ("fastest", "Быстрая версия"))):
        rows = [row for row in workers if row["role"] == role]
        label, color, _ = MODES[rows[0]["mode"]]
        counts = sorted((int(row["routes"]) for row in rows), reverse=True)
        positions = range(1, len(counts) + 1)
        note = f" · порог {rows[0]['threshold']}" if rows[0]["mode"] == "forkjoin" else ""
        axis.bar(positions, [count / 1e6 for count in counts], color=color)
        axis.axhline(sum(counts) / len(counts) / 1e6, color="#78828d", linestyle="--", label="Равная доля")
        axis.set_xticks(list(positions))
        axis.set(title=f"{title}\n{label}{note}", xlabel="Потоки по убыванию нагрузки")
    axes[0].set_ylabel("Найдено маршрутов, млн")
    axes[0].yaxis.set_major_formatter(FuncFormatter(lambda value, _: f"{value:g}"))
    axes[1].legend(loc="upper right")
    fig.suptitle(f"{query} · Нагрузка потоков при P = {workers[0]['threads']}", fontweight="bold")
    fig.savefig(output / f"workers-{query.lower()}.png")
    plt.close(fig)


def main():
    parser = argparse.ArgumentParser(description="Графики замеров первого этапа лабораторной")
    parser.add_argument("output", type=Path, help="каталог результатов Stage1Benchmark")
    output = parser.parse_args().output
    environment = dict(line.split("=", 1) for line in (output / "environment.txt").read_text().splitlines())
    processors = int(environment["processors"])
    rows = summarize(read_csv(output / "samples.csv"))
    with (output / "summary.csv").open("w", newline="", encoding="utf-8") as destination:
        writer = csv.DictWriter(destination, fieldnames=rows[0].keys())
        writer.writeheader()
        for row in rows:
            writer.writerow({key: f"{value:.6f}" if isinstance(value, float) else value for key, value in row.items()})

    plt.rcParams.update({
        "figure.dpi": 165,
        "font.family": "DejaVu Sans",
        "font.size": 10,
        "axes.spines.top": False,
        "axes.spines.right": False,
        "axes.grid": True,
        "axes.axisbelow": True,
        "axes.grid.axis": "y",
        "grid.color": "#e4e9ef",
        "legend.frameon": False,
    })
    for query in sorted({row["query"] for row in rows}, key=lambda query: int(query[1:])):
        plot_scaling(rows, query, processors, output)
    plot_threshold(rows, output)
    plot_workers(read_csv(output / "workers.csv"), output)


if __name__ == "__main__":
    main()
