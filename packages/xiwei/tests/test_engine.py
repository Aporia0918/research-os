"""引擎的验收测试：补充方案 1.5 的三个算例、2.6 的信息增益数字、退化核对，以及门控和读题的不变量。"""

from __future__ import annotations

import json
import sys
import threading
import time

import pytest
import sympy as sp

import xiwei.solve as solve_module
from xiwei import bkt
from xiwei.api import api_cdg, api_generate, api_grade, api_read, call
from xiwei.diagnose import diagnose
from xiwei.engine import ROUNDS, gate, generate
from xiwei.grade import parse_answer, same
from xiwei.method import axes, primary
from xiwei.operators import changes
from xiwei.problem import Problem, to_expr
from xiwei.read import read
from xiwei.solve import DNE, FINITE, IllDefined, Timeout, deadline, memo, numeric_agrees, solve

SAMPLES = [
    "求极限 lim(x→0) sin(x)/x",
    r"这道题 $\lim_{x \to 0^+} \frac{|x|}{x}$ 答案是 1",
    r"$\int_0^{\pi} \sin x \, dx$ = 2",
    "求 f(x) = x^2-2x 在 [0, 3] 上的最大值",
    "解方程组 x+2y=5, 3x+4y=6",
    "∫ 从 -1 到 1，被积函数 x dx",
    r"$\int_{1}^{\infty} \frac{1}{x^2} dx$",
    "设 k=3，求极限 lim(x→∞) e^x/x^k",
    "求极限 lim(x→3) (x^2-9)/(x-3)",
]


def pair(original: str, sid_type: str, new: object) -> tuple[Problem, Problem]:
    p, _ = read(original)
    return p, p.with_value(p.first(sid_type).id, new)


def verdict(p: Problem, q: Problem, text: str) -> dict:
    return diagnose(q, p, parse_answer(text, q.kind))


# ---- 补充方案 1.5 算例 ----------------------------------------------------------------------------
def test_example1_point():
    p, q = pair("求极限 lim(x→0) (e^(2x)-1)/x", "point", "1")
    assert same(solve(q), parse_answer("e^2-1", "limit"))
    assert verdict(p, q, "e^2-1")["verdict"] == "correct"
    d = verdict(p, q, "2")
    assert (d["verdict"], [q.slot(s).type for s in d["slots"]]) == ("missed", ["point"])
    assert verdict(p, q, "2e^2")["verdict"] == "error"  # 照搬洛必达，不误判成漏看
    assert verdict(p, q, "e^2")["verdict"] == "calc"


def test_example2_abs_and_side_collide():
    """O3 给分母加绝对值：答 4 时「没看见绝对值」和「左右看反」撞车，转待复核。"""
    p = Problem.from_json({"kind": "limit", "expr": "(x^2-4)/Abs(x-2)", "slots": [
        {"id": "c1", "type": "point", "value": "2"}, {"id": "c2", "type": "side", "value": "-"},
        {"id": "c3", "type": "abs", "value": False, "name": "x - 2"}]})
    q = p.with_value("c3", True)
    assert (solve(p).value, solve(q).value) == ((4,), (-4,))
    d = verdict(p, q, "4")
    assert (d["verdict"], d["slots"]) == ("review", ["c2", "c3"])
    assert (verdict(p, q, "不存在")["verdict"], verdict(p, q, "不存在")["slots"]) == ("missed", ["c2"])
    assert verdict(p, q, "-2")["verdict"] == "calc"


def test_example3_unchanged_abs_is_located():
    p, q = pair("∫ 从 0 到 2，被积函数 |x-1| dx", "upper", "3")
    assert solve(q).value == (sp.Rational(5, 2),)
    assert [q.slot(s).type for s in verdict(p, q, "1")["slots"]] == ["upper"]
    d = verdict(p, q, "1.5")  # Math-Verify 判 1.5 与 3/2 等价
    assert (d["verdict"], [q.slot(s).type for s in d["slots"]]) == ("missed", ["abs"])
    assert verdict(p, q, "2")["verdict"] == "calc"


