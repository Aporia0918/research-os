"""难题这一轮加的能力：振荡发散、非初等积分、换元分部后的步骤体检、主部抵消提醒、临界条件扫描、方法前提核查。"""

from __future__ import annotations

import pytest

from xiwei.api import api_critical, api_generate, api_traps
from xiwei.critical import critical_changes, scan
from xiwei.read import read, solution
from xiwei.solve import DIVERGE, FINITE, numeric_agrees, solve
from xiwei.steps import audit
from xiwei.traps import check


@pytest.mark.parametrize(("text", "kind"), [
    ("∫ 从 0 到 ∞，被积函数 sin(x) dx", DIVERGE),  # 振荡发散
    ("∫ 从 1 到 ∞，被积函数 sin(x)/x dx", FINITE),  # 条件收敛，Si(1) 这类特殊函数值
    ("∫ 从 4 到 ∞，被积函数 e^(-y)/y dy", FINITE),  # 非初等：只给数值
    ("∫ 从 1 到 ∞，被积函数 1/(x^3+1) dx", FINITE),  # 有理函数无穷限，原来超时
])
def test_hard_integrals_solve_and_check(text, kind):
    p, _ = read(text)
    a = solve(p)
    assert a.kind == kind and numeric_agrees(p, a)


def test_substitution_with_new_bounds_is_checked():
    p, _ = read("∫ 从 -∞ 到 ∞，被积函数 e^x/(1+e^(2x)) dx")
    good = audit(p, solution("令 u=e^x，原式 = ∫_0^∞ 1/(1+u^2) du = [arctan(u)]_0^∞ = π/2", p))
    bad = audit(p, solution("令 u=e^x，原式 = ∫_(-∞)^∞ 1/(1+u^2) du = π", p))
    assert good["verdict"] == "pass" and bad["first"] == 1 and bad["steps"][0]["status"] == "broken"


def test_coefficient_before_integral_is_kept():
    """以前 2∫… 的系数被丢掉，正确解答会误报。"""
    p, _ = read("∫ 从 0 到 4，被积函数 x ln(4x) dx")
    r = audit(p, solution("分部：∫_0^4 x ln(4x) dx = [x^2/2 ln(4x)]_0^4 - ∫_0^4 x/2 dx = 8ln(16) - 4 = 32ln(2) - 4", p))
    assert r["verdict"] == "pass"


def test_cancelled_equivalents_are_warned_even_if_answer_is_right():
    p, _ = read("求极限 lim(x→0) (1/sin(x)-1/x)")
    r = audit(p, solution("sin x~x，原式 = lim(x→0) (1/x-1/x) = 0", p))
    assert r["verdict"] == "pass" and r["warnings"] == [1] and "主部抵消" in r["why"]


def test_convergence_boundary_of_p_integral():
    p, _ = read("设 p=2，∫ 从 1 到 ∞，被积函数 1/x^p dx")
    sid = p.of("param")[0].id
    s = scan(p, sid)
    assert s["edges"] == ["1"]
    assert {"value": "1", "class": "发散"}.items() <= critical_changes(p, sid, s)[0].items()


def test_two_sided_convergence_window():
    p, _ = read("设 p=1/2，∫ 从 0 到 ∞，被积函数 x^p/(1+x^2) dx")
    assert scan(p, p.of("param")[0].id)["edges"] == ["-1", "1"]


def test_lhopital_needs_ratio_limit_and_equivalents_trap():
    lh = check(read("求极限 lim(x→∞) (x+sin(x))/x")[0])["lhopital"]
    assert lh["form"] == "∞/∞" and lh["ratioExists"] is False and lh["ok"] is False
    eq = check(read("求极限 lim(x→0) (sin(x)-tan(x))/x^3")[0])["equivalent"]
    assert eq["trap"] and eq["cancels"]
    assert check(read("求极限 lim(x→1) (sqrt(x)-x^(1/3))/(x-1)")[0])["equivalent"]["trap"] is False


# ---- 手机端的三个调用：临界变式进「你来改一处」，方法前提核查接在体检后，体检的依赖图用来排变式 ----


def test_critical_call_offers_the_value_across_the_boundary_without_the_answer():
    p, _ = read("设 p=2，∫ 从 1 到 ∞，被积函数 1/x^p dx")
    r = api_critical(p.to_json())
    row = r["premises"][0]
    assert r["ok"] and row["edges"] == ["1"] and [o["value"] for o in row["options"]] == ["1"]
    assert row["options"][0]["text"] == "p=1" and "发散" not in str(row["options"])  # 先预测，答案不进候选
    assert "发散" in row["regions"] and "有限值" in row["regions"]


def test_budgeted_scan_keeps_the_points_nearest_the_original_value():
    p, _ = read("设 k=1，求极限 lim(x→0+) sin(x)/x^k")
    sid = p.of("param")[0].id
    s = scan(p, sid, budget=1e-9)  # 只够算一个点：先算离原值最近的整数点，就是原值本身
    assert [v for v, _, _ in s["points"]] == ["1"]
    assert {c["value"] for c in critical_changes(p, sid, scan(p, sid, budget=30))} == {"1/2", "3/2"}


def test_traps_call_lists_both_methods_in_words():
    p, _ = read("求极限 lim(x→0) (sin(x)-tan(x))/x^3")
    items = {i["method"]: i for i in api_traps(p.to_json())["items"]}
    assert items["洛必达法则"]["ok"] and not items["等价无穷小替换"]["ok"]
    assert "主部抵消" in items["等价无穷小替换"]["why"]
    p, _ = read("求极限 lim(x→∞) (x+sin(x))/x")
    assert [i["ok"] for i in api_traps(p.to_json())["items"]] == [False]
    p, _ = read("求极限 lim(x→+∞) sin(x)/x")  # 分子来回摆、有界，不是 ∞/∞
    assert [(i["ok"], i["why"]) for i in api_traps(p.to_json())["items"]] == [(False, "不是 0/0 或 ∞/∞，不能用洛必达")]
    p, _ = read("设 p=2，∫ 从 1 到 ∞，被积函数 1/x^p dx")
    assert api_traps(p.to_json()) == {"ok": True, "items": []}  # 不是极限题不核查


def test_checkup_breaks_feed_variant_ranking_and_replay():
    p, _ = read("求极限 lim(x→0) (1-cos(x))/x^2")
    steps = ["(x^2/2)/x^2", "1/2"]
    a = audit(p, steps)
    assert "c1=oo" in a["breaks"]  # x→∞ 时 1−cos x ~ x²/2 不成立：AI 的第 1 步失效
    g = api_generate(p.to_json(), chain=steps, aiBreaks=a["breaks"])
    v = g["variant"]
    assert v["key"] in a["breaks"] and "第 1 步" in v["ai"]["text"] and "不能照搬" in v["ai"]["text"]
