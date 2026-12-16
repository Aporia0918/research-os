"""临界条件变式实测：14 道含参的反常积分和极限，收敛域（或分段）是教材里写明的，拿来对照扫出的边界。

用法：PYTHONPATH=. python bench/critical_bench.py 输出.json
"""

from __future__ import annotations

import json
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from xiwei.critical import critical_changes, describe, scan  # noqa: E402
from xiwei.read import read  # noqa: E402

LAMAR_CT = "https://tutorial.math.lamar.edu/Classes/CalcII/ImproperIntegralsCompTest.aspx"
LT77 = ("https://math.libretexts.org/Bookshelves/Calculus/Calculus_(OpenStax)/07%3A_Techniques_of_Integration/"
        "7.07%3A_Improper_Integrals")
LT48 = ("https://math.libretexts.org/Bookshelves/Calculus/Calculus_(OpenStax)/04%3A_Applications_of_Derivatives/"
        "4.08%3A_LHopitals_Rule")
# （题目，教材给的边界，出处）；边界写成扫描结果里 edges 的样子
CASES = [
    ("设 p=2，∫ 从 1 到 ∞，被积函数 1/x^p dx", ["1"], LAMAR_CT),
    ("设 p=1/2，∫ 从 0 到 1，被积函数 1/x^p dx", ["1"], LAMAR_CT),
    ("设 s=2，∫ 从 0 到 ∞，被积函数 e^(-s x) dx", ["0"], LT77),
    ("设 s=2，∫ 从 0 到 ∞，被积函数 x e^(-s x) dx", ["0"], LT77),
    ("设 s=1，∫ 从 0 到 ∞，被积函数 e^(-s x) cos(2x) dx", ["0"], LT77),
    ("设 a=1，∫ 从 0 到 ∞，被积函数 e^(a x) e^(-3 x) dx", ["3"], LT77),
    ("设 p=2，∫ 从 2 到 ∞，被积函数 1/(x ln(x)^p) dx", ["1"], LAMAR_CT),
    ("设 p=1，∫ 从 0 到 1，被积函数 x^p ln(x) dx", ["-1"], LAMAR_CT),
    ("设 p=1/2，∫ 从 0 到 ∞，被积函数 x^p/(1+x^2) dx", ["-1", "1"], LAMAR_CT),
    ("设 p=1，∫ 从 1 到 ∞，被积函数 sin(x)/x^p dx", ["0"], LAMAR_CT),
    ("设 k=2，求极限 lim(x→∞) ln(x)/x^k", ["0"], LT48),
    ("设 k=1，求极限 lim(x→0+) x^k ln(x)", ["0"], LT48),
    ("设 k=3，求极限 lim(x→∞) e^x/x^k", [], LT48),
    ("设 k=1，求极限 lim(x→0+) sin(x)/x^k", ["1"], LT48),
]


def main(out: str) -> None:
    rows = []
    for text, want, src in CASES:
        p, _ = read(text)
        sid = p.of("param")[0].id
        t = time.perf_counter()
        s = scan(p, sid)
        cc = critical_changes(p, sid, s)
        rows.append({"text": text, "want": want, "got": s["edges"], "match": s["edges"] == want, "src": src,
                     "regions": describe(p, sid, s), "unknown": s["unknown"], "critical": cc,
                     "seconds": round(time.perf_counter() - t, 2)})
        print(rows[-1]["match"], text, s["edges"], "|", rows[-1]["regions"], "| ?", s["unknown"], rows[-1]["seconds"])
    summary = {"题数": len(rows), "边界和教材一致": sum(r["match"] for r in rows),
               "不一致": [r["text"] for r in rows if not r["match"]],
               "出了临界变式": sum(bool(r["critical"]) for r in rows),
               "单题耗时最大（秒）": max(r["seconds"] for r in rows)}
    Path(out).write_text(json.dumps({"summary": summary, "rows": rows}, ensure_ascii=False, indent=1))
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "bench/critical-输出.json")
