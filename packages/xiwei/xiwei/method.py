"""门控 ③′ 的方法轴（计划书 v14 2.3）：原方法写成几条求解器查得了的适用前提，到变式上逐条复查。

结果轴看答案变没变，方法轴看原方法还能不能照搬，两轴合起来给变式定角色：
结果不同 → 照常出（differ）；结果相同、原方法有一步不成立 → 同答异理（reason）；
结果相同、原方法照用 → 不变量对照（invariant）。任一轴判不了都不出题，也不拿它判学生错。
"""

from __future__ import annotations

from collections.abc import Callable
from dataclasses import dataclass

import sympy as sp
from sympy.calculus.util import continuous_domain, maximum, minimum

from .code import trace
from .grade import same
from .problem import Problem
from .solve import Answer, deadline, memo

DIFFER, SAME, UNKNOWN = "differ", "same", "unknown"  # 结果轴
HOLDS, FAILS = "holds", "fails"  # 方法轴（判不了也记 UNKNOWN）
REASON, INVARIANT = "reason", "invariant"  # 结果相同时的两种角色；结果不同的角色就是 DIFFER


@dataclass(frozen=True)
class Step:
    id: str
    text: str  # 原方法成立需要的条件，按学生的说法写
    test: Callable[[Problem], bool]


@dataclass(frozen=True)
class Method:
    code: str
    name: str
    tags: frozenset[str]  # AI 解答里提到这些方法时就认定是它（read.METHODS 的标签）
    steps: tuple[Step, ...]
    fits: Callable[[Problem], bool] = lambda p: True  # 原题上值不值得叫这个方法（比如题里本来就没有绝对值）

    def check(self, p: Problem) -> dict[str, bool] | None:
        """逐条查适用前提；任何一条查不动（超时、SymPy 出错）整体算判不了。同一道题只查一次。"""
        return memo(("method", self.code, p.key), lambda: self._check(p))

    def _check(self, p: Problem) -> dict[str, bool] | None:
        try:
            with deadline():
                return {s.id: bool(s.test(p)) for s in self.steps}
        except Exception:
            return None


@dataclass(frozen=True)
class Axes:
    result: str
    method: str
    broken: tuple[str, ...] = ()  # 变式上不再成立的步骤

    @property
    def role(self) -> str | None:
        if self.result == DIFFER:
            return DIFFER
        if self.result == SAME and self.method != UNKNOWN:
            return REASON if self.method == FAILS else INVARIANT
        return None


# ---- 定积分 -----------------------------------------------------------------------------------------------
def _bounds(p: Problem) -> tuple[sp.Expr, sp.Expr]:
    return tuple(p.value(str(p.first(t).value)) for t in ("lower", "upper"))  # type: ignore[return-value]


def _symmetric(p: Problem) -> bool:
    lo, hi = _bounds(p)
    return bool(lo.is_finite and hi.is_finite and sp.simplify(lo + hi) == 0)


def _parity(sign: int) -> Callable[[Problem], bool]:
    """sign=-1 查奇函数 f(−x)+f(x)=0，sign=1 查偶函数 f(−x)−f(x)=0。"""

    def test(p: Problem) -> bool:
        f, x = p.function(), p.x
        g = f.subs(x, -x) - sign * f
        try:  # 先在两个点上算数值：明显不为 0 就不是，省掉一次很慢的 simplify
            if any(abs(complex(sp.N(g.subs(x, t), 20))) > 1e-9 for t in (sp.Rational(37, 100), sp.Rational(113, 100))):
                return False
        except (TypeError, ValueError):
            pass
        return sp.simplify(g) == 0

    return test


def _continuous(p: Problem) -> bool:
    lo, hi = _bounds(p)
    whole = sp.Interval(min(lo, hi), max(lo, hi))
    return continuous_domain(p.function(), p.x, whole) == whole


def _finite(p: Problem) -> bool:
    return all(b.is_finite for b in _bounds(p))


_SYM = Step("sym", "积分区间关于 0 对称（下限 = −上限）", _symmetric)
_CONT = Step("cont", "被积函数在积分区间上连续，没有瑕点", _continuous)
_INTEGRAL = (
    Method("odd", "对称区间上奇函数抵消", frozenset({"odd_symmetry"}),
           (_SYM, Step("odd", "被积函数是奇函数：f(−x) + f(x) = 0", _parity(-1)), _CONT)),
    Method("even", "对称区间上偶函数折半", frozenset({"even_symmetry"}),
           (_SYM, Step("even", "被积函数是偶函数：f(−x) = f(x)", _parity(1)), _CONT)),
    Method("nl", "求原函数，用牛顿–莱布尼茨公式", frozenset({"newton_leibniz"}),
           (Step("finite", "上下限都是有限数", _finite), _CONT)),
)