# ---- 补充方案 2.5—2.6：观测模型与信息增益 -----------------------------------------------------------------
def test_degenerates_to_bkt():
    one = bkt.Probe({"a": (0,)})
    assert round(bkt.update(one, {"a": 0.3}, bkt.CORRECT)["a"], 4) == 0.6927
    assert round(bkt.update(one, {"a": 0.3}, 0)["a"], 4) == 0.1136


def test_eig_picks_the_disambiguating_question():
    m = {"abs": 0.6, "side": 0.5, "pt": 0.9}
    qa, qb = bkt.Probe({"abs": (0,), "side": (0, 1)}), bkt.Probe({"pt": (0,)})
    assert (round(bkt.info_gain(qa, m), 3), round(bkt.info_gain(qb, m), 3)) == (0.432, 0.196)
    m = bkt.update(qa, m, 0)
    assert {k: round(v, 3) for k, v in m.items()} == {"abs": 0.38, "side": 0.469, "pt": 0.9}
    gains = {name: round(bkt.info_gain(q, m), 3) for name, q in
             {"A": qa, "B": qb, "D": bkt.Probe({"side": (0, 1)}), "E": bkt.Probe({"abs": (0,)})}.items()}
    assert gains == {"A": 0.335, "B": 0.196, "D": 0.427, "E": 0.398}


# ---- 门控与算子的不变量 ----------------------------------------------------------------------------------
@pytest.mark.parametrize("text", SAMPLES)
def test_every_variant_passes_all_four_gates(text):
    p, _ = read(text)
    v = generate(p).variant
    assert v is not None, text
    diff = [s.id for s, t in zip(p.slots, v.problem.slots, strict=True) if s != t]
    assert diff == [v.change.slot] and v.problem.expr == p.expr
    assert v.role in ("differ", "reason") and numeric_agrees(v.problem, v.answer)
    assert v.answer.kind != DNE


def test_unchanged_answer_with_method_still_valid_is_an_invariant_control():
    p, _ = read("求极限 lim(x→0⁺) |x|/x")
    c = next(c for c in changes(p) if c.type == "point" and c.new == "1")
    failed, _, ax = gate(p, c, solve(p), primary(p))
    assert failed == 0 and ax.role == "invariant"


def test_exclude_never_repeats():
    p, _ = read("求极限 lim(x→3) (x^2-9)/(x-3)")
    seen: list[str] = []
    for _ in range(3):
        r = api_generate(p.to_json(), exclude=seen)
        if r["variant"] is None:
            break
        assert r["variant"]["key"] not in seen
        seen.append(r["variant"]["key"])
    assert api_generate(p.to_json(), exclude=seen, asked=ROUNDS)["stop"]


# ---- 读题与判分 ----------------------------------------------------------------------------------------
@pytest.mark.parametrize(("text", "point", "side"), [
    ("lim(x→0⁺) 1/x", "0", "+"), (r"$\lim_{x\to 1^-} \frac{1}{x-1}$", "1", "-"), ("lim(x→∞) 1/x", "oo", None),
])
def test_read_splits_point_and_side(text, point, side):
    p, _ = read(text)
    assert p.first("point").value == point
    assert (p.first("side").value if p.first("side") else None) == side


def test_unreadable_text_says_how_to_fix():
    with pytest.raises(ValueError, match="认不出题目"):
        read("今天天气不错")


@pytest.mark.parametrize("text", ["x, 3/2", "sin", "x > 1"])
def test_text_that_is_not_one_formula_is_unreadable(text):
    with pytest.raises(ValueError, match="看不懂这个式子"):
        to_expr(text, ("x",))


def test_screenshot_misread_into_a_tuple_does_not_crash():  # 第 7 批截图：^ 认成逗号
    r = api_read("J从2到o8,被积函数 1/(x^2-1),(3/2) dx", ocr=True, alts=["了从2到c,被积函数1/(x^2-1)^(3/2) dx"])
    assert r["ok"] is False or r["check"]


def test_limit_does_not_exist_is_dne():
    assert parse_answer("不存在", "limit").kind == DNE
    assert same(parse_answer("\\frac{1}{2}", "limit"), parse_answer("0.5", "limit"))
    assert parse_answer("x=1, y=2", "linear_system").value == (1, 2)
    assert parse_answer("3/2", "integral").kind == FINITE


