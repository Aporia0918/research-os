"""AI 解答体检与「你来改一处」（计划书 1.3 创新点、2.3.2 原理验证；复赛前提前接入 App）。

AI 的解答写成一串项：同一个极限或定积分换了写法（被求式变了，前提不变），或者一个数；最后一项是 AI 的答案。
第 k 步成立 ⇔ 在当前前提下第 k−1 项和第 k 项的值相等。值一律由求解器算，求不出记「?」，不判错。
把每个前提按变式算子只改一处再重放一遍，就得到依赖图：改哪一处，哪一步会失效。
"你来改一处"用同一张图：学生自己挑一处、挑新值、先预测，求解器再算新答案、指出 AI 原解法第几步不能照搬。
"""

from __future__ import annotations

from dataclasses import replace

import sympy as sp

from .engine import cost, explain, key
from .grade import parse_answer, same
from .method import DIFFER, axes, primary, step
from .operators import Change, changes
from .problem import Problem, Slot, to_expr
from .render import LABELS, pretty, slot_text
from .solve import DIVERGE, DNE, FINITE, NEG_INF, POS_INF, Answer, IllDefined, as_answer, numeric_agrees, solve

OK, BROKEN, UNKNOWN = "ok", "broken", "unknown"
MAX_STEPS = 8


def chain(p: Problem, items: list[str]) -> list[str]:
    """大模型或规则拆出的等式链 → 能算的项。只认极限和定积分；有一项读不懂、带了题目里没有的字母，整条不要，
    这道题就不做体检（照常核验）。开头把题目原样抄了一遍的项去掉。"""
    if p.kind not in ("limit", "integral"):
        return []
    known = {to_expr(n, p.names) for n in p.names}
    out = []
    for raw in map(str, items[:MAX_STEPS]):
        if (a := parse_answer(raw, p.kind)) and a.kind != FINITE:  # 「不存在」「发散」「∞」
            out.append(raw)
            continue
        try:
            e = to_expr(raw, p.names)
        except Exception:
            return []
        if not e.free_symbols <= known:
            return []
        out.append(raw)
    while out and _restates(p, out[0]):
        out.pop(0)
    return out if out and not is_form(p, out[-1]) else []  # 最后一项得是 AI 算出的数


def _restates(p: Problem, piece: str) -> bool:
    try:
        return to_expr(piece, p.names).subs(p.params) == p.function()
    except Exception:
        return False


def is_form(p: Problem, piece: str) -> bool:
    """含自变量的项是题目的另一种写法；不含的是一个数（可以带参数）。"""
    try:
        return p.x in to_expr(piece, p.names, evaluate=False).free_symbols
    except Exception:
        return False


def _value(p: Problem, piece: str | None) -> Answer | None:
    """None 代表题目本身。"""
    try:
        if piece is None:
            return solve(p)
        if is_form(p, piece):  # AI 写下的式子照字面算：绝对值前提管的是题目，不管它
            return solve(replace(p, expr=piece, slots=tuple(s for s in p.slots if s.type != "abs")))
        return _number(p, piece)
    except IllDefined:
        return None
    except Exception:
        return parse_answer(piece or "", p.kind)  # 「不存在」「发散」这类词


def _number(p: Problem, piece: str) -> Answer:
    """不含自变量的一项。AI 换元、分部积分后写出的别的积分或极限（Integral(u**2, (u, 0, 1))、Limit(...)）
    照字面单独交给求解器算，再代回这一项；算不出、发散、数值复核对不上，这一项记「?」，不判错。"""
    e = p.value(piece)
    if e.has(sp.Integral, sp.Limit):
        e = e.replace(lambda a: isinstance(a, (sp.Integral, sp.Limit)), _part)
    return as_answer(e)


def _part(a: sp.Expr) -> sp.Expr:
    if isinstance(a, sp.Integral) and len(a.limits) == 1 and len(a.limits[0]) == 3:
        v, lo, hi = a.limits[0]
        q = Problem("integral", sp.sstr(a.function), str(v),
                    (Slot("c1", "lower", sp.sstr(lo)), Slot("c2", "upper", sp.sstr(hi))))
    elif isinstance(a, sp.Limit):
        f, v, at, d = a.args
        side = str(d) if at.is_finite and str(d) in ("+", "-") else ""
        q = Problem("limit", sp.sstr(f), str(v),
                    (Slot("c1", "point", sp.sstr(at)), *([Slot("c2", "side", side)] if at.is_finite else [])))
    else:
        raise IllDefined("看不懂这一项里的积分或极限")
    ans = solve(q)
    if ans.kind not in (FINITE, POS_INF, NEG_INF) or not numeric_agrees(q, ans):
        raise IllDefined("这一项里的积分或极限算不出确定的数")
    return ans.value[0] if ans.kind == FINITE else sp.oo if ans.kind == POS_INF else -sp.oo


