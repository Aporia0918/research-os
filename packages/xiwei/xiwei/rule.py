"""可执行理解规则与反例引导修复（计划书 v14 2.3，借鉴 CEGIS）：学生的规则 → 有界反例搜索 → 修复 → 回归。

这一版只做定积分族：对象是 ∫ₐᵇ f(x)dx，条件从 ATOMS 里挑，结论从 CLAIMS 里挑，方向是充分（条件 ⇒ 结论）或充要。
反例在有界函数族里按「短」的顺序找：次数 ≤ 5、系数取 −3…3 的多项式，再加几种有理、分段模板；
搜到的反例再用 SymPy 精确复核一遍才给学生看。搜不到只说明这个范围里没有，不等于规则得证。
"""

from __future__ import annotations

import itertools
import time
from dataclasses import dataclass
from functools import cache

import sympy as sp

from .render import pretty
from .solve import deadline

ATOMS = {"sym": "积分区间关于 0 对称", "odd": "f 是奇函数", "even": "f 是偶函数",
         "integrable": "f 在区间上可积（积分收敛）", "nonneg": "f 在区间上不取负值", "nonzero": "f 不恒等于 0"}
CLAIMS = {"zero": "∫ₐᵇ f(x)dx = 0", "pos": "∫ₐᵇ f(x)dx > 0"}
INTERVALS = ((-1, 1), (0, 1), (-2, 2), (0, 2), (-1, 2), (-2, 1), (1, 2), (-1, 0))
DEGREE, COEF = 5, 3
TEMPLATES = ("1/x", "1/x**2", "Abs(x)", "x*Abs(x)", "1/(x**2 + 1)", "x/(x**2 + 1)", "1/(x - 1)")
SAMPLES = 60  # 多项式「不取负值」先在 61 个等分点上粗查，候选反例再由 SymPy 精确复核
SECONDS = 4.0  # 一次搜索最多花的时间；没搜完就如实报查了多少
X = sp.Symbol("x", real=True)


@dataclass(frozen=True)
class Example:
    f: str  # SymPy 写法
    a: int
    b: int

    def to_json(self) -> dict:
        return {"f": self.f, "a": self.a, "b": self.b, "text": f"f(x) = {pretty(self.f, ('x',))}，区间 [{self.a}, {self.b}]"}


@dataclass(frozen=True)
class Rule:
    conditions: tuple[str, ...]
    claim: str
    iff: bool = False

    @staticmethod
    def from_json(d: dict) -> Rule:
        conds = tuple(sorted(set(d.get("if", ())), key=lambda c: c == "nonneg"))  # 最贵的那条放最后查
        if not set(conds) <= set(ATOMS) or d.get("then") not in CLAIMS:
            raise ValueError("规则里有不认识的条件或结论")
        return Rule(conds, d["then"], bool(d.get("iff")))

    def text(self) -> str:
        cond = "，且".join(v for k, v in ATOMS.items() if k in self.conditions) or "（没有条件）"
        return f"对象：∫ₐᵇ f(x)dx；条件：{cond}；结论：{CLAIMS[self.claim]}；{'充要' if self.iff else '充分'}"

    def breaks(self, facts: dict[str, bool]) -> str | None:
        """这个例子推翻哪个方向：suff 是「条件都成立、结论不成立」，conv 是充要规则的逆方向。"""
        claim = facts[self.claim]  # 先看结论：多项式的「不取负值」要逐点算，能不算就不算
        if claim and not self.iff:
            return None
        cond = all(facts[c] for c in self.conditions)
        return "suff" if cond and not claim else "conv" if claim and not cond else None