def test_api_round_trip():
    r = api_read(SAMPLES[1])
    g = api_generate(r["problem"], claim=r["claim"], methods=r["methods"])
    assert g["ok"] and g["aiDisagrees"] is False and len(g["variant"]["options"]) >= 3
    gr = api_grade(r["problem"], g["variant"]["problem"], "不存在")  # 把单侧看成双侧
    assert gr["ok"] and gr["verdict"] == "missed" and gr["mastery"]["单侧方向"] < bkt.P0
    both = api_grade(r["problem"], g["variant"]["problem"], "1")  # 去掉 |x| 和左右看反都得 1
    assert both["verdict"] == "review" and len(both["missed"]) == 2
    right = api_grade(r["problem"], g["variant"]["problem"], g["variant"]["answer"]["text"], choices=4)
    assert right["correct"] and right["mastery"]["单侧方向"] > bkt.P0
    assert json.loads(call("read", json.dumps({"text": "随便写"})))["ok"] is False
    assert "引擎出错" in json.loads(call("grade", "{}"))["error"]


def test_shared_text_keeps_problem_and_ai_claim_apart():
    r = api_read("求极限 lim(x→0⁺) |x|/x，AI 说答案是 -1")
    assert r["problem"]["expr"] == "Abs(x) /x" and r["claim"] == "-1"
    assert api_generate(r["problem"], claim=r["claim"])["aiDisagrees"] is True


@pytest.mark.parametrize("text", SAMPLES)
def test_every_option_reads_back(text):
    """手机上点选项就是把选项文字当答案交上来，所以每个选项都得读得回去，正确选项判对。"""
    r = api_read(text)
    v = api_generate(r["problem"])["variant"]
    verdicts = [api_grade(r["problem"], v["problem"], o["text"], choices=4)["verdict"] for o in v["options"]]
    assert "unparsed" not in verdicts and verdicts.count("correct") == 1


@pytest.mark.parametrize("text", ["∫₀² |x−1| dx", "∫_{0}^{2} |x-1| dx", "计算 ∫(0→2) |x-1| dx", r"$\int_0^2 |x-1| dx$"])
def test_read_typeset_integrals(text):
    """AI 应用复制出来的几种积分写法读成同一道题。"""
    p, _ = read(text)
    assert [(s.type, s.value) for s in p.slots] == [("lower", "0"), ("upper", "2"), ("abs", True)]
    assert solve(p).text() == "1"


# ---- 门控 ③′ 双轴（v14）--------------------------------------------------------------------------------
def _gate(text: str, slot_type: str, new: object):
    p, _ = read(text)
    c = next(c for c in changes(p) if c.type == slot_type and c.new == new)
    return gate(p, c, solve(p), primary(p))


def test_same_limit_but_no_longer_indeterminate_is_same_answer_new_reason():
    failed, a, ax = _gate("求极限 lim(x→0⁺) x ln x", "point", "1")  # 原题 0·∞ 型，x→1⁺ 直接代入也是 0
    assert failed == 0 and a.text() == "0" and ax.role == "reason" and ax.broken == ("form",)


def test_odd_cancellation_fails_when_interval_is_no_longer_symmetric():
    failed, a, ax = _gate("∫ 从 -π 到 π，被积函数 sin(x) dx", "lower", "-3*pi")  # 积分仍为 0，靠的是整周期而不是奇函数
    assert failed == 0 and a.text() == "0" and ax.role == "reason" and ax.broken == ("sym",)


def test_v14_example_odd_integrand_replaced_by_even_one():
    p, _ = read("∫ 从 -1 到 1，被积函数 x^3 dx")
    q, _ = read("∫ 从 -1 到 1，被积函数 x^2 - 1/3 dx")
    m = primary(p)
    ax = axes(q, solve(p), solve(q), m)
    assert m.code == "odd" and ax.result == "same" and ax.role == "reason" and ax.broken == ("odd",)


def test_either_axis_unknown_is_not_sent():
    p, _ = read("∫ 从 -1 到 1，被积函数 x^3 dx")
    assert axes(p, solve(p), solve(p), None).role is None


