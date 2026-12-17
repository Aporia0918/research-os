"""方法前提核查：洛必达和等价无穷小什么时候能用，由求解器逐条查。

洛必达要两条：① 代入后是 0/0 或 ∞/∞；② f′/g′ 的极限存在（或为 ±∞）。② 不成立时原极限仍可能存在
（lim x→∞ (x+sin x)/x = 1），只是这条路走不通。
等价无穷小只能整体替换乘除里的因子。加减里各项分别换成等价无穷小，主部会互相抵消，结果可能错
（(sin x − tan x)/x³ 换完是 0，实际是 −1/2），也可能碰巧对（1/sin x − 1/x 换完 1/x − 1/x = 0，答案也是 0）。
这里把「天真替换」照做一遍：换完的式子恒为 0（主部抵消），或者换完的极限和真值不同，就标成陷阱。
"""

from __future__ import annotations

import sympy as sp

from .method import form
from .problem import Problem
from .solve import FINITE, NEG_INF, POS_INF, IllDefined, deadline, solve


def _tends(e: sp.Expr, x: sp.Symbol, at: sp.Expr, side: str) -> sp.Expr | None:
    try:
        return sp.limit(e, x, at, side or "+-") if at.is_finite else sp.limit(e, x, at)
    except Exception:
        return None


def naive(p: Problem) -> sp.Expr | None:
    """每个趋于 0 的 sin u、tan u、arcsin u、arctan u、ln(1+u)、e^u−1 里的 u 照抄，(1+u)^a 换成 1+au，cos u 换成 1。
    没有能换的就返回 None（这题用不上等价无穷小）。"""
    f, x = p.function(), p.x
    at, side = p.approach()
    rules = []
    for a in f.atoms(sp.sin, sp.tan, sp.asin, sp.atan, sp.sinh, sp.tanh, sp.cos, sp.log, sp.exp, sp.Pow):
        u = a.args[0]
        if isinstance(a, sp.log):
            if _tends(u, x, at, side) == 1:
                rules.append((a, u - 1))
        elif isinstance(a, sp.exp):
            if _tends(u, x, at, side) == 0:
                rules.append((a, 1 + u))
        elif isinstance(a, sp.Pow):
            base, k = a.args
            if k.is_number and x in base.free_symbols and _tends(base, x, at, side) == 1:
                rules.append((a, 1 + k * (base - 1)))
        elif isinstance(a, sp.cos):
            if _tends(u, x, at, side) == 0:
                rules.append((a, sp.Integer(1)))
        elif _tends(u, x, at, side) == 0:
            rules.append((a, u))
    if not rules:
        return None
    return f.xreplace(dict(rules))


def equivalent_trap(p: Problem) -> dict | None:
    """天真替换的结果；None 表示这题没有能换的。"""
    try:
        with deadline():
            g = naive(p)
            if g is None:
                return None
            cancels = sp.simplify(g) == 0 and sp.simplify(p.function()) != 0
            at, side = p.approach()
            got = _tends(g, p.x, at, side)
    except IllDefined:
        return {"naive": None, "trap": None, "why": "算不出"}
    true = solve(p)
    if true.kind == FINITE:
        wrong = got is None or got.has(sp.AccumBounds) or sp.simplify(got - true.value[0]) != 0
    else:
        wrong = got != {POS_INF: sp.oo, NEG_INF: -sp.oo}.get(true.kind, sp.nan)
    trap = bool(cancels or wrong)
    why = ("加减里的项各自换成等价无穷小后主部抵消成 0，这样换在加减中不成立" if cancels else
           f"各项换成等价无穷小后极限变成 {sp.sstr(got)}，真值是 {true.text()}" if wrong else "整体替换不改变极限，这题可以用")
    return {"naive": sp.sstr(g), "naiveLimit": None if got is None else sp.sstr(got), "true": true.text(),
            "cancels": bool(cancels), "trap": trap, "why": why}


def lhopital(p: Problem) -> dict | None:
    """洛必达的两条前提。不是分式（0·∞、1^∞ 之类要先变形）返回 None。"""
    g, x = p.function(), p.x
    num, den = sp.fraction(sp.together(g))
    if not den.has(x):
        return None
    try:
        with deadline():
            at, side = p.approach()
            ends = [_tends(e, x, at, side) for e in (num, den)]
            swings = any(e is not None and e.has(sp.AccumBounds) for e in ends)  # sin x 在 ∞ 处来回摆：有界，不是 ∞
            kind = ("0/0" if ends == [0, 0] else "∞/∞" if all(e is not None and e.is_infinite for e in ends)
                    else "" if swings else form(p))  # ∞−∞ 先通分成一个分式再看（1/sin x − 1/x 通分后是 0/0）
            ratio = sp.simplify(sp.diff(num, x) / sp.diff(den, x))
            lim = _tends(ratio, x, at, side)
    except (IllDefined, ValueError):
        return {"form": None, "ratioExists": None, "ok": None}
    exists = lim is not None and not lim.has(sp.AccumBounds, sp.Limit, sp.nan) and lim != sp.zoo
    ok = kind in ("0/0", "∞/∞") and exists
    why = ("不是 0/0 或 ∞/∞，不能用洛必达" if kind not in ("0/0", "∞/∞") else
           "f′/g′ 的极限不存在，洛必达这条路走不通（原极限可能仍存在）" if not exists else "两条前提都满足")
    return {"form": kind or "不是未定式", "ratio": sp.sstr(ratio), "ratioLimit": None if lim is None else sp.sstr(lim),
            "ratioExists": bool(exists), "ok": bool(ok), "why": why}


def check(p: Problem) -> dict:
    return {"lhopital": lhopital(p), "equivalent": equivalent_trap(p)} if p.kind == "limit" else {}
