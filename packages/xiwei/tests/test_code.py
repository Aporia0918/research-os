"""程序线：循环边界算子、受限沙箱、同答异理。"""

import json

import pytest

from xiwei.api import call
from xiwei.code import Unsafe, run
from xiwei.engine import generate
from xiwei.read import read

SUM = "```python\ns = 0\nfor i in range(1, n + 1):\n    s += i\nprint(s)\n```\n这里 n = 10，用求和公式，输出是 55"


def test_reads_the_loop_bounds_as_premises_and_fills_n_from_the_text():
    p, claim = read(SUM)
    assert p.kind == "loop" and claim == "55"
    assert [(s.type, s.value) for s in p.slots] == [("start", "1"), ("stop", "n + 1")]
    assert p.source().startswith("n = 10\n")


def test_while_loop_gives_start_compare_and_stop():
    p, _ = read("i = 0\ntotal = 0\nwhile i < 5:\n    total += i * i\n    i += 1\nprint(total)")
    assert [(s.type, s.value) for s in p.slots] == [("start", "0"), ("cmp", "<"), ("stop", "5")]


def test_starting_from_zero_keeps_the_sum_but_breaks_the_formula():
    p, _ = read(SUM)
    roles = {t["new"]: t.get("role") for t in generate(p, methods=["arith"]).tried if t["slot"] == "c1"}
    assert roles["0"] == "reason" and roles["2"] == "differ"


def test_off_by_one_is_located_as_the_compare_premise():
    p, _ = read("i = 1\ns = 0\nwhile i <= 4:\n    s += i\n    i += 1\nprint(s)")
    q = p.with_value("c2", "<")
    r = json.loads(call("grade", json.dumps({"original": p.to_json(), "variant": q.to_json(), "answer": "10"})))
    assert r["verdict"] == "missed" and r["slots"] == ["c2"]


@pytest.mark.parametrize("code", ["import os\nprint(1)", "print(open('x'))", "x = 0\nwhile True:\n    x += 1\nprint(x)",
                                  "print(__import__('os'))", "print('hi')"])
def test_sandbox_refuses_what_it_cannot_vouch_for(code):
    with pytest.raises(Unsafe):
        run(code)


@pytest.mark.parametrize("src", ["print(10**10**10)", "x = 3\nx **= 10**9\nprint(x)", "print(1 << 10**9)",
                                 "s = 'ab' * 10**9\nprint(1)", "print(sum(range(10**12)))",
                                 "x = 2\nfor i in range(40):\n    x = x * x\nprint(x)"])
def test_sandbox_stops_numbers_too_big_to_compute(src):
    """大数乘方、移位、整段 range 求和都在 C 层算，步数计数管不到：先估大小，太大按不良定义停下，不卡死。"""
    with pytest.raises(Unsafe):
        run(src)


def test_sandbox_still_computes_ordinary_powers():
    assert run("t = 0\nfor i in range(1, 11):\n    t += i ** 2\nprint(t)") == 385
    assert run("print(2 ** 64 * 3)") == 3 * 2**64
