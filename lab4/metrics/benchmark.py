"""Запускать после сборки student-java. Каждый процесс запускает один уровень."""
import argparse
import csv
import json
import random
import re
import subprocess
from pathlib import Path
from time import perf_counter_ns

ROOT = Path(__file__).resolve().parent
SIZES = (1, 2, 4, 8, 16, 32)
SEED = 404
REPEATS = 3


def measure(series, level, maps, partitions, repeat, log):
    command = ['./student-java/run.sh', '--level', str(level), '--map-workers', str(maps),
               '--partitions', str(partitions), '--seed', str(SEED)]
    start = perf_counter_ns()
    run = subprocess.run(command, cwd=ROOT.parent, stdout=subprocess.PIPE,
                         stderr=subprocess.STDOUT, text=True)
    ms = (perf_counter_ns() - start) / 1e6
    print(f'{series} #{repeat} {ms:.3f} ms  {" ".join(command)}', file=log)
    print(run.stdout, file=log, flush=True)
    if run.returncode or 'PASS' not in run.stdout:
        raise RuntimeError(run.stdout)
    paid, shuffle, counts, dlq, unique, retries = re.search(
        r'PAID=(\d+)\s+shuffle=(\d+)\s+по партициям=(\[.*?\])\s+'
        r'DLQ=(\d+) \(уникальных (\d+)\)\s+повторных выдач=(\d+)', run.stdout).groups()
    bins = json.loads(counts)
    assert len(bins) == partitions and sum(bins) == int(shuffle)
    return dict(series=series, level=level, maps=maps, partitions=partitions, repeat=repeat,
                seed=SEED, elapsed_ms=round(ms, 3), paid=paid, shuffle=shuffle,
                nonempty=sum(bool(n) for n in bins), counts=counts, dlq=dlq,
                unique_dlq=unique, retries=retries, status='PASS')


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('group', choices=['assignment', 'extra'])
    group = parser.parse_args().group
    jobs = [('assignment' if group == 'assignment' else 'reduce', level, 4, n)
            for level in (1, 2) for n in SIZES]
    if group == 'assignment':
        jobs.append(('assignment', 4, 4, 4))
    else:
        jobs.extend(('map', level, n, 4) for level in (1, 2) for n in SIZES)
    rng = random.Random(SEED)
    with (ROOT / f'{group}.csv').open('w', newline='') as out, (ROOT / f'{group}.log').open('w') as log:
        writer = None
        for repeat in range(1, REPEATS + 1):
            rng.shuffle(jobs)
            for job in jobs:
                row = measure(*job, repeat, log)
                if writer is None:
                    writer = csv.DictWriter(out, fieldnames=row)
                    writer.writeheader()
                writer.writerow(row)
                out.flush()
            print(group, repeat, 'PASS', flush=True)


if __name__ == '__main__':
    main()