# ---- 精确事实：SymPy 算，给模板用，也给候选反例做复核 -------------------------------------------------------
@cache
def exact(e: Example) -> dict[str, bool]:
    with deadline():
        f = sp.sympify(e.f, locals={"x": X})
        whole = sp.Interval(e.a, e.b)
        value = sp.integrate(f.rewrite(sp.Piecewise), (X, e.a, e.b))
        finite = value.is_finite and not value.has(sp.nan, sp.zoo)
        low = sp.minimum(f, X, whole) if finite else -sp.oo
        return {"sym": e.a == -e.b, "odd": sp.simplify(f.subs(X, -X) + f) == 0, "even": sp.simplify(f.subs(X, -X) - f) == 0,
                "integrable": bool(finite), "nonneg": bool(finite and low >= 0), "nonzero": f != 0,
                "zero": bool(finite and value == 0), "pos": bool(finite and value > 0)}


def value_text(e: Example) -> str:
    with deadline():
        v = sp.integrate(sp.sympify(e.f, locals={"x": X}).rewrite(sp.Piecewise), (X, e.a, e.b))
    return pretty(sp.sstr(v)) if v.is_finite else "发散"


def _templates():
    """模板例子按需算事实（exact 有缓存，整个族只算一次）；SymPy 算不动的跳过。"""
    for f in TEMPLATES:
        for a, b in INTERVALS:
            e = Example(f, a, b)
            try:
                yield e, exact(e)
            except Exception:
                continue


# ---- 多项式快查：整数运算，不经 SymPy ------------------------------------------------------------------------
@cache
def _polys() -> list[tuple[int, ...]]:
    """全部系数向量（c0…c5），按非零项数、次数、系数绝对值和排序：越短越先试。"""
    def size(c: tuple[int, ...]) -> tuple:
        deg = max((k for k, v in enumerate(c) if v), default=0)
        return sum(1 for v in c if v), deg, sum(abs(v) for v in c), c

    return sorted(itertools.product(range(-COEF, COEF + 1), repeat=DEGREE + 1), key=size)


