"""Проверка результатов, сводная таблица и графики."""
import csv
from collections import defaultdict
from statistics import mean, stdev
import matplotlib
matplotlib.use('Agg')
import matplotlib.pyplot as plt
from matplotlib.ticker import FuncFormatter
from benchmark import ROOT, SIZES, REPEATS, SEED

ink, blue, teal, orange = '#152c43', '#2859ae', '#007d73', '#c05a20'
plt.rcParams.update({'text.color': ink, 'axes.labelcolor': ink, 'xtick.color': ink,
                     'ytick.color': ink, 'font.size': 11, 'axes.spines.top': False,
                     'axes.spines.right': False, 'axes.spines.left': False,
                     'axes.edgecolor': '#ccdae6', 'axes.titleweight': 'bold'})
groups = defaultdict(list)
stats = {}
for group in ('assignment', 'extra'):
    file = ROOT / f'{group}.csv'
    if group == 'extra' and not file.exists():
        break
    with file.open() as f:
        for r in csv.DictReader(f):
            assert r['status'] == 'PASS' and int(r['seed']) == SEED
            groups[r['series'], int(r['level']), int(r['maps']), int(r['partitions'])].append(r)
for key, rows in sorted(groups.items()):
    assert sorted(int(r['repeat']) for r in rows) == list(range(1, REPEATS+1))
    times = [float(r['elapsed_ms']) for r in rows]
    series, level, maps, parts = key
    result = dict(series=series, level=level, maps=maps, partitions=parts, n=len(times),
                  mean_ms=round(mean(times), 2), sd_ms=round(stdev(times), 2),
                  min_ms=min(times), max_ms=max(times))
    for field in ('paid','shuffle','nonempty','dlq','unique_dlq','retries'):
        values = {int(r[field]) for r in rows}
        assert len(values) == 1, (key, field)
        result[field] = values.pop()
    stats[key] = result
with (ROOT / 'summary.csv').open('w', newline='') as f:
    writer = csv.DictWriter(f, fieldnames=next(iter(stats.values())), lineterminator='\n')
    writer.writeheader()
    writer.writerows(stats.values())


def page(title, subtitle, panels=1):
    fig, axes = plt.subplots(1, panels, figsize=(11.5 if panels==1 else 14, 6), squeeze=False)
    fig.subplots_adjust(left=.095, right=.96, top=.76, bottom=.18, wspace=.23)
    fig.text(.055, .90, title, size=21, weight='bold')
    fig.text(.055, .833, subtitle, size=12, color='#486075')
    for ax in axes[0]:
        ax.grid(axis='y', color='#dfe8ef')
        ax.set_axisbelow(True)
        ax.tick_params(length=0, pad=8)
        ax.yaxis.set_major_formatter(FuncFormatter(lambda n, _: f'{n:,.0f}'.replace(',', ' ')))
    return fig, axes[0]


def curve(ax, series, level, color, label, marker):
    data = [stats[series, level, n, 4] if series=='map' else stats[series, level, 4, n] for n in SIZES]
    ax.errorbar(range(len(SIZES)), [r['mean_ms'] for r in data], yerr=[r['sd_ms'] for r in data],
                color=color, marker=marker, lw=2.4, ms=7, elinewidth=1.3, capsize=4, label=label)
    ax.set_xticks(range(len(SIZES)), SIZES)
    ax.set_ylabel('Время выполнения, мс')


def save(fig, name):
    fig.savefig(ROOT / f'{name}.png', dpi=160)
    plt.close(fig)


fig, (ax,) = page('Время выполнения при разном числе партиций',
    '4 Map-воркера   •   50 000 заказов   •   Среднее ± выборочное стандартное отклонение за 3 запуска')
curve(ax, 'assignment', 1, blue, 'Уровень 1, без Combiner', 'o')
curve(ax, 'assignment', 2, teal, 'Уровень 2, с Combiner', 's')
ax.set_ylim(0, ax.get_ylim()[1]*1.18)
ax.legend(frameon=False, loc='upper center', ncol=2)
ax.set_xlabel('Число партиций и Reduce-воркеров', labelpad=10)
save(fig, 'scalability')

nums = [stats['assignment', l, 4, 4]['shuffle'] for l in (1, 2, 4)]
ratio = f'{nums[0]/nums[1]:.2f}'.replace('.', ',')
fig, (ax,) = page('Количество записей в журнале shuffle',
    f'4 Map-воркера и 4 партиции   •   Сокращение в {ratio} раза с Combiner   •   Ещё {nums[2]-nums[1]} записи при повторах')
bars = ax.bar(range(3), nums, width=.52, color=[blue, teal, orange])
ax.bar_label(bars, labels=[f'{n:,}'.replace(',', ' ') for n in nums], padding=6, weight='bold', fontsize=13)
ax.set_ylim(0, max(nums)*1.14)
ax.set_ylabel('Записей за запуск')
ax.set_xticks(range(3), ['Уровень 1\nБез Combiner','Уровень 2\nС Combiner','Уровень 4\nС Combiner и повторами'])
save(fig, 'shuffle')

if ('map', 1, 1, 4) in stats:
    fig, axes = page('Как меняется время при увеличении числа воркеров',
        'Отдельные серии   •   У каждой панели своя шкала времени   •   Среднее ± стандартное отклонение за 3 запуска', 2)
    for level, ax in enumerate(axes, 1):
        curve(ax, 'reduce', level, blue, 'Меняем Reduce, Map = 4', 'o')
        curve(ax, 'map', level, orange, 'Меняем Map, Reduce = 4', 's')
        ax.set_title('Уровень 1 без Combiner' if level==1 else 'Уровень 2 с Combiner', pad=12)
        ax.set_xlabel('Число воркеров в изменяемой группе', labelpad=10)
        ax.set_ylim(0, ax.get_ylim()[1]*1.24)
        ax.legend(frameon=False, loc='upper right', fontsize=10)
    save(fig, 'workers')
