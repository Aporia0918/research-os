"""难题这一轮加的能力：振荡发散、非初等积分、换元分部后的步骤体检、主部抵消提醒、临界条件扫描、方法前提核查。"""

from __future__ import annotations

import pytest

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