def test_ill_posed_side_is_caught_by_numeric_gate():
    assert _gate("求极限 lim(x→0⁺) x ln x", "side", "-")[0] == 4  # x<0 时 ln x 在实数里没定义


def test_invariant_controls_only_when_asked():
    p, _ = read("求极限 lim(x→0⁺) |x|/x")
    assert generate(p).variant.role != "invariant"
    assert generate(p, invariant=True).variant.role == "invariant"


def test_deadline_works_off_the_main_thread():
    out: list[str] = []

    def spin():
        t0 = time.perf_counter()
        try:
            with deadline(1):
                while True:
                    pass
        except IllDefined:
            out.append(f"{time.perf_counter() - t0:.1f}")

    t = threading.Thread(target=spin)
    t.start()
    t.join(5)
    assert out and float(out[0]) < 2


def test_same_answer_needs_the_broken_step_to_count():
    p, _ = read("∫ 从 -π 到 π，被积函数 sin(x) dx")
    q = p.with_value("c1", "-3*pi")
    only_number = api_grade(p.to_json(), q.to_json(), "0")
    with_reason = api_grade(p.to_json(), q.to_json(), predict="same", reason="sym")
    assert only_number["role"] == "reason" and only_number["verdict"] == "reason" and not only_number["correct"]
    assert with_reason["correct"] and with_reason["predicted"] and with_reason["reasonRight"]


def test_skipping_the_prediction_is_not_marked_wrong():
    p, _ = read("求极限 lim(x→0⁺) |x|/x")
    g = api_generate(p.to_json())
    r = api_grade(p.to_json(), g["variant"]["problem"], predict="unsure", mastery={g["variant"]["kc"]: 0.3})
    assert r["verdict"] == "skipped" and r["mastery"][g["variant"]["kc"]] == 0.3 and r["predicted"] is None


def test_variant_carries_three_hint_levels_and_the_method_check():
    p, _ = read("∫ 从 -π 到 π，被积函数 sin(x) dx")
    v = api_generate(p.to_json(), exclude=[])["variant"]
    assert len(v["hints"]) == 3 and v["hints"][0].startswith("变化在")
    assert v["method"]["name"] == "对称区间上奇函数抵消"


def test_saying_every_step_still_holds_is_right_for_an_invariant():
    p, _ = read("∫ 从 -π 到 π，被积函数 sin(x) dx")
    q = p.with_value("c1", "-2*pi").with_value("c2", "2*pi")
    r = api_grade(p.to_json(), q.to_json(), predict="same", reason="none")
    assert r["role"] == "invariant" and r["correct"] and r["reasonRight"]


def test_sensitivity_ranks_walls_and_keeps_one_distractor():
    """lim(x→0+) |x|/x：单侧方向是承重墙（改成 0- 答案就变），绝对值改了答案不变，留一个当干扰项。"""
    p, _ = read("求极限 lim(x→0+) |x|/x")
    rows = api_cdg(p.to_json())["premises"]
    assert rows[0]["label"] == "单侧方向" and rows[0]["wall"] and rows[0]["score"] == 1.0
    assert sum(r["distractor"] for r in rows) == 1
    assert all(not r["wall"] for r in rows if r["distractor"])


@pytest.mark.parametrize(("text", "answer"), [
    ("求 f(θ) = 4sin(θ)-3cos(θ) 在 [0, 2π] 上的最大值", "5"),  # 希腊字母当变量
    ("∫ 从 π/4 到 π/2，被积函数 csc^2(θ) dθ", "1"),  # 教材写法 csc^2(θ)
    ("求 f(x) = |x+1|+|x-1| 在 [-3, 2] 上的最小值", "2"),  # 绝对值在折点处切段再求最值
    ("∫ 从 -3 到 4，被积函数 cos(x)-3/x^5 dx", "发散"),  # 奇函数型奇点：不对称截断才看得出发散
    ("求 R(t) = 1+80t^3+5t^4-2t^5 在 [0, 7] 上的最大值", "8209"),  # 函数名不是 f
    ("求极限 lim(t→-∞) cbrt(t)+12t-2t^2", "-∞"),  # 立方根取实根，负数也有定义
    ("∫ 从 1 到 e^7，被积函数 1/x dx", "7"),  # 上限里的 ^ 是乘方，不是单侧记号
    ("求极限 lim(x→1/2) x^2 sin(πx)", "1/4"),  # πx 是 π 乘 x
])
def test_public_textbook_forms(text, answer):
    """留出集（OpenStax / Lamar / APEX 公开习题）里暴露的写法和题型。"""
    p, _ = read(text)
    a = solve(p)
    assert same(parse_answer(answer, p.kind), a) and numeric_agrees(p, a)


