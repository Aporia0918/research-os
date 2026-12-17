"""关键条件的临界值：把一个前提（参数、积分上下限的指数之类）在一串取值上扫一遍，看答案的类别在哪里变。

反常积分的收敛条件（∫₁^∞ 1/xᵖ 要 p>1）、含参极限的分段（lim x→0⁺ xᵏ ln x 在 k>0 时为 0）、
洛必达能不能用（是不是 0/0）都是这一类：条件跨过某个值，答案从一个数变成发散、∞ 或不存在。
求解器逐点算，数值复核逐点核，算不出或核不上的点记「?」，不拿来定边界。
临界变式就是边界上的那个值，和紧挨着边界另一侧的那个值：只改一处，答案的类别就变。
"""

from __future__ import annotations

import time
from fractions import Fraction

import sympy as sp

from .problem import Problem
from .solve import DIVERGE, DNE, FINITE, NEG_INF, POS_INF, IllDefined, numeric_agrees, show, solve

GRID = [Fraction(k, 2) for k in range(-6, 13)]  # -3, -2.5, …, 6：教材里参数题的临界值几乎都落在这里
CLASS = {FINITE: "有限值", DIVERGE: "发散", POS_INF: "+∞", NEG_INF: "-∞", DNE: "不存在"}


def _cls(p: Problem, sid: str, v: Fraction) -> tuple[str, str]:
    q = p.with_value(sid, str(sp.Rational(v.numerator, v.denominator)))
    try:
        a = solve(q)
    except IllDefined:
        return "?", ""
    if not numeric_agrees(q, a):
        return "?", a.text()
    if p.kind == "limit" and a.kind == FINITE and a.value[0] == 0:  # 极限题里「趋于 0」和「趋于别的数」分开算两类
        return "0", a.text()
    return CLASS[a.kind], a.text()


FINITE_LIKE = {"有限值", "0"}


def _edge(a: dict, b: dict) -> str:
    """两段之间的临界值。中间夹着算不出的点：只能说在这两点之间。单独一个点自成一段（p=1 时答案是另一类）就是它。
    否则取不收敛（发散、∞）那一侧的端点：教材写 p>1 收敛，p=1 归发散那边。"""
    lo, hi = Fraction(a["to"]), Fraction(b["from"])
    if hi - lo > Fraction(1, 2):
        return f"{lo}~{hi}"
    if b["from"] == b["to"] and b["class"] not in FINITE_LIKE | {"发散"} or a["from"] == a["to"]:
        return str(a["to"] if a["from"] == a["to"] else b["from"])
    if b["from"] == b["to"]:
        return str(b["from"])
    if a["class"] in FINITE_LIKE and b["class"] not in FINITE_LIKE:
        return str(hi)
    if b["class"] in FINITE_LIKE and a["class"] not in FINITE_LIKE:
        return str(lo)
    return f"{lo}~{hi}"


def scan(p: Problem, sid: str, grid: list[Fraction] | None = None, budget: float | None = None) -> dict:
    """一个前提槽在网格上的答案类别、分段和临界值。

    budget（秒）给手机用：先算整数点、再算半整数点，各自离原值近的先算，到时间就停；没算到的点不进结果，
    分段和临界值只按算到的点说（中间缺点的边界写成「1~2」这样的区间，不猜）。"""
    grid = grid or GRID
    now = _now(p, sid)
    order = sorted(grid, key=lambda v: (v.denominator != 1, abs(v - now))) if budget else grid
    t0, pts = time.perf_counter(), []
    for v in order:
        if budget and pts and time.perf_counter() - t0 > budget:
            break
        pts.append((v, *_cls(p, sid, v)))
    pts.sort(key=lambda x: x[0])
    known = [(v, c, t) for v, c, t in pts if c != "?"]
    segments: list[dict] = []
    for v, c, t in known:
        if segments and segments[-1]["class"] == c:
            segments[-1]["to"] = v
        else:
            segments.append({"from": v, "to": v, "class": c, "example": t})
    edges: list[str] = []
    for a, b in zip(segments, segments[1:], strict=False):
        e = _edge({**a, "from": str(a["from"]), "to": str(a["to"])}, {**b, "from": str(b["from"]), "to": str(b["to"])})
        if e not in edges:
            edges.append(e)
    return {"slot": sid, "points": [(str(v), c, t) for v, c, t in pts],
            "segments": [{**s, "from": str(s["from"]), "to": str(s["to"])} for s in segments],
            "edges": edges,
            "unknown": [str(v) for v, c, _ in pts if c == "?"]}


def _now(p: Problem, sid: str) -> Fraction:
    return Fraction(str(sp.nsimplify(p.value(str(p.slot(sid).value)))))


def critical_changes(p: Problem, sid: str, scanned: dict | None = None) -> list[dict]:
    """临界变式：原值所在那一段的两头各往外走一个网格点，就是跨过临界值的那个取值。附上它的答案和类别。"""
    s = scanned or scan(p, sid)
    now = _now(p, sid)
    seg = next((g for g in s["segments"] if Fraction(g["from"]) <= now <= Fraction(g["to"])), None)
    if seg is None:
        return []
    known = {Fraction(v): (c, t) for v, c, t in s["points"] if c != "?"}
    out = []
    for side in (-1, 1):
        edge = Fraction(seg["from"] if side < 0 else seg["to"])
        nxt = [v for v in known if (v < edge if side < 0 else v > edge)]
        if nxt:
            beyond = max(nxt) if side < 0 else min(nxt)
            c, t = known[beyond]
            out.append({"value": str(beyond), "class": c, "answer": t, "from": seg["class"]})
    return out


def describe(p: Problem, sid: str, scanned: dict) -> str:
    """「s>0 时收敛（有限值），s≤0 时发散」这样的一句。只说网格上看到的，不外推。"""
    name = p.slot(sid).name or "参数"
    parts = []
    for g in scanned["segments"]:
        rng = f"{name}={g['from']}" if g["from"] == g["to"] else f"{g['from']}≤{name}≤{g['to']}"
        parts.append(f"{rng}：{g['class']}")
    return "；".join(parts)


__all__ = ["scan", "critical_changes", "describe", "show"]
