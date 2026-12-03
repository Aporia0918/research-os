"""生成 core 的 FSRS 对照数据：用 py-fsrs（FSRS-6 现行公式）跑几条复测序列，Kotlin 实现必须逐步对上。

析微按天复测，不用分钟级学习步，所以调度器设成 learning_steps=()、relearning_steps=()、不加随机扰动。
用法：pip install fsrs==6.3.4 && python fsrs_golden.py > ../core/src/test/resources/fsrs-golden.json
"""

import json
from datetime import UTC, datetime, timedelta

from fsrs import Card, Rating, Scheduler

SEQUENCES = [  # （距上次复测的天数, 评分）；第一项是首次作答
    [(0, 3), (1, 3), (3, 3), (8, 3), (20, 3)],
    [(0, 1), (1, 1), (1, 3), (2, 3), (5, 2)],
    [(0, 4), (10, 3), (0, 1), (2, 3)],
    [(0, 3), (2, 1), (1, 3), (4, 4), (30, 3)],
]

scheduler = Scheduler(learning_steps=(), relearning_steps=(), enable_fuzzing=False)
start = datetime(2026, 12, 3, 8, tzinfo=UTC)
out = []
for seq in SEQUENCES:
    card, now, steps = Card(due=start), start, []
    for gap, rating in seq:
        now += timedelta(days=gap, minutes=1)  # 隔 0 天也晚一分钟，和真实作答一样有先后
        card, _ = scheduler.review_card(card, Rating(rating), now)
        steps.append({"atMillis": int(now.timestamp() * 1000), "rating": rating, "stability": card.stability,
                      "difficulty": card.difficulty, "dueMillis": int(card.due.timestamp() * 1000)})
    out.append(steps)
print(json.dumps({"fsrs": "6.3.4", "parameters": list(scheduler.parameters), "sequences": out}, indent=1))
