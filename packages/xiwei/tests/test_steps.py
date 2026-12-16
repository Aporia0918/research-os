"""AI 解答体检与「你来改一处」。算例沿用补充方案二实验 A 的 12 份正确解答、12 份注入一处常见错误的解答，
写成手机端的等式链（同一极限或积分里被求式的写法，最后一项是数）；分段积分 C9 只保留最后的数。"""

from __future__ import annotations

import pytest

from xiwei.api import api_checkup, api_edits, api_read, api_whatif
from xiwei.read import read, solution
from xiwei.steps import audit, chain

L = "求极限 lim(x→{}) {}"
CORRECT = [
    (L.format("0", "sin(x)/x"), ["x/x", "1"]),
    (L.format("0", "(e^(2x)-1)/x"), ["2*x/x", "2"]),
    (L.format("0", "(1-cos(x))/x^2"), ["(x^2/2)/x^2", "1/2"]),
    (L.format("0⁺", "sqrt(x^2)/x"), ["x/x", "1"]),
    (L.format("+∞", "(3x^2+1)/(x^2-2)"), ["(3+1/x^2)/(1-2/x^2)", "3"]),
    (L.format("1", "(x^2-1)/(x-1)"), ["x+1", "2"]),
    (L.format("0", "ln(1+3x)/x"), ["3/(1+3*x)", "3"]),
    (L.format("+∞", "(1+1/x)^x"), ["E"]),
    ("求 ∫_0^2 |x-1| dx", ["1"]),
    ("求 ∫_(-1)^1 x dx", ["0"]),
    ("求 ∫_0^2 sqrt(x^2) dx", ["x", "2"]),
    ("设 a=2，求 lim(x→+∞) sqrt(a^2*x^2+1)/x", ["a*sqrt(1+1/(a^2*x^2))", "a"]),
]
# （题目，AI 的等式链，注入在第几步，体检应判的类别）
INJECTED = [
    (L.format("1", "(x^2+1)/(x+1)"), ["2*x", "2"], 1, "premise"),  # 不是 0/0 仍用洛必达
    (L.format("+∞", "sin(x)/x"), ["x/x", "1"], 1, "premise"),  # x→∞ 时用 sin x~x
    (L.format("0⁻", "|x|/x"), ["x/x", "1"], 1, "premise"),  # 左侧当右侧去绝对值
    (L.format("0", "(tan(x)-sin(x))/x^3"), ["(x-x)/x^3", "0"], 1, "method"),  # 加减中做等价替换
    (L.format("+∞", "(1+1/x)^x"), ["1^x", "1"], 1, "premise"),  # 1^∞ 当成 1
    ("求 ∫_0^2 |x-1| dx", ["x-1", "0"], 1, "premise"),  # 绝对值积分不分段
    ("求 ∫_(-1)^2 x dx", ["0"], 1, "review"),  # 非对称区间当奇函数抵消（只有一步：分不清算错还是看错）
    ("求 ∫_(-1)^1 1/x^2 dx", ["-2"], 1, "calc"),  # 跨奇点直接用牛顿-莱布尼茨
    ("设 a=-2，求 lim(x→+∞) sqrt(a^2*x^2+1)/x", ["a*sqrt(1+1/(a^2*x^2))", "a"], 1, "premise"),  # a<0 时 √(a²)=a
    (L.format("1", "(x^2-1)/(x-1)"), ["x+1", "3"], 2, "review"),  # 约分后代入算错
    ("求 ∫_(-2)^0 sqrt(x^2) dx", ["x", "-2"], 1, "premise"),  # 去根号未看 x 的范围
    (L.format("0⁺", "|x|/x"), ["-x/x", "-1"], 1, "premise"),  # 方向取反
]


@pytest.mark.parametrize(("text", "steps"), CORRECT)
def test_correct_solution_passes(text, steps):
    p, _ = read(text)
    r = audit(p, chain(p, steps))
    assert r["verdict"] == "pass" and r["first"] is None
    assert any(s["depends"] for s in r["steps"])  # 每份正确解答至少有一步依赖某个前提：改一处就失效