def test_endpoint_where_function_is_undefined_is_refused_with_a_reason():
    p, _ = read("求 f(x) = 1/(x-x^2) 在 [0, 1] 上的最小值")
    with pytest.raises(IllDefined, match="没有定义"):
        solve(p)


def test_two_sided_dne_says_why_no_variant():
    p, _ = read("求极限 lim(x→1) (x^2-1)/|x-1|")
    assert solve(p).kind == DNE
    with pytest.raises(IllDefined, match="不存在"):
        generate(p)


def test_bare_roots_bind_only_the_next_term():
    import sympy as sp

    from xiwei.operators import _zeros
    from xiwei.problem import to_expr

    x = sp.Symbol("x", real=True)
    assert to_expr("∛x+1", ("x",)).subs(x, -8) == -1
    assert to_expr("√2x", ("x",)) == sp.sqrt(2) * x
    assert to_expr("√(x+1)", ("x",)) == sp.sqrt(x + 1)
    assert _zeros(to_expr("∛x - 2", ("x",)), x) == [8]  # 实立方根带 sign：数值找零点，不再卡一分钟


def test_screenshot_readings_vote_and_flag_what_disagrees():
    """同一张图读两遍：两遍一致、或另一遍读不出就不打扰。

    读出的题不一样、只有放大那遍读得出，或有「趋近 8」这类常见误认，就标出来要学生核对。
    """
    same = api_read("求极限 lim(x→0) sin(x)/x", ocr=True, alts=["求极限 lim(x→0) sin(x)/x"])
    assert same["ok"] and same["check"] == []
    split = api_read("求极限 lim(x→1) (x^2-1)/(x-1)", ocr=True, alts=["求极限 lim(x→7) (x^2-1)/(x-1)"])
    assert any("读出来的不一样" in c for c in split["check"])
    assert any("原图可能是 ∞" in c for c in api_read("求极限 lim(x-8) e^x/x", ocr=True)["check"])
    noise = api_read("求极限 lim(x→0) sin(x)/x", ocr=True, alts=["求极限 lim(x→0) sin(/"])  # 另一遍读不出不算矛盾
    assert noise["ok"] and noise["check"] == []
    assert not api_read("求极限 im(x-D (>)/sin(x)", ocr=True)["ok"]  # 乱码让解析器出错也只算读不出，不崩
    rescue = api_read("求极限 lim(x→0) sin(/", ocr=True, alts=["求极限 lim(x→0) sin(x)/x"])  # 只有放大那遍读出，要核对
    assert rescue["ok"] and any("放大后再认" in c for c in rescue["check"])


def test_while_true_with_break_reads_its_if_as_the_bound():
    """while True 配 if s > 30: break：那句比较就是循环边界；print (a) 中间带空格也认。"""
    r = api_read("s = 0\ni = 0\n\nwhile True:\n    s += i*i + i\n    i += 1\n    if s > 30:\n        break\n\nprint(s)")
    assert r["ok"] and [p["text"] for p in r["premises"]] == ["0", ">", "30"]
    assert api_read("a = 0\nwhile a < 10:\n    a = a + 1\n    print (a)")["ok"]