@cache
def _moments(a: int, b: int) -> tuple[int, ...]:
    """60·∫ₐᵇ xᵏ dx，k = 0…5，都是整数（60 能被 1…6 整除）。"""
    return tuple(60 * (b ** (k + 1) - a ** (k + 1)) // (k + 1) for k in range(DEGREE + 1))


@cache
def _grid(a: int, b: int) -> tuple[tuple[int, ...], ...]:
    """等分点 x = n/d 上每个 xᵏ 乘 d⁵ 后的整数，k = 0…5。"""
    d = SAMPLES
    return tuple(tuple((d * a + (b - a) * i) ** k * d ** (DEGREE - k) for k in range(DEGREE + 1)) for i in range(d + 1))


def _nonneg(c: tuple[int, ...], a: int, b: int) -> bool:
    return all(sum(v * w for v, w in zip(c, row, strict=True)) >= 0 for row in _grid(a, b))


class _Facts(dict):
    """多项式的事实表：「不取负值」第一次被问到才算。"""

    def __init__(self, c: tuple[int, ...], a: int, b: int):
        s = sum(v * m for v, m in zip(c, _moments(a, b), strict=True))
        super().__init__(sym=a == -b, odd=not any(c[0::2]), even=not any(c[1::2]), integrable=True, nonzero=any(c),
                         zero=s == 0, pos=s > 0)
        self.poly = c, a, b

    def __missing__(self, key: str) -> bool:
        self[key] = _nonneg(*self.poly)
        return self[key]


def poly_text(c: tuple[int, ...]) -> str:
    return sp.sstr(sum(v * X**k for k, v in enumerate(c)), order="none") if any(c) else "0"


def _stream():
    """按短到长给出例子：零多项式和单项式，然后模板，再是其余多项式。多项式是 (系数, a, b)，模板是 (例子, 事实)。"""
    polys = _polys()
    split = next(i for i, c in enumerate(polys) if sum(1 for v in c if v) > 1)
    for c in polys[:split]:
        yield from ((c, a, b) for a, b in INTERVALS)
    yield from _templates()
    for c in polys[split:]:
        yield from ((c, a, b) for a, b in INTERVALS)


def _rough(item) -> dict[str, bool]:
    return item[1] if len(item) == 2 else _Facts(*item)


def _example(item) -> Example:
    return item[0] if len(item) == 2 else Example(poly_text(item[0]), item[1], item[2])


def _nonzero(item) -> bool:
    return item[0].f != "0" if len(item) == 2 else any(item[0])


def search(rule: Rule, seconds: float = SECONDS) -> tuple[dict | None, int, bool]:
    """找最短的反例。返回（反例或 None，查过的例子数，是否查完整个族）。粗查命中的再精确复核，复核不过就接着找。"""
    t0 = time.perf_counter()
    for n, item in enumerate(_stream(), 1):
        if n % 2000 == 0 and time.perf_counter() - t0 > seconds:
            return None, n, False
        side = rule.breaks(_rough(item))
        if side is None:
            continue
        e = _example(item)
        try:
            facts = exact(e)
        except Exception:
            continue
        if rule.breaks(facts) == side:
            return _explain(rule, e, facts, side), n, True
    return None, n, True


def _witnessed(conditions: set[str], claim: str, look: int = 400) -> bool:
    """最短的几百个非零多项式里有没有一个让这些条件和结论同时成立：用来挑「补哪条能修好」，排除自相矛盾的条件。"""
    need = [*sorted(conditions, key=lambda c: c == "nonneg"), claim]
    return any(all(f[k] for k in need) for c in _polys()[1:look] for a, b in INTERVALS for f in [_Facts(c, a, b)])


def _explain(rule: Rule, e: Example, facts: dict[str, bool], side: str) -> dict:
    marks = "，".join(f"{ATOMS[c]} {'✓' if facts[c] else '✗'}" for c in rule.conditions) or "没有条件要查"
    value = value_text(e)
    if side == "suff":
        why = f"{marks}，但积分 = {value}，结论「{CLAIMS[rule.claim]}」不成立"
    else:
        why = f"积分 = {value}，结论成立，但{marks}：它推翻的是逆方向「结论 ⇒ 条件」，不推翻「条件 ⇒ 结论」"
    fix = [ATOMS[k] for k in ATOMS if side == "suff" and k not in rule.conditions and not facts[k]
           and _witnessed({*rule.conditions, k}, rule.claim)]
    return {**e.to_json(), "breaks": side, "value": value, "why": why, "fix": fix}


def support(rule: Rule, enough: int = 20, seconds: float = SECONDS) -> dict:
    """条件有没有被收窄成空集或只剩 f ≡ 0：数族里满足全部条件的非零例子，够 enough 个就停。"""
    count, t0 = 0, time.perf_counter()
    for n, item in enumerate(_stream(), 1):
        if n % 2000 == 0 and time.perf_counter() - t0 > seconds:
            break
        if _nonzero(item) and all(f[c] for f in [_rough(item)] for c in rule.conditions):
            count += 1
            if count >= enough:
                break
    return {"count": count, "enough": count >= enough, "trivial": count == 0}


def check(rule: dict, previous: list[dict] | None = None) -> dict:
    """一版规则跑一遍：找反例；把之前各版找到的反例全部重跑（回归）；查条件是不是空的。"""
    r = Rule.from_json(rule)
    ce, searched, complete = search(r)
    regression = []
    for old in previous or []:
        e = Example(str(old["f"]), int(old["a"]), int(old["b"]))
        try:
            still = r.breaks(exact(e)) is not None
        except Exception:
            still = None
        regression.append({**e.to_json(), "still": still})
    return {"ok": True, "text": r.text(), "counterexample": ce, "searched": searched, "complete": complete,
            "family": f"次数 ≤ {DEGREE}、系数 −{COEF}…{COEF} 的多项式和 {len(TEMPLATES)} 个有理、分段模板，"
                      f"区间 {len(INTERVALS)} 个",
            "regression": regression, "support": support(r)}
