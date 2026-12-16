"""方法前提核查实测：hard-41 里 15 道极限 + 2 道洛必达反例。want 是人工按教材判的（洛必达两条前提是否都满足；
各项天真替换成等价无穷小会不会错或主部抵消）。用法：PYTHONPATH=. python bench/traps_bench.py 输出.json"""

from __future__ import annotations

import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from xiwei.read import read  # noqa: E402
from xiwei.traps import check  # noqa: E402

WIKI = "https://en.wikipedia.org/wiki/L%27H%C3%B4pital%27s_rule"
SETS = Path(__file__).resolve().parents[1] / "sets" / "hard-41.jsonl"
# id → (洛必达两条都满足？None=不是分式，等价替换是陷阱？None=没有能换的)
WANT = {"hd-L4": (True, False), "hd-L6": (True, None), "hd-L7": (None, False), "hd-L9": (None, None),
        "hd-L10": (None, True), "hd-L11": (None, None), "hd-LT19": (True, True), "hd-LT20": (True, True),
        "hd-LT22": (True, True), "hd-LT47": (True, True), "hd-LT2": (True, None), "hd-LT3": (True, None),
        "hd-LT25": (None, None), "hd-LT26": (True, False), "hd-LT43": (False, None),
        "wiki-1": (False, None), "wiki-2": (False, None)}
EXTRA = [("wiki-1", "求极限 lim(x→∞) (x+sin(x))/x", WIKI), ("wiki-2", "求极限 lim(x→∞) (x-sin(x))/(x+sin(x))", WIKI)]


def main(out: str) -> None:
    items = [(d["id"], d["text"], d["src"]) for d in map(json.loads, SETS.read_text().splitlines()) if d["id"] in WANT]
    rows = []
    for pid, text, src in [*items, *EXTRA]:
        p, _ = read(text)
        r = check(p)
        lh, eq = r["lhopital"], r["equivalent"]
        got = (None if lh is None else lh["ok"], None if eq is None else eq["trap"])
        rows.append({"id": pid, "text": text, "src": src, "want": WANT[pid], "got": got, "match": tuple(WANT[pid]) == got,
                     "lhopital": lh, "equivalent": eq})
        print(rows[-1]["match"], pid, text, got, WANT[pid], (lh or {}).get("why"), "|", (eq or {}).get("why"))
    summary = {"题数": len(rows), "两项都和人工判断一致": sum(r["match"] for r in rows),
               "洛必达前提不满足": [r["id"] for r in rows if r["got"][0] is False],
               "等价替换陷阱": [r["id"] for r in rows if r["got"][1]],
               "不一致": [r["id"] for r in rows if not r["match"]]}
    Path(out).write_text(json.dumps({"summary": summary, "rows": rows}, ensure_ascii=False, indent=1))
    print(json.dumps(summary, ensure_ascii=False))


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "bench/traps-输出.json")