# ---- 极限 -------------------------------------------------------------------------------------------------
def _sides(p: Problem) -> list[str]:
    at, side = p.approach()
    return [side] if side or not at.is_finite else ["+", "-"]


def _grade(v: sp.Expr) -> str:
    """极限值的粗分类：0、∞、1、别的有限数。"""
    if v.has(sp.AccumBounds, sp.Limit, sp.nan):
        raise ValueError("极限不确定")
    return "0" if v == 0 else "∞" if v.is_infinite or v == sp.zoo else "1" if v == 1 else "c"


def form(p: Problem) -> str:
    """代入趋近点后的形式：0/0、∞/∞、0·∞、1^∞、0^0、∞^0、∞−∞；不是未定式返回空串。最外层绝对值不影响形式。"""
    g, x = p.function(), p.x
    while isinstance(g, sp.Abs):
        g = g.args[0]
    at, _ = p.approach()
    for side in _sides(p):
        lim = lambda e, s=side: _grade(sp.limit(e, x, at, s))  # noqa: E731
        num, den = sp.fraction(g)
        if den.has(x):
            k = (lim(num), lim(den))
            found = {("0", "0"): "0/0", ("∞", "∞"): "∞/∞"}.get(k, "")
        elif g.is_Pow:
            found = {("1", "∞"): "1^∞", ("0", "0"): "0^0", ("∞", "0"): "∞^0"}.get((lim(g.base), lim(g.exp)), "")
        elif g.is_Mul:
            kinds = {lim(a) for a in g.args}
            found = "0·∞" if {"0", "∞"} <= kinds else ""
        elif g.is_Add:
            found = "∞−∞" if {sp.oo, -sp.oo} <= {sp.limit(a, x, at, side) for a in g.args} else ""
        else:
            found = ""
        if found:
            return found
    return ""


def _plug(p: Problem) -> bool:
    at, _ = p.approach()
    v = p.function().subs(p.x, at)
    return bool(at.is_finite and v.is_finite and v.is_real)


def _abs_sign(p: Problem) -> bool:
    """每个绝对值里的式子在趋近那一侧（双侧就两侧都）同号、不为 0：沿三个越来越近的点数值看符号。"""
    f, x = p.function(), p.x
    at, _ = p.approach()
    signs = set()
    for a in f.atoms(sp.Abs):
        g = a.args[0]
        for side in _sides(p):
            s = 1 if side == "+" or at == sp.oo else -1
            pts = [at + s * sp.Rational(1, 10**k) for k in (3, 6, 9)] if at.is_finite else [s * 10**k for k in (3, 6, 9)]
            signs |= {sp.sign(sp.N(g.subs(x, t), 30)) for t in pts}
    return signs <= {1} or signs <= {-1}


_LIMIT = (
    Method("abs_side", "按趋近方向去掉绝对值", frozenset(),
           (Step("side", "绝对值里的式子在趋近的那一侧不变号", _abs_sign),), lambda p: bool(p.function().atoms(sp.Abs))),
    Method("form", "未定式变形（等价无穷小、洛必达、重要极限）", frozenset({"lhopital", "equivalent"}),
           (Step("form", "代入后是未定式（0/0、∞/∞、0·∞、1^∞ 等）", lambda p: bool(form(p))),)),
    Method("plug", "直接代入", frozenset({"substitute"}),
           (Step("plug", "函数在趋近点有定义且连续，能直接代入", _plug),)),
)


# ---- 区间最值 ---------------------------------------------------------------------------------------------
def _best(p: Problem) -> tuple[sp.Interval, list[sp.Expr]]:
    """最值在哪些点取到（求不出有限个点就报错，交给上层当判不了）。三条方法前提都要用，只求一次。"""
    return memo(("best", p.key), lambda: _find_best(p))


def _find_best(p: Problem) -> tuple[sp.Interval, list[sp.Expr]]:
    a, b = (p.value(str(t)) for t in p.first("interval").value)
    whole, f, x = sp.Interval(a, b), p.function(), p.x
    v = (maximum if p.ask == "max" else minimum)(f, x, whole)
    at = sp.solveset(sp.Eq(f, v), x, whole)
    if not isinstance(at, sp.FiniteSet):
        raise ValueError("最值点不是有限个")
    return whole, list(at)