@pytest.mark.parametrize(("text", "steps", "at", "verdict"), INJECTED)
def test_injected_error_is_located(text, steps, at, verdict):
    p, _ = read(text)
    r = audit(p, chain(p, steps))
    assert r["first"] == at and r["verdict"] == verdict and f"第 {at} 步" in r["why"]
    assert r["steps"][at - 1]["status"] == "broken"


def test_premise_verdict_names_the_condition():
    p, _ = read(L.format("+∞", "sin(x)/x"))
    assert "x→∞ 改成 x→0" in audit(p, ["x/x", "1"])["why"]


def test_unknown_step_is_not_judged():
    p, _ = read(L.format("0", "sin(1/x)"))  # 振荡，求解器算不出
    r = audit(p, chain(p, ["0"]))
    assert r["verdict"] == "unsure" and r["steps"][0]["status"] == "unknown"


def test_solution_chain_from_text_and_latex():
    t = "求极限 lim(x→0) sin(x)/x。解：由等价无穷小，原式 = lim(x→0) x/x = 1。"
    assert solution(t, read(t)[0]) == ["x/x", "1"]
    t = "求 $\\lim_{x\\to 0}\\frac{\\sin x}{x}$。解：$\\lim_{x\\to 0}\\frac{\\sin x}{x} = \\lim_{x\\to 0}\\frac{x}{x} = 1$"
    assert solution(t, read(t)[0]) == ["x/x", "1"]
    t = "求 ∫_0^2 |x-1| dx。答：∫_0^2 |x-1| dx = ∫_0^1 (1-x) dx + ∫_1^2 (x-1) dx = 1"
    p = read(t)[0]  # 分段后的两个积分（换了上下限）照字面单独算，这一步也核对上，不再跳过
    assert solution(t, p) == ["Integral((1-x), (x, 0, 1)) + Integral((x-1), (x, 1, 2))", "1"]
    assert audit(p, solution(t, p))["verdict"] == "pass"


def test_chain_drops_restated_problem_and_rejects_open_end():
    p, _ = read(L.format("0", "sin(x)/x"))
    assert chain(p, ["sin(x)/x", "x/x", "1"]) == ["x/x", "1"]
    assert chain(p, ["x/x"]) == []  # 最后一项不是数
    assert chain(read("求 ∫_0^1 x dx")[0], ["发散"]) == ["发散"]


def test_checkup_api():
    p = api_read(L.format("0⁻", "|x|/x"))["problem"]
    r = api_checkup(p, ["x/x", "1"])
    assert r["ok"] and r["verdict"] == "premise" and [s["status"] for s in r["steps"]] == ["broken", "ok"]


def test_edits_menu_has_no_answers():
    r = api_edits(api_read(L.format("0", "sin(x)/x"))["problem"])
    assert r["ok"] and {row["id"] for row in r["premises"]} >= {"c1", "c2"}
    assert all(set(o) == {"key", "value", "text"} for row in r["premises"] for o in row["options"])


def test_whatif_changed_and_ai_step():
    p = api_read(L.format("0", "sin(x)/x"))["problem"]
    r = api_whatif(p, "c1", "oo", "change", "0", ["x/x", "1"], ["equivalent"])
    assert r["ok"] and r["verdict"] == "changed" and r["after"]["text"] == "0"
    assert r["predicted"] is True and r["guessRight"] is True
    assert r["ai"]["first"] == 1 and "不能照搬" in r["ai"]["text"]


def test_whatif_same_and_wrong_prediction():
    p = api_read(L.format("0", "sin(x)/x"))["problem"]
    r = api_whatif(p, "c2", "+", "change", "2")
    assert r["verdict"] == "same" and r["predicted"] is False and r["guessRight"] is False


def test_whatif_ill_defined_says_why():
    p = api_read("求 ∫_0^1 x dx")["problem"]
    r = api_whatif(p, "c1", "2", "same")  # 下限 2 大于上限 1：不是不成立，SymPy 照常给 -3/2
    assert r["ok"] and r["verdict"] in ("changed", "ill")
    r = api_whatif(api_read(L.format("0", "x*sin(1/x)"))["problem"], "c1", "oo", "same")
    assert r["ok"]


def test_whatif_bad_slot():
    p = api_read(L.format("0", "sin(x)/x"))["problem"]
    assert not api_whatif(p, "zz", "1")["ok"]