@pytest.mark.parametrize("raw", [
    "求极限 Iim(x--8) 1/(e^x+1)",            # ∞ 认成 8
    "求极限 lim(a-0+) (1/a)cos (r/a)",        # π 认成 r
    "求极限 Iim(x-5) (x2-25)/(x^2+2x-15)",    # ^ 丢了
    "求fx) = x^2+3在1,4上的最大值",            # 区间括号和负号丢了
    "求 f(x) = x^2+3 在 [4, 2] 上的最大值",    # 左大右小
    "求极限 Iim(z-0) (2-1)/(2^2(2+3)",        # z 认成 2，式子里没有 z
    "了从2到1,被积函数 9^x dx",               # 下限的负号丢了，下限比上限大
    "求极限 Iim(x-5) 1/((-3) (x-5)^2)",       # (x-3) 的 x 丢了
    "求极限 lim(x-0-) 1sin(x)/x",              # 绝对值竖线认成 1
    "『从0到1,被积函数xn(x) d",                 # ln 少了 l，dx 只剩 d
    "求f(x) = 1在[0,3]上的最大值",               # 式子成了常数
])
def test_screenshot_misreads_are_flagged(raw):
    assert api_read(raw, ocr=True)["check"]


@pytest.mark.parametrize("raw, want, ask", [
    ("求= sin(x)在[0,3]上的最大值", "求 f(x) = sin(x) 在 [0,3] 上的最大值", True),   # 函数名丢了，按式子里的字母补
    ("求f(x)= x^2在1,2]上的最最大值", "求 f(x) = x^2 在 [1,2] 上的最大值", True),   # 方括号丢了，端点的负号可能也丢了
    ("求极限 im(x」-3) (x+3)/x", "求极限 lim(x→-3) (x+3)/x", False),        # lim 丢了 l、箭头认成 」：这两处补得稳，不打扰
])
def test_screenshot_repairs_read_and_ask_to_check_when_unsure(raw, want, ask):
    """认坏的地方补出来能读；补得没把握的地方要学生核对。"""
    r = api_read(raw, ocr=True)
    assert r["ok"] and bool(r["check"]) == ask
    assert json.dumps(r["problem"], sort_keys=True) == json.dumps(api_read(want)["problem"], sort_keys=True)


@pytest.mark.parametrize("raw, want", [
    ("S=0\nfor i in range(2, 21, 2):\n    S t=i\nprint(s)", "s=0\nfor i in range(2, 21, 2):\n    s +=i\nprint(s)"),
    ("    i= 10\nS=0\n    while i > 0:\n        S +=j\n        i -=3\n    print(s)",
     "i= 10\ns=0\nwhile i > 0:\n    s +=i\n    i -=3\nprint(s)"),
    ("S=0\nfor i in range(5):\n    s +=2*ị+1\nprint(s)", "s=0\nfor i in range(5):\n    s +=2*i+1\nprint(s)"),
])
def test_code_screenshot_repairs_case_dotted_i_plus_and_indent(raw, want):
    """代码截图：S/s 大小写、带点的 i、+= 认成 t=、缩进错位、没赋值的 j。拿不准的几处要学生核对。"""
    r = api_read(raw, ocr=True)
    assert r["ok"] and r["draft"] == want and r["check"]
    assert not api_read("# Print 1 to 10\nfor i in range(10):\n    print(i + 1)", ocr=True)["check"]  # 注释里的大写不算


def test_clean_typed_problems_are_not_flagged():
    for text in ["求极限 lim(x→3+) (x^2-1)/(x^2-x-6)", "∫ 从 1 到 9，被积函数 sqrt(x)+x^2 dx",
                 "求 f(x) = x^2 sqrt(4-x^2) 在 [-2, 2] 上的最大值", "for n in range(5, 11):\n    print(n)"]:
        assert api_read(text, ocr=True)["check"] == []


@pytest.mark.parametrize("text", ["∫_0^1 x^(10^10^10) dx", "求极限 lim(x→10^10^10) 1/x", "求极限 lim(x→0) 99999!*x"])
def test_huge_numbers_are_refused_instead_of_hanging(text):
    """10^10^10 这样的数在 C 层乘方，限时打断不了：读题时直接退回，不能让整条引擎卡住。"""
    t = time.perf_counter()
    assert json.loads(call("read", json.dumps({"text": text})))["ok"] is False
    assert time.perf_counter() - t < 2
    assert parse_answer("10^10^10", "limit") is None


