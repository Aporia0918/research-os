"""难题体检和「你来改一处」压力测试：bench/hard_cases.py 的 20 道难题、40 份解答，走 App 同一套读题、拆链、体检。

用法：PYTHONPATH=. python bench/hard_bench.py 输出.json
"""

from __future__ import annotations

import json
import statistics
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from bench.hard_cases import HARD  # noqa: E402
from xiwei.read import read, solution  # noqa: E402
from xiwei.steps import audit, menu, whatif  # noqa: E402

FLAGGED = {"premise", "method", "calc", "review"}


def run(text: str, ai: str) -> dict:
    p, _ = read(text)
    t = time.perf_counter()
    c = solution(ai, p)
    r = audit(p, c) if c else {"verdict": "no-chain", "first": None, "steps": [], "why": "没读出等式链"}
    return {"p": p, "chain": c, "verdict": r["verdict"], "first": r["first"], "why": r["why"], "warnings": r.get("warnings", []),
            "steps": [(s["text"], s["status"]) for s in r["steps"]], "seconds": round(time.perf_counter() - t, 3)}


def main(out: str) -> None:
    rows, edits = [], []
    for pid, text, good, bad, at, note in HARD:
        g, b = run(text, good), run(text, bad)
        rows.append({"id": pid, "note": note, "injectedAt": at,
                     "correct": {k: v for k, v in g.items() if k != "p"}, "injected": {k: v for k, v in b.items() if k != "p"}})
        p = g["p"]
        for row in menu(p):
            for o in row["options"]:
                t = time.perf_counter()
                try:
                    w = whatif(p, row["id"], o["value"], None, None, g["chain"] or None, None)
                except Exception as e:  # noqa: BLE001
                    w = {"ok": False, "error": type(e).__name__}
                edits.append({"id": pid, "slot": row["label"], "to": o["text"], "ok": w["ok"], "verdict": w.get("verdict"),
                              "aiFirst": (w.get("ai") or {}).get("first"), "seconds": round(time.perf_counter() - t, 3)})
    real = [r for r in rows if r["injectedAt"] is not None]
    judged = [e for e in edits if e["ok"]]
    times = [r[k]["seconds"] for r in rows for k in ("correct", "injected")]
    summary = {
        "题数": len(rows), "解答份数": 2 * len(rows),
        "正确解答读出等式链": sum(bool(r["correct"]["chain"]) for r in rows),
        "正确解答链里能核对的步数（不含?）": sum(s == "ok" for r in rows for _, s in r["correct"]["steps"]),
        "正确解答通过": sum(r["correct"]["verdict"] == "pass" for r in rows),
        "正确解答误报": [r["id"] for r in rows if r["correct"]["verdict"] in FLAGGED],
        "正确解答判不了（有?或没读出）": [r["id"] for r in rows if r["correct"]["verdict"] in ("unsure", "no-chain")],
        "带错解答（值不相等的）": len(real),
        "标出错误": sum(r["injected"]["verdict"] in FLAGGED for r in real),
        "定位到注入那一步": sum(r["injected"]["first"] == r["injectedAt"] for r in real),
        "没标出": [r["id"] for r in real if r["injected"]["verdict"] not in FLAGGED],
        "答案碰巧对的错（按设计查不出）": [r["id"] for r in rows if r["injectedAt"] is None],
        "其中由主部抵消提醒标出": [r["id"] for r in rows if r["injectedAt"] is None and r["injected"].get("warnings")],
        "正确解答误提醒": [r["id"] for r in rows if r["correct"].get("warnings")],
        "改一处候选": len(edits), "能判": len(judged),
        "答案变了": sum(e["verdict"] == "changed" for e in judged), "答案不变": sum(e["verdict"] == "same" for e in judged),
        "改完题不成立": sum(e["verdict"] == "ill" for e in judged), "先不判": len(edits) - len(judged),
        "AI 方法步失效": sum(e["aiFirst"] is not None for e in judged),
        "体检耗时中位数/最大（秒）": [round(statistics.median(times), 3), max(times)],
        "改一处耗时中位数/最大（秒）": [round(statistics.median([e["seconds"] for e in edits]), 3), max(e["seconds"] for e in edits)],
    }
    Path(out).write_text(json.dumps({"summary": summary, "rows": rows, "edits": edits}, ensure_ascii=False, indent=1))
    print(json.dumps(summary, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "bench/hard-输出.json")