def statuses(p: Problem, steps: list[str]) -> list[str]:
    vals = [_value(p, s) for s in (None, *steps)]
    out, last = [], vals[0]
    for b in vals[1:]:  # 算不出的项（记「?」）跳过：后面能算的项接着和最近一个算得出的值比
        a = last
        out.append(UNKNOWN if a is None or b is None or a.kind == b.kind == DIVERGE else OK if same(a, b) else BROKEN)
        last = b if b is not None else last
    return out  # 两个发散积分「相等」说明不了什么；一个发散一个是数，那就是错


def cond(p: Problem, sid: str) -> str:
    """一个前提此刻的样子，用在「只在…时成立」里。"""
    s = p.slot(sid)
    if s.type == "abs":
        w = f"|{pretty(s.name, p.names)}|" if s.name else "外层绝对值"
        return f"{'有' if s.value else '没有'}{w}"
    return f"{LABELS[s.type]} {slot_text(p, s)}" if s.type in ("lower", "upper") else slot_text(p, s)


def swap(p: Problem, q: Problem, sid: str) -> str:
    """「积分下限 0 改成 1」「x→1 改成 x→∞」。"""
    s, t = p.slot(sid), q.slot(sid)
    if s.type in ("lower", "upper"):
        return f"{LABELS[s.type]} {slot_text(p, s)} 改成 {slot_text(q, t)}"
    return f"{cond(p, sid)} 改成 {cond(q, sid)}"


def _runs(p: Problem, steps: list[str]) -> list[tuple[Change, list[str]]]:
    """每种「只改一处」重放一遍；改完题目本身算不出的不计（变式门控也会拒）。"""
    return [(c, statuses(q, steps)) for c in changes(p) if _value(q := c.apply(p), None) is not None]


def audit(p: Problem, steps: list[str]) -> dict:
    """逐步核对 + 依赖图。首个不成立的第 k 步：只改某个前提它就成立 → 条件相关（AI 默认了别的条件）；怎么改都不成立
    → 方法错误。最后一步本是代入算数，若改前提也能成立，分不清是算错还是看错条件，和错答反推一样标待复核。"""
    base, runs = statuses(p, steps), _runs(p, steps)
    depends: list[list[str]] = [[] for _ in steps]
    for c, st in runs:
        for i, (a, b) in enumerate(zip(base, st, strict=True)):
            if a == OK and b == BROKEN and (lab := f"{LABELS[c.type]}") not in depends[i]:
                depends[i].append(lab)
    first = next((k for k, s in enumerate(base, 1) if s == BROKEN), None)
    verdict, why, last = None, "", len(steps)
    method = [k < last or is_form(p, steps[-1]) for k in range(1, last + 1)]  # 最后一步只是代入算数，不算方法步骤
    breaks = [key(c) for c, st in runs if any(m and a == OK and b == BROKEN for m, a, b in zip(method, base, st, strict=True))]
    if first:
        hits = sorted((c for c, st in runs if st[first - 1] == OK), key=lambda c: cost(p, c))[:3]  # 改动小的说在前
        then = "、或把 ".join(swap(p, c.apply(p), c.slot) for c in hits)
        if hits and first == last:
            verdict, why = "review", f"第 {first} 步可能算错了，也可能是看错了条件（把 {then} 它就对了），待复核"
        elif hits:
            verdict, why = "premise", f"第 {first} 步只有把 {then} 才成立，AI 默认了不是这题的条件"
        elif first == last:
            verdict, why = "calc", f"第 {first} 步得出的数不对，改哪个条件都对不上：算错了，或方法用错了"
        else:
            verdict, why = "method", f"第 {first} 步怎么改条件都不成立，是方法用错了"
    elif UNKNOWN in base:
        verdict, why = "unsure", "有的步骤求解器算不出，标了「?」，那几步不判"
    else:
        verdict, why = "pass", "每一步在本题条件下都成立"
    warnings = _cancels(p, steps)
    if warnings:  # 答案碰巧对时单独提醒；答案本来就错了，点明错在哪种替换
        why += (f"{'；但' if verdict == 'pass' else '。'}第 {warnings[0]} 步把加减里的项各自换成等价无穷小后主部抵消成了 0，"
                f"这种替换在加减中不成立{'，答案碰巧对也不能这样做' if verdict == 'pass' else ''}")
    return {"ok": True, "steps": [{"text": pretty(s, p.names), "status": st, "depends": d}
                                  for s, st, d in zip(steps, base, depends, strict=True)],
            "first": first, "verdict": verdict, "why": why, "warnings": warnings, "breaks": breaks}


