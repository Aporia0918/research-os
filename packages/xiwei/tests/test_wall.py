"""找承重墙：学生点的前提一改答案就变，才算承重墙；改了答案不变的前提不出题。"""

from __future__ import annotations

from xiwei.api import api_generate, api_read


def test_side_is_load_bearing_and_abs_is_not():
    p = api_read("lim(x→0+) |x|/x")["problem"]
    side = api_generate(p, slots=["c2"])
    assert side["wall"] is True and side["variant"]["changed"] == "c2"
    # x→0⁺ 时去掉 |x| 答案仍是 1：不是承重墙
    absolute = api_generate(p, slots=["c3", "c4"])
    assert absolute["wall"] is False and absolute["variant"] is None and absolute["stop"] is False


def test_without_slots_nothing_changes():
    p = api_read("lim(x→0+) |x|/x")["problem"]
    assert "wall" not in api_generate(p)