def test_grade_rejects_a_variant_that_is_not_one_change_away():
    r = api_read("求极限 lim(x→0) sin(x)/x")
    out = api_grade(r["problem"], r["problem"], "1")  # 「变式」和原题一模一样：没有改动的那一处
    assert out["ok"] is False and "对不上" in out["error"]


def test_nested_deadline_keeps_the_outer_clock():
    """限时里再套一层限时：里层退出时不能把外层的闹钟关掉，否则外层就不限时了。"""
    t = time.perf_counter()
    with pytest.raises(IllDefined), deadline(1):
        with deadline(1):
            pass
        while time.perf_counter() - t < 5:
            pass
    assert time.perf_counter() - t < 3


def test_deadline_without_threads_still_stops_python_code(monkeypatch):
    """Pyodide 开不了线程：改成每进一个 Python 函数看一眼表，照样按时停。"""
    def no_thread(self):
        raise RuntimeError("can't start new thread")

    monkeypatch.setattr(threading.Timer, "start", no_thread)
    out: list[float] = []

    def spin():
        t0 = time.perf_counter()
        try:
            with deadline(1):
                while True:
                    abs(sp.Integer(7))  # 每圈都进 SymPy 的 Python 函数
        except IllDefined:
            out.append(time.perf_counter() - t0)

    t = threading.Thread(target=spin)
    t.start()
    t.join(5)
    assert out and out[0] < 2
    assert "xiwei-deadline" not in [sys.monitoring.get_tool(i) for i in range(6)]  # 用完把钩子摘掉


def test_memo_forgets_a_timeout_after_a_while(monkeypatch):
    """超时可能只是那一下手机忙：同一轮里记着不白等，过了 RETRY 秒再问就重算。"""
    calls, now = [], [100.0]
    monkeypatch.setattr(solve_module.time, "monotonic", lambda: now[0])

    def slow():
        calls.append(1)
        raise Timeout

    key = ("test-slow", time.perf_counter())
    for _ in range(3):
        with pytest.raises(Timeout):
            memo(key, slow)
    assert len(calls) == 1
    now[0] += solve_module.RETRY + 1
    with pytest.raises(Timeout):
        memo(key, slow)
    assert len(calls) == 2


@pytest.mark.parametrize(("text", "want"), [
    ("∫ 从 0 到 sqrt(ln(2))，被积函数 x e^(x^2) dx", "1/2"),  # 上下限带括号
    ("∫ 从 1 到 sqrt(3)，被积函数 1/sqrt(4-x^2) dx", "π/6"),
    ("∫ 从 0 到 1，被积函数 ln(x)/sqrt(x) dx", "-4"),  # 端点有奇点的反常积分：SymPy 直接积不出，先求原函数再取极限
    ("求 f(x) = 2x + 3x^(2/3) 在 [-2, 1] 上的最小值", "0"),  # 课本约定 x^(2/3) 对负数取实立方根
    ("求 f(x) = x^(1/3) 在 [-8, 1] 上的最小值", "-2"),
])
def test_new_public_problems_found_by_fresh_test(text, want):
    p, _ = read(text)
    assert solve(p).text() == want


def test_doubts_point_into_the_draft():
    """截图读题的可疑处都落在草稿里的确切位置：两遍读得不一样的地方给出两种读法。"""
    r = api_read("求极限 lim(x→1) (x^2-1)/(x-1)", ocr=True, alts=["求极限 lim(x→7) (x^2-1)/(x-1)"])
    (d,) = r["doubts"]
    assert r["draft"][d["at"]:d["at"] + len(d["text"])] == d["text"] == "1" and d["options"] == ["1", "7"]
    assert api_read("求极限 lim(x→0) sin(x)/x", ocr=True)["doubts"] == []


def test_counterexample_comes_with_points_to_draw():
    r = call("rule", json.dumps({"rule": {"if": ["odd"], "then": "zero"}}))
    pts = json.loads(r)["counterexample"]["plot"]
    assert len(pts) == 65 and all(len(p) == 2 for p in pts)


def test_audit_refusal_is_marked_as_by_design():
    r = json.loads(call("null", json.dumps({"csv": "label,x\n1,2\n0,3\n1,3"})))
    assert r["ok"] is False and r["refused"] is True