def _cancels(p: Problem, steps: list[str]) -> list[int]:
    """极限题里写成含自变量的一项、化简后恒为 0（1/x − 1/x、(x − x)/x³）：等价无穷小在加减里替换、主部抵消的痕迹。
    题目本身恒为 0 的不算。只提醒，不改结论：值相等时这一步按值核对是成立的。"""
    if p.kind != "limit":
        return []
    try:
        if sp.simplify(p.function()) == 0:
            return []
    except Exception:
        return []
    out = []
    for k, s in enumerate(steps, 1):
        try:
            if is_form(p, s) and sp.simplify(to_expr(s, p.names)) == 0:
                out.append(k)
        except Exception:
            continue
    return out


# ---- 你来改一处 ----------------------------------------------------------------------------------------------


def menu(p: Problem) -> list[dict]:
    """每处前提能改成什么（就是变式算子的候选）。只给改法，不给答案：学生要先预测。"""
    out: dict[str, dict] = {}
    for c in changes(p):
        s = p.slot(c.slot)
        row = out.setdefault(c.slot, {"id": c.slot, "label": LABELS[s.type], "now": slot_text(p, s), "options": []})
        row["options"].append({"key": key(c), "value": c.new, "text": cond(c.apply(p), c.slot)})
    return list(out.values())


def whatif(p: Problem, sid: str, value: object, predict: str | None = None, guess: str | None = None,
           steps: list[str] | None = None, methods: list[str] | None = None) -> dict:
    """学生改了一处：求解器算新答案（改完不成立就说为什么），对照学生的预测，再说 AI 原解法哪一步不能照搬。"""
    q = p.with_value(sid, value)
    before = solve(p)
    try:
        after = solve(q)
    except IllDefined as e:
        return {"ok": True, "verdict": "ill", "before": before.to_json(), "after": None, "explain": explain(p, q, sid),
                "why": f"这样改题目不成立：{_ill(e)}", "predicted": None, "guessRight": None, "ai": None, "method": None}
    if not numeric_agrees(q, after):
        return {"ok": False, "error": "改完这道题求解器和数值复核对不上，这处改法先不判"}
    m = primary(p, methods)
    ax = axes(q, before, after, m)
    changed = ax.result == DIFFER
    predicted = None if predict not in ("change", "same") else (predict == "change") == changed
    right = None
    if predict == "change" and guess and guess.strip():
        right = same(parse_answer(guess, q.kind), after)
    return {"ok": True, "verdict": "changed" if changed else "same", "before": before.to_json(), "after": after.to_json(),
            "explain": explain(p, q, sid), "why": _answer_line(before, after, changed), "predicted": predicted,
            "guessRight": right, "ai": replay(p, q, sid, steps) if steps else None,
            "method": m and {"name": m.name, "broken": [step(m, b).text for b in ax.broken]}}


def _answer_line(before: Answer, after: Answer, changed: bool) -> str:
    if not changed:
        return f"答案还是 {before.text()}"
    if after.kind == DNE:
        return f"答案从 {before.text()} 变成「不存在」：左右两侧极限不相等"
    return f"答案从 {before.text()} 变成 {after.text()}"


def _ill(e: IllDefined) -> str:
    return str(e) or "改完以后求解器算不出确定的结果（极限振荡、积分算不出之类）"


def replay(p: Problem, q: Problem, sid: str, steps: list[str]) -> dict:
    """AI 原解法换到新题上：第几步失效。方法步骤（指向一个新写法）失效说「不能照搬」，只有最后代入的数变了说方法照用；
    AI 原来就不成立的一步，改完成立了，说明 AI 默认的正是这个改法。"""
    base, now = statuses(p, steps), statuses(q, steps)
    pairs = list(enumerate(zip(base, now, strict=True), 1))
    broken = [k for k, (a, b) in pairs if a == OK and b == BROKEN]
    method = [k for k in broken if k < len(steps) or is_form(p, steps[k - 1])]
    fixed = [k for k, (a, b) in pairs if a == BROKEN and b == OK]
    still = [k for k, (a, b) in pairs if a == b == BROKEN]
    if method:
        line = f"AI 的第 {method[0]} 步只在 {cond(p, sid)} 时成立，{swap(p, q, sid)} 后这一步不能照搬"
    elif broken:
        line = "AI 的方法照样能用，只是最后代入算出的数变了"
    elif fixed:
        line = f"AI 原来不成立的第 {fixed[0]} 步，{swap(p, q, sid)} 后成立了：AI 默认的正是这个条件"
    elif still:
        line = f"AI 的第 {still[0]} 步在新题上也不成立"
    elif UNKNOWN in now:
        line = "AI 的有几步在新题上求解器算不出，这几步不判"
    else:
        line = "AI 的每一步在新题上都还成立"
    return {"broken": broken, "first": method[0] if method else None, "text": line,
            "steps": [{"text": pretty(s, p.names), "status": st} for s, st in zip(steps, now, strict=True)]}