def _kinks(p: Problem, c: sp.Expr) -> bool:
    return any(a.args[0].subs(p.x, c) == 0 for a in p.function().atoms(sp.Abs))


def _at_critical(p: Problem) -> bool:
    whole, at = _best(p)
    df = sp.diff(p.function(), p.x)
    return any(c not in whole.boundary and not _kinks(p, c) and df.subs(p.x, c) == 0 for c in at)


def _at_endpoint(p: Problem) -> bool:
    whole, at = _best(p)
    return any(c in whole.boundary for c in at)


def _at_kink(p: Problem) -> bool:
    whole, at = _best(p)
    return any(c not in whole.boundary and _kinks(p, c) for c in at)


_EXTREMUM = (
    Method("critical", "在驻点取最值", frozenset({"critical"}),
           (Step("critical", "最值在区间内部的驻点取到（导数为 0）", _at_critical),)),
    Method("endpoint", "比较端点取最值", frozenset({"endpoint"}),
           (Step("endpoint", "最值在区间端点取到", _at_endpoint),)),
    Method("kink", "在绝对值的折点取最值", frozenset(),
           (Step("kink", "最值在绝对值的折点取到", _at_kink),)),
)

# ---- 线性方程组 -------------------------------------------------------------------------------------------
_LINEAR = (
    Method("cramer", "克拉默法则或求逆矩阵", frozenset({"cramer", "inverse"}),
           (Step("det", "系数行列式不为 0", lambda p: p.matrix()[0].det() != 0),)),
    Method("elimination", "高斯消元", frozenset({"elimination"}), ()),
)

# ---- 程序：循环 --------------------------------------------------------------------------------------------
def _walk(p: Problem) -> tuple[object, list[object]]:
    return trace(p.source(), p.var)


def _from_one(p: Problem) -> bool:
    return _walk(p)[1][:1] == [1]


def _by_one(p: Problem) -> bool:
    seen = _walk(p)[1]
    return all(isinstance(a, int) and b == a + 1 for a, b in zip(seen, seen[1:], strict=False))


def _adds_up(p: Problem) -> bool:
    value, seen = _walk(p)
    return all(isinstance(v, int) for v in seen) and value == sum(seen)


_LOOP = (
    Method("arith", "从 1 加到 n，用 n(n+1)/2", frozenset({"arith"}),
           (Step("from1", "循环变量从 1 开始", _from_one), Step("by1", "每次加 1，一个不跳", _by_one),
            Step("sum", "输出就是循环变量逐个相加的和", _adds_up))),
)

CATALOG = {"integral": _INTEGRAL, "limit": _LIMIT, "extremum": _EXTREMUM, "linear_system": _LINEAR, "loop": _LOOP}


def primary(p: Problem, tags: list[str] | None = None) -> Method | None:
    """原题用的方法：AI 解答提到了就用它，否则按目录顺序取第一个在原题上全部成立的（越特殊越靠前）。"""
    catalog = CATALOG[p.kind]
    named = [m for m in catalog if m.tags & set(tags or ())]
    for m in named or catalog:
        found = m.check(p)
        if found is not None and all(found.values()) and m.fits(p):
            return m
    return None


def result_axis(a: Answer, b: Answer) -> str:
    """结果轴：类别不同或数值差大于 1e-9 算不同，符号等价算相同，两头都说不准算判不了。"""
    return memo(("result", a, b), lambda: _result_axis(a, b))


def _result_axis(a: Answer, b: Answer) -> str:
    if a.kind != b.kind or len(a.value) != len(b.value):
        return DIFFER
    if same(a, b):
        return SAME
    try:
        far = any(abs(complex(sp.N(u - v, 30))) > 1e-9 for u, v in zip(a.value, b.value, strict=True))
    except TypeError:
        return UNKNOWN
    return DIFFER if far else UNKNOWN


def axes(q: Problem, original: Answer, answer: Answer, m: Method | None) -> Axes:
    result = result_axis(original, answer)
    found = m.check(q) if m else None
    if found is None:
        return Axes(result, UNKNOWN)
    broken = tuple(k for k, ok in found.items() if not ok)
    return Axes(result, FAILS if broken else HOLDS, broken)


def step(m: Method, sid: str) -> Step:
    return next(s for s in m.steps if s.id == sid)

