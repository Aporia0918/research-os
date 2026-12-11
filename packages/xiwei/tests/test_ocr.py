"""截图读题纠偏（计划书 2.2 难点二）：常见 OCR 错字按规则改回，改了什么逐条给学生看，读不出就交回草稿。"""

import json
from pathlib import Path

from xiwei import api
from xiwei.ocr import clean
from xiwei.read import read

SETS = Path(__file__).resolve().parent.parent / "sets"


def test_abs_bars_and_one_sided_limit():
    r = clean("求极限 lim(x→0t) 1x1/x")
    assert r["text"] == "求极限 lim(x→0+) |x|/x"
    assert len(r["fixes"]) == 2


def test_lim_split_over_lines_and_missing_paren():
    r = clean("求极限 lim\nx→2一\nIx-2I/（x-2")
    assert r["text"] == "求极限 lim(x→2-) |x-2|/(x-2)"
    assert "括号不配对，已补齐" in r["fixes"]


def test_clean_text_untouched():
    text = "求极限 lim(x→0) sin(x)/x"
    assert clean(text) == {"ok": True, "text": text, "fixes": [], "doubts": []}


def test_meaning_changing_fixes_are_offered_back_to_the_student():
    """改了式子意思的纠偏（加号、∞、绝对值竖线）要学生点一下：改后和原来认出的写法都给他挑；只是统一写法的不问。"""
    out = clean("求极限 lim(x→0t) 1x1/x")
    assert out["text"] == "求极限 lim(x→0+) |x|/x"
    assert [d["options"] for d in out["doubts"]] == [["0+", "0t"], ["|x|", "1x1"]]
    assert clean("求极限 lim(x->0) sin(x)/x")["doubts"] == []


def test_does_not_break_products():
    assert clean("求导 y = 2x(x+1)")["text"] == "求导 y = 2x(x+1)"


def test_synthetic_set_reads_after_cleaning():
    rows = [json.loads(line) for line in (SETS / "ocr-synthetic-31.jsonl").open()]
    original = {json.loads(line)["id"]: json.loads(line)["text"] for line in (SETS / "frozen-46.jsonl").open()}
    for row in rows:
        assert read(clean(row["text"])["text"])[0] == read(original[row["id"][1:]])[0], row["id"]


def test_api_read_returns_draft_when_unreadable():
    r = api.api_read("这张图里是一只猫", ocr=True)
    assert not r["ok"] and r["draft"] == "这张图里是一只猫" and r["fixes"] == []
    ok = api.api_read("求极限 lim(x→0t) 1x1/x", ocr=True)
    assert ok["ok"] and ok["fixes"]


def test_real_mlkit_errors_from_the_emulator():
    """模拟器上 ML Kit 识别冻结题集截图时真实出的错（42 道没读对的）。纠偏规则是看了这批错写的，这是回归测试，不是泛化结论。"""
    rows = [json.loads(line) for line in (SETS / "ocr-mlkit-42.jsonl").open()]
    original = {json.loads(line)["id"]: json.loads(line)["text"] for line in (SETS / "frozen-46.jsonl").open()}

    def right(text: str, rid: str) -> bool:
        try:
            return read(text)[0] == read(original[rid[1:]])[0]
        except ValueError:
            return False

    assert sum(right(r["text"], r["id"]) for r in rows) == 0
    assert sum(right(clean(r["text"])["text"], r["id"]) for r in rows) >= 18


def test_code_case_mixups_keep_python_keywords():
    """同一个词大小写认混：变量统一成小写，True/False/None 统一成 Python 的写法（不能变成 true）。"""
    text = "done = TRUE\nfor i in range(3):\n    done = True\nprint(done)"
    assert "done = True\n" in clean(text)["text"]
