"""App 里的 AI 解答体检和「你来改一处」用补充方案二实验 A 的 24 份解答跑一遍，数字写进 bench/steps-输出.json。

和 11-27 的原理验证脚本不同：这里用的是 App 自己的读题、变式算子和判定函数（xiwei/steps.py），
所以「你来改一处」的候选改法是 App 菜单里真给学生的那些，个数和原理验证的 75 种不一样，分开报。
用法：PYTHONPATH=. python bench/steps_bench.py
"""

from __future__ import annotations

import json
import statistics
import sys
import time
from pathlib import Path

import sympy as sp

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from tests.test_steps import CORRECT, INJECTED  # noqa: E402
from xiwei.read import read  # noqa: E402
from xiwei.steps import audit, chain, menu, whatif  # noqa: E402


def timed(f, *args):
    t = time.perf_counter()
    out = f(*args)
    return out, time.perf_counter() - t


def spread(xs) -> list[float]:
    xs = list(xs)
    return [round(statistics.median(xs), 3), max(xs)]


def main() -> None:
    audits, edits = [], []
    for text, steps in CORRECT:
        p, _ = read(text)
        c = chain(p, steps)
        a, t = timed(audit, p, c)
        audits.append({"text": text, "kind": "correct", "verdict": a["verdict"], "first": a["first"], "seconds": round(t, 3)})
        for row in menu(p):
            for o in row["options"]:
                r, t = timed(whatif, p, row["id"], o["value"], None, None, c, None)
                edits.append({"text": text, "slot": row["label"], "to": o["text"], "verdict": r.get("verdict"),
                              "ai": (r.get("ai") or {}).get("text"), "aiMethodStep": (r.get("ai") or {}).get("first"),
                              "ok": r["ok"], "seconds": round(t, 3)})
    for text, steps, at, want in INJECTED:
        p, _ = read(text)
        a, t = timed(audit, p, chain(p, steps))
        audits.append({"text": text, "kind": "injected", "injectedAt": at, "want": want, "verdict": a["verdict"],
                       "first": a["first"], "why": a["why"], "seconds": round(t, 3)})
    correct = [a for a in audits if a["kind"] == "correct"]
    injected = [a for a in audits if a["kind"] == "injected"]
    judged = [e for e in edits if e["ok"]]
    changed = [e for e in judged if e["verdict"] == "changed"]
    summary = {
        "正确解答误报": f"{sum(a['verdict'] != 'pass' for a in correct)}/{len(correct)}",
        "注入错误定位到注入的那一步": f"{sum(a['first'] == a['injectedAt'] for a in injected)}/{len(injected)}",
        "注入错误判成条件相关": sum(a["verdict"] == "premise" for a in injected),
        "注入错误判成方法或计算错误": sum(a["verdict"] in ("method", "calc") for a in injected),
        "注入错误待复核（分不清算错还是看错条件）": sum(a["verdict"] == "review" for a in injected),
        "你来改一处：菜单里的改法": len(edits),
        "判定出结果": len(judged),
        "答案改变": len(changed),
        "其中 AI 原解法的方法步骤不能照搬": sum(e["aiMethodStep"] is not None for e in changed),
        "答案不变": sum(e["verdict"] == "same" for e in judged),
        "改后题目不成立": sum(e["verdict"] == "ill" for e in judged),
        "求解器与数值复核对不上、不判": len(edits) - len(judged),
        "体检耗时中位/最长(秒)": spread(a["seconds"] for a in audits),
        "改一处判定耗时中位/最长(秒)": spread(e["seconds"] for e in edits),
        "环境": f"电脑上，Python {sys.version.split()[0]}，SymPy {sp.__version__}",
    }
    out = Path(__file__).with_name("steps-输出.json")
    out.write_text(json.dumps({"summary": summary, "audits": audits, "edits": edits}, ensure_ascii=False, indent=1))
    print(json.dumps(summary, ensure_ascii=False, indent=1))


if __name__ == "__main__":
    main()
