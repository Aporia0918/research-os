"""照 App 的一次会话计时：读题 → 承重墙排序 → 出 3 道变式 → 逐道判分（填标准答案）。

用法：PYTHONPATH=. python bench/session.py sets/frozen-46.jsonl [...] [--verify] [--json 输出.json]
每道题报各步耗时；最后报各步的中位、P95、最长和一道题整轮的总耗时。
first 是点「出题」到第一道变式出来要等多久（学生真正干等的那一下）；--verify 按核验模式走，不排承重墙。
"""
import argparse
import json
import statistics
import time
from pathlib import Path

from xiwei.api import api_cdg, api_generate, api_grade, api_read

STEPS = ["read", "cdg", "generate", "grade", "total", "first"]


def session(text: str, verify: bool = False) -> dict[str, float] | None:
    t, cost = time.perf_counter(), dict.fromkeys(STEPS, 0.0)

    def lap(step: str) -> None:
        nonlocal t
        now = time.perf_counter()
        cost[step] += now - t
        t = now

    r = api_read(text)
    lap("read")
    if not r["ok"]:
        return None
    if not verify:
        api_cdg(r["problem"], r["methods"])
    lap("cdg")
    exclude = []
    for asked in range(3):
        g = api_generate(r["problem"], {}, r["methods"], None, exclude, asked)
        lap("generate")
        if asked == 0:
            cost["first"] = cost["generate"]
        v = g.get("variant")
        if not v:
            break
        exclude.append(v["key"])
        api_grade(r["problem"], v["problem"], v["answer"]["text"], {}, methods=r["methods"])
        lap("grade")
    cost["total"] = sum(cost[s] for s in STEPS[:4])
    return cost


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("sets", nargs="+")
    ap.add_argument("--json")
    ap.add_argument("--verify", action="store_true")
    a = ap.parse_args()
    rows = []
    for f in a.sets:
        for line in Path(f).read_text(encoding="utf-8").splitlines():
            q = json.loads(line)
            if (c := session(q["text"], a.verify)) is not None:
                rows.append({"id": q["id"], **{k: round(v, 4) for k, v in c.items()}})
    for s in STEPS:
        xs = sorted(r[s] for r in rows)
        p95 = xs[int(0.95 * (len(xs) - 1))]
        print(f"{s:9s} 中位 {statistics.median(xs):.3f}s  P95 {p95:.3f}s  最长 {xs[-1]:.3f}s  合计 {sum(xs):.1f}s")
    print(f"题数 {len(rows)}")
    if a.json:
        Path(a.json).write_text(json.dumps(rows, ensure_ascii=False, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
