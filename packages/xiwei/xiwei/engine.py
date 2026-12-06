"""「改一处」变式：候选 → 门控 ①②④ + ③′ 双轴 → 目标函数选一道（计划书 2.4.4—2.4.6，v14 2.3）。"""

from __future__ import annotations

import difflib
import re
import time
from dataclasses import dataclass, field

import sympy as sp

from . import bkt
from .code import FLIP
from .diagnose import Miss, misses, probe
from .method import DIFFER, INVARIANT, REASON, Axes, Method, axes, primary
from .operators import Change, changes
from .problem import Problem
from .render import LABELS, slot_text, text
from .solve import DNE, Answer, IllDefined, numeric_agrees, solve

TRIES, BUDGET, SECONDS = 3, 8, 6.0  # 凑够 3 个可出的候选就停；最多试 8 个、最多花 6 秒，一个都不过就不出题
STOP_BITS, ROUNDS = 0.05, 3  # 信息增益低于 0.05 bit 或一轮出满 3 题就停（补充方案 2.4）
W1, W2, W3, W4, LAMBDA, ALPHA, BETA = 1.0, 1.0, 0.5, 1.0, 0.2, 0.5, 0.5  # W4：同答异理是重点变式（v14）


@dataclass
class Variant:
    change: Change
    problem: Problem
    answer: Answer
    axes: Axes
    misses: list[Miss]
    bits: float
    score: float

    @property
    def role(self) -> str:
        return self.axes.role or ""


@dataclass
class Result:
    original: Answer
    method: Method | None  # 原题的方法；方法轴就拿它到变式上复查
    variant: Variant | None
    tried: list[dict] = field(default_factory=list)  # 每个试过的候选：改了哪里、卡在第几道门（0 表示可出）、两轴结果


def key(c: Change) -> str:
    return f"{c.slot}={c.new}"


def gate(p: Problem, c: Change, original: Answer, m: Method | None) -> tuple[int, Answer | None, Axes | None]:
    """按开销从低到高：① 单因（只比结构）→ ② 良定义（求解）→ ④ 数值复核 → ③′ 双轴。返回（卡住的门控号或 0，变式答案，两轴）。"""
    q = c.apply(p)
    diff = [s.id for s, t in zip(p.slots, q.slots, strict=True) if s != t]
    if diff != [c.slot] or (p.kind, p.expr, p.rhs) != (q.kind, q.expr, q.rhs):
        return 1, None, None
    try:
        a = solve(q)
    except IllDefined:
        return 2, None, None
    if a.kind == DNE:  # 左右极限不等的题留给错答反推用，不拿来当变式
        return 2, None, None
    if not numeric_agrees(q, a):
        return 4, None, None
    ax = axes(q, original, a, m)
    return (0 if ax.role else 3), a, ax


def cost(p: Problem, c: Change) -> float:
    """改动成本：渲染后题面的记号差 + α·数字复杂度 + β·题面长度变化。"""
    tok = lambda s: re.findall(r"\d+|[a-zA-Zα-ωπ∞]+|\S", s)  # noqa: E731
    a, b = tok(text(p)), tok(text(c.apply(p)))
    edits = sum(max(i2 - i1, j2 - j1) for op, i1, i2, j1, j2 in difflib.SequenceMatcher(a=a, b=b).get_opcodes()
                if op != "equal")
    news = c.new if isinstance(c.new, list) else [c.new]
    nums = [sp.sympify(v) for v in news if isinstance(v, str) and v not in FLIP and v not in "+-"]  # 比较符、方向不是数
    messy = sum(1 for v in nums if v.is_number and v.is_finite and (not v.is_integer or abs(v) > 100))
    return edits + ALPHA * messy + BETA * abs(len(b) - len(a)) / 4


def candidates(p: Problem, mastery: dict[str, float], used: set[str], skip: set[str], slots: list[str] | None) -> list[Change]:
    """按单槽粗估排序后的前 BUDGET 个候选。"""
    rough = lambda c: W2 * bool(c.op.breaks & used) + W3 * bkt.info_gain(bkt.Probe({c.kc: (0,)}), mastery) \
        - LAMBDA * cost(p, c)  # noqa: E731
    pool = (c for c in changes(p) if key(c) not in skip and (not slots or c.slot in slots))
    return sorted(pool, key=rough, reverse=True)[:BUDGET]


def generate(p: Problem, mastery: dict[str, float] | None = None, methods: list[str] | None = None,
             exclude: list[str] | None = None, slots: list[str] | None = None, invariant: bool = False) -> Result:
    """目标函数 W1·类别变 + W2·方法失效 + W3·EIG + W4·同答异理 − λ·成本。依次过门控，凑够 TRIES 个再比完整得分。

    slots 非空时只在这些前提槽里出题（学生点中的「承重墙」）。不变量对照题平时不出，invariant 为真时优先出一道。
    """
    mastery, used = mastery or {}, set(methods or [])
    original = solve(p)  # 原题本身算不出就整题转手动，异常交给调用方
    if original.kind == DNE or not numeric_agrees(p, original):
        raise IllDefined("原题的符号解和数值复核对不上")
    m = primary(p, methods)
    result, passed, t0 = Result(original, m, None), [], time.perf_counter()
    for c in candidates(p, mastery, used, set(exclude or []), slots):
        if sum(v.role != INVARIANT for v in passed) == TRIES or time.perf_counter() - t0 > SECONDS:
            break
        failed, a, ax = gate(p, c, original, m)
        result.tried.append({"op": c.op.code, "slot": c.slot, "new": c.new, "gate": failed,
                             **({"result": ax.result, "method": ax.method, "role": ax.role} if ax else {})})
        if failed or (ax.role == INVARIANT and not invariant):  # 平时不出不变量对照题，也就不必算它的观测模型
            continue
        q = c.apply(p)
        ms = misses(q, p, a)
        bits = bkt.info_gain(probe(ms), mastery) if ms else 0.0
        score = (W1 * (a.kind != original.kind) + W2 * bool(c.op.breaks & used) + W3 * bits + W4 * (ax.role == REASON)
                 - LAMBDA * cost(p, c))
        passed.append(Variant(c, q, a, ax, ms, bits, score))
    pool = [v for v in passed if v.role == INVARIANT] if invariant else []
    pool = pool or [v for v in passed if v.role in (DIFFER, REASON)]
    result.variant = max(pool, key=lambda v: v.score, default=None)
    return result


def explain(p: Problem, q: Problem, sid: str) -> str:
    return f"「{LABELS[p.slot(sid).type]}」从 {slot_text(p, p.slot(sid))} 改成了 {slot_text(q, q.slot(sid))}"
