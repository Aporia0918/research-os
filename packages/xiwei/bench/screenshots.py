"""截图读题的五类统计：照 App 的做法（原图一遍 + 放大二值化一遍，交给引擎比对、标核对）把每张截图归一类。

识别文字是模拟器上 App 打包的 ML Kit 认出来的（bench/ocr/*.jsonl，采集见 apps/xiwei-android 的 OcrDumpTest）。
用法：PYTHONPATH=. python bench/screenshots.py bench/ocr/heldout-5.jsonl [--single] [--literal] [--show 悄悄读错]
  --single 只认原图一遍、不标核对；--literal 式子按字面比；--only 只算某个题集；--show 打印某一类每张的原文、识别文字和标了什么。
"""
import argparse
import ast
import collections
import contextlib
import json
import re
from pathlib import Path

import sympy as sp

from xiwei.api import api_read
from xiwei.problem import to_expr

SETS = Path(__file__).parent.parent / "sets"
KINDS = ["读对", "读对但标了核对", "读错但标了核对", "读不出交给学生改", "悄悄读错"]


def key(r: dict, literal: bool = False) -> str | None:
    """读出的题，按意思比：程序题把槽填回去按语法树比（a =a + 1 和 a = a + 1 是同一段程序），
    式子按解析后的 SymPy 比（x e^x 和 xe^x 是同一个式子）。"""
    if not r.get("ok"):
        return None
    p = dict(r["problem"])
    if p["kind"] == "loop":
        vals = {s["id"]: s["value"] for s in p["slots"]}
        with contextlib.suppress(SyntaxError):
            p["expr"] = ast.dump(ast.parse(re.sub(r"⟨(c\d+)⟩", lambda m: vals[m.group(1)], p["expr"])))
    elif not literal:
        with contextlib.suppress(ValueError):
            p["expr"] = sp.srepr(to_expr(p["expr"], (p.get("var", "x"),)))
    return json.dumps(p, sort_keys=True, ensure_ascii=False)


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("dumps", nargs="+")
    ap.add_argument("--single", action="store_true")
    ap.add_argument("--show", choices=KINDS)
    ap.add_argument("--only", help="只算题集文件名里含这段字的，如 heldout-public")
    ap.add_argument("--literal", action="store_true", help="式子按字面比（旧口径：只差空格也算读错）")
    a = ap.parse_args()
    shots = collections.defaultdict(dict)
    for f in a.dumps:
        for d in map(json.loads, Path(f).read_text(encoding="utf-8").splitlines()):
            if a.only and a.only not in d["set"]:
                continue
            shots[(d["set"], d["i"], d["style"])][d["pass"]] = d["text"]
    truth, stat = {}, collections.Counter()
    for (s, i, style), passes in sorted(shots.items()):
        if (s, i) not in truth:
            text = json.loads((SETS / s).read_text(encoding="utf-8").splitlines()[i])["text"]
            truth[(s, i)] = text, key(api_read(text), a.literal)
        text, want = truth[(s, i)]
        if want is None or "x1" not in passes:  # 打字原文引擎都读不出的题不算
            continue
        alts = [] if a.single or "x2bin" not in passes else [passes["x2bin"]]
        r = api_read(passes["x1"], ocr=True, alts=alts)
        check = [] if a.single else r.get("check", [])
        right = key(r, a.literal) == want
        kind = KINDS[1 if check else 0] if right else KINDS[3] if not r["ok"] else KINDS[2 if check else 4]
        stat[(s, style, kind)] += 1
        if kind == a.show:
            print(f"--- {s}#{i} {style}\n  原文 {text!r}\n  识别 {passes['x1']!r}\n  另一遍 {alts!r}\n  标 {check}")
    for s, style in sorted({k[:2] for k in stat}):
        print(f"{s:24s} {style:6s} " + "  ".join(f"{k} {stat[(s, style, k)]}" for k in KINDS))
    total = {kind: sum(v for k, v in stat.items() if k[2] == kind) for kind in KINDS}
    print(f"{'合计':31s} " + "  ".join(f"{k} {n}" for k, n in total.items()) + f"  （共 {sum(total.values())} 张）")


if __name__ == "__main__":
    main()
