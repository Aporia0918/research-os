"""手机端（Pyodide / Chaquopy）、服务端和测试调用的唯一入口：JSON 进，JSON 出。不存会话状态，只缓存算过的结果（solve.memo）。"""

from __future__ import annotations

import json

import sympy as sp

from . import bkt, critical, llm, traps
from . import null as zero
from . import rule as rules
from .diagnose import diagnose, label, options
from .engine import ROUNDS, STOP_BITS, Variant, explain, generate, key, sensitivity
from .grade import VERIFIER, parse_answer, same
from .method import DIFFER, REASON, Method, axes, primary, step
from .ocr import clean, differ_at, disagree, suspects
from .operators import KC
from .problem import Problem
from .read import methods as methods_of
from .read import read, solution
from .render import LABELS, RULES, segments, slot_text
from .solve import IllDefined, show, solve
from .steps import audit, cond, menu, replay, whatif


def _view(p: Problem) -> dict:
    return {"problem": p.to_json(), "segments": [list(s) for s in segments(p)],
            "premises": [{"id": s.id, "label": LABELS[s.type], "text": slot_text(p, s), "kc": KC[s.type]} for s in p.slots]}


def _changed(p: Problem, q: Problem) -> str:
    return next(s.id for s, t in zip(p.slots, q.slots, strict=True) if s != t)


def api_read(text: str, ocr: bool = False, alts: list | None = None) -> dict:
    """读题。ocr=True 表示文字来自截图识别：先按规则纠偏，读不出时把纠偏后的草稿和改动清单交回给学生手改。

    alts 是同一张图预处理后再识别的文字。几次读出的题不一样、或者识别文字里有
    「趋近 8」这类常见误认，就在 check 里列出来，要学生对照原图核对（计划书 2.2 难点二第三级：不硬出题）。
    """
    if not ocr:
        try:
            p, claim = read(text)
        except ValueError as e:
            return {"ok": False, "error": str(e)}
        return {"ok": True, **_view(p), "claim": claim, "methods": methods_of(text), "chain": solution(text, p),
                "source": "rules"}
    tries = [_attempt(t) for t in [text, *(alts or [])]]
    keys = [key_of(t["problem"]) for t in tries if t["problem"]]
    # 多数票；平票时取可疑处少的那次，再平取原图那次
    best = min(tries, key=lambda t: (-keys.count(key_of(t["problem"])) if t["problem"] else 1, len(t["check"])))
    same = [t for t in tries if t["problem"] and key_of(t["problem"]) == key_of(best["problem"])] if best["problem"] else [best]
    check = list(dict.fromkeys(c for t in same for c in t["check"]))  # 读成同一道题的几遍，哪一遍看出的可疑处都要核对
    if len(set(keys)) > 1:  # 只算读成了题的几遍：另一遍根本读不出，不算矛盾
        other = next(t for t in tries if t["problem"] and key_of(t["problem"]) != key_of(best["problem"]))
        check.insert(0, f"同一张图识别了 {len(tries)} 遍，读出来的不一样：另一遍读成「{other['draft']}」")
    else:
        if best is not tries[0] and not tries[0]["problem"]:
            check.insert(0, "原图那遍没读出题，这是放大后再认一遍的结果")
        if not best["problem"] or best["problem"][0].kind != "loop":  # 程序题按语法树比，空格、大小写的出入不算
            check += [d for t in tries if t not in same and (d := disagree(best["draft"], t["draft"]))]
    doubts = [*best["doubts"], *(d for t in tries if t is not best and (d := differ_at(best["draft"], t["draft"])))]
    extra = {"draft": best["draft"], "fixes": best["fixes"], "check": check, "doubts": _located(best["draft"], doubts)}
    if not best["problem"]:
        return {"ok": False, "error": best["error"], **extra}
    p, claim = best["problem"]
    return {"ok": True, **_view(p), "claim": claim, "methods": methods_of(best["draft"]), "chain": solution(best["draft"], p),
            "source": "rules", **extra}


def _attempt(raw: str) -> dict:
    fixed = clean(raw)
    try:
        problem, error = read(fixed["text"]), None
    except ValueError as e:
        problem, error = None, str(e)
    check = suspects(raw, fixed["fixes"], problem and problem[0])
    return {"raw": raw, "draft": fixed["text"], "fixes": fixed["fixes"], "problem": problem, "error": error, "check": check,
            "doubts": fixed["doubts"]}


def _located(draft: str, doubts: list[dict]) -> list[dict]:
    """可疑处落到草稿里的位置（没给位置的按文字找第一处没被占的），同一处只留一条，按位置排好。"""
    out: list[dict] = []
    for d in doubts:
        at = d.get("at")
        if at is None:
            at = next((i for i in _finds(draft, d["text"]) if all(i >= o["at"] + len(o["text"]) or i + len(d["text"]) <= o["at"]
                                                                   for o in out)), -1)
        if at >= 0 and all(at >= o["at"] + len(o["text"]) or at + len(d["text"]) <= o["at"] for o in out):
            out.append({**d, "at": at})
    return sorted(out, key=lambda d: d["at"])


def _finds(text: str, part: str):
    i = text.find(part)
    while i >= 0:
        yield i
        i = text.find(part, i + 1)


def key_of(read_result: tuple) -> str:
    return read_result[0].key


def api_llm_request(text: str, model: str) -> dict:
    """大模型读题的请求体，交给调用方发出去（钥匙只在调用方手里）。"""
    return {"ok": True, "body": llm.request(text, model)}


def api_llm_result(text: str, content: str) -> dict:
    """校验大模型回的结构；不合格就退回规则读题，规则也读不出时页面转手动。"""
    try:
        r = llm.result(content)
    except Exception as e:  # 模型回的是不可信文本，结构上任何一处不合格都同样处理：退回规则读题
        return {**api_read(text), "llmError": str(e) or type(e).__name__}
    return {"ok": True, **_view(r["problem"]), "claim": r["claim"], "steps": r["steps"], "aiKey": r["key"],
            "methods": methods_of(text + " ".join(r["steps"])), "chain": r["chain"] or solution(text, r["problem"]),
            "source": "llm"}


def api_see_request(model: str) -> dict:
    """看图读题的请求体，图片由调用方补到 content 末尾（见 llm.see_request）。"""
    return {"ok": True, "body": llm.see_request(model)}


def api_see_result(content: str) -> dict:
    """看图读题的回复：抄出了题面就按大模型读题的路子校验结构（结构不合格就拿抄下的题面按规则读）；
    连题面都没抄出来就 seen=False，调用方改用手机本地识别。"""
    try:
        text, rest = llm.seen(content)
    except Exception as e:  # 不可信文本，任何一处不对都同样处理
        return {"ok": False, "seen": False, "error": str(e) or type(e).__name__}
    return {**api_llm_result(text, rest), "seen": True, "draft": text,
            "check": ["题面是大模型看图抄下来的，对照上面的原图核对一遍"]}


def api_generate(problem: dict, mastery: dict | None = None, methods: list | None = None, claim: str | None = None,
                 exclude: list | None = None, asked: int = 0, slots: list | None = None, chain: list | None = None,
                 aiBreaks: list | None = None) -> dict:
    """出下一道变式。exclude 是这一轮出过的改动（不重复出）；asked 是这一轮已出的题数，到 ROUNDS 或信息增益太小就停。

    每轮最后一题有不变量对照题就出它（v14「少量下发」）。slots 是学生点的「承重墙」：只改这几处，
    一个都出不了（改了答案和方法都不变）时 wall 为 False，不出题。
    chain 是 AI 解答拆出的等式链，aiBreaks 是体检算出的会让 AI 方法步骤失效的改动：优先出这类变式，
    结果页再说 AI 的哪一步在新题上不能照搬（variant.ai）。
    """
    if asked >= ROUNDS:
        return {"ok": True, "stop": True, "variant": None}
    try:
        p = Problem.from_json(problem)
        r = generate(p, mastery, methods, exclude, slots, invariant=not slots and asked == ROUNDS - 1, ai_breaks=aiBreaks)
    except (ValueError, IllDefined) as e:
        return {"ok": False, "error": f"这道题求解器算不出来（{e}），先手动出题或只复做原题"}
    out = {"ok": True, "original": {**_view(p), "answer": r.original.to_json(), "method": _method(r.method)},
           "tried": r.tried}
    if claim:
        out["aiDisagrees"] = not same(parse_answer(claim, p.kind), r.original)
    v = r.variant
    if v is None and slots:
        return {**out, "stop": False, "variant": None, "wall": False}
    if v is None:
        return {**out, "stop": True, "variant": None,
                "error": None if asked else "候选都没过门控，这道题先不出变式（记为待人工出题）"}
    if asked and v.bits < STOP_BITS and v.role == DIFFER:
        return {**out, "stop": True, "variant": None}
    q, sid = v.problem, v.change.slot
    out["original"]["premises"] = [{**x, "key": x["id"] == sid} for x in out["original"]["premises"]]
    return {**out, "stop": False, **({"wall": True} if slots else {}), "variant": {
        **_view(q), "answer": v.answer.to_json(), "changed": sid, "key": key(v.change), "op": v.change.op.code,
        "kc": v.change.kc, "bits": round(v.bits, 3), "explain": explain(p, q, sid), "role": v.role,
        "method": _method(r.method, v.axes.broken) if v.axes.method != "unknown" else None,
        "hints": _hints(p, r.original, r.method, v),
        "options": [a.to_json() for a in options(q, p, v.answer)],
        "ai": replay(p, q, sid, [str(c) for c in chain]) if chain else None}}


def _method(m: Method | None, broken: tuple[str, ...] = ()) -> dict | None:
    """原方法和它的适用前提；变式上逐条复查过的标出哪步不成立。预测卡上「哪一步不成立了」就从这里出选项。"""
    return m and {"name": m.name, "steps": [{"id": s.id, "text": s.text, "ok": s.id not in broken} for s in m.steps]}


def _hints(p: Problem, original, m: Method | None, v: Variant) -> list[str]:
    """三级按需提示（v14 2.5）：① 变化位置 → ② 相关规则 → ③ 完整解释。"""
    q, sid = v.problem, v.change.slot
    where = f"变化在「{LABELS[q.slot(sid).type]}」这一处"
    rule = f"原来用「{m.name}」，它要求：" + "；".join(s.text for s in m.steps) if m and m.steps else RULES[q.slot(sid).type]
    change = explain(p, q, sid)
    if v.role == REASON:
        full = f"{change}。答案还是 {original.text()}，但「{step(m, v.axes.broken[0]).text}」不成立了，「{m.name}」不能照搬"
    elif v.role == DIFFER:
        full = f"{change}，答案从 {original.text()} 变成 {v.answer.text()}"
    else:
        full = f"{change}。答案还是 {original.text()}，「{m.name}」照样能用，这次结论本来就不该变"
    return [where, rule, full]


def api_grade(original: dict, variant: dict, answer: str = "", mastery: dict | None = None, choices: int = 0,
              assisted: bool = False, predict: str | None = None, reason: str | None = None,
              methods: list | None = None) -> dict:
    """判对错、反推漏看前提，再对这道题看得出的所有知识成分做联合更新。choices>0 是选择题（猜中率取 1/选项数）。

    predict 是提交前的预测：change（结论会变）、same（不变，答案就照原题）、unsure 或空（跳过）。
    同答异理题光答对数不算对，reason 还得指出原方法里不再成立的那一步（"none" 表示学生认为每步都还成立）。
    什么都没答就记跳过，不判对错。
    AI 帮助隔离（计划书 2.2 核心算法二）：assisted 表示用了提示或开着原解答，这次只记辅助事件，掌握度一律不动。
    """
    try:
        p, q = Problem.from_json(original), Problem.from_json(variant)
        sid, before = _changed(p, q), solve(p)
    except (ValueError, IllDefined, StopIteration) as e:  # 变式不是从这道原题改一处来的，或者原题算不出
        return {"ok": False, "error": f"变式和原题对不上（{e or type(e).__name__}），这道题先手动判"}
    written = answer.strip()
    given = parse_answer(written, q.kind) if written else before if predict == "same" else None
    d = diagnose(q, p, given)
    truth, probe = d.pop("truth"), d.pop("probe")
    m = primary(p, methods)
    ax = axes(q, before, truth, m)
    if given is None and not written:
        d.update(verdict="skipped", obs=None)
    elif ax.role == REASON and d["verdict"] == "correct" and reason not in ax.broken:
        d.update(verdict="reason", obs=bkt.OTHER)
    readings = {KC[q.slot(sid).type]: (), **probe.readings}  # 改动处的知识成分总要更新，哪怕没有可区分的错答
    before_m = {k: (mastery or {}).get(k, bkt.P0) for k in readings}
    after = before_m if assisted or d["obs"] is None else bkt.update(bkt.Probe(readings), before_m, d["obs"],
                                                         1 / choices if choices else bkt.GUESS)
    predicted = None if predict not in ("change", "same") else (predict == "change") == (ax.result == DIFFER)
    return {"ok": True, **d, "correct": d["verdict"] == "correct", "assisted": assisted, "truth": truth.to_json(),
            "verifier": VERIFIER, "solver": f"SymPy {sp.__version__}", "role": ax.role, "predicted": predicted,
            "reasonRight": None if reason is None or m is None else reason in ax.broken if ax.broken else reason == "none",
            "broken": [step(m, b).text for b in ax.broken] if m else [],
            "mastery": {k: round(v, 4) for k, v in after.items()},
            "mastered": sorted(k for k, v in after.items() if v >= bkt.MASTERED),
            "missed": [explain(p, q, s) if s == sid else label(q, s) for s in d["slots"]]}


def api_rule_template() -> dict:
    """规则模板：学生不用大模型时直接在这些条件和结论里挑。"""
    return {"ok": True, "atoms": rules.ATOMS, "claims": rules.CLAIMS}


def api_rule_request(words: str, model: str) -> dict:
    """学生的原话 → 大模型请求体，让它整理成 对象/条件/结论（钥匙只在调用方手里）。"""
    return {"ok": True, "body": llm.rule_request(words, model)}


def api_rule_result(content: str) -> dict:
    """整理结果先过 Schema；不合格就让学生在固定模板里自己选。整理出来的规则要学生点确认后才拿去找反例。"""
    try:
        r = llm.rule_result(content)
    except Exception as e:  # 模型回的是不可信文本
        return {"ok": False, "error": f"没整理出来（{str(e) or type(e).__name__}），请在模板里自己选条件和结论"}
    return {"ok": True, "rule": r, "text": rules.Rule.from_json(r).text()}


def api_rule(rule: dict, previous: list | None = None) -> dict:
    """一版规则：找最短反例、回归之前的反例、查条件是否被收窄成空集（v14 2.3 ②③④）。"""
    try:
        out = rules.check(rule, previous)
    except ValueError as e:
        return {"ok": False, "error": str(e)}
    if out["counterexample"]:
        out["counterexample"]["plot"] = _plot(out["counterexample"])
    return out


def _plot(e: dict, n: int = 64) -> list:
    """反例的小折线图：区间上等距取点，算不出或趋于无穷的点给 None（图上断开）。"""
    x = sp.Symbol("x")
    f = sp.lambdify(x, sp.sympify(e["f"], locals={"x": x}), "math")
    a, b = e["a"], e["b"]
    pts = []
    for i in range(n + 1):
        t = a + (b - a) * i / n
        try:
            v = float(f(t))
            pts.append([round(t, 4), round(v, 4) if abs(v) < 1e6 else None])
        except (ZeroDivisionError, ValueError, OverflowError, TypeError):
            pts.append([round(t, 4), None])
    return pts


def api_null(split: str = "group", model: str = "knn", csv: str | None = None, signal: float = 0.0, worlds: int = 100,
             select: str = "none", k: int = 0) -> dict:
    """平行零世界审计。没给 csv 就用内置的脑电式合成数据（signal 是真实效应量，0 表示没有）。select、k 见 null.audit。"""
    try:
        data = zero.load(csv) if csv else zero.demo(signal)
        return {**zero.audit(data, split, model, worlds, select=select, k=k), "source": "csv" if csv else "demo"}
    except zero.Refuse as e:  # 按设计拒跑：数据不满足组间置换的前提，说清楚为什么，不给不可信的数
        return {"ok": False, "refused": True, "error": str(e)}


def api_cdg(problem: dict, methods: list | None = None) -> dict:
    """前提敏感度排序：哪些是承重墙、哪个留作干扰项。训练模式「找承重墙」只亮这几块。"""
    try:
        p = Problem.from_json(problem)
        rows = sensitivity(p, methods)
    except (ValueError, IllDefined) as e:
        return {"ok": False, "error": str(e)}
    return {"ok": True, "premises": [{**r, "label": LABELS[p.slot(r["id"]).type]} for r in rows]}


def api_checkup(problem: dict, chain: list) -> dict:
    """AI 解答体检：等式链逐步核对，首个不成立的一步是条件相关还是方法错误，并给出每步依赖哪些前提。"""
    try:
        return audit(Problem.from_json(problem), [str(c) for c in chain])
    except (ValueError, IllDefined) as e:
        return {"ok": False, "error": str(e)}


def api_edits(problem: dict) -> dict:
    """「你来改一处」的菜单：每处前提能改成什么。"""
    try:
        return {"ok": True, "premises": menu(Problem.from_json(problem))}
    except (ValueError, IllDefined) as e:
        return {"ok": False, "error": str(e)}


def api_whatif(problem: dict, slot: str, value: object, predict: str | None = None, guess: str | None = None,
               chain: list | None = None, methods: list | None = None) -> dict:
    """学生改了一处、先预测：求解器给新答案、判预测，再说 AI 原解法哪一步不能照搬。"""
    try:
        return whatif(Problem.from_json(problem), slot, value, predict, guess, [str(c) for c in chain or []], methods)
    except (ValueError, IllDefined, StopIteration) as e:
        return {"ok": False, "error": str(e) or "这处前提找不到"}


CRITICAL_SECONDS = 6.0  # 临界扫描的总时间（手机上慢，到点就按已算到的点说，不卡住页面）


def api_critical(problem: dict) -> dict:
    """「你来改一处」里的临界变式：每个参数在网格上扫一遍，答案类别变化的位置两侧的取值作为候选改法。
    options 只给改法不给答案（学生先预测）；regions 是扫描看到的分段，判定之后再给学生看。"""
    try:
        p = Problem.from_json(problem)
        ids = [s.id for s in p.of("param")]
        rows = []
        for sid in ids:
            got = critical.scan(p, sid, budget=CRITICAL_SECONDS / len(ids))
            near = critical.critical_changes(p, sid, got)
            opts = [{"key": f"{sid}={c['value']}", "value": c["value"], "text": cond(p.with_value(sid, c["value"]), sid),
                     "critical": True} for c in near]
            if opts:
                rows.append({"id": sid, "options": opts, "edges": got["edges"], "regions": critical.describe(p, sid, got)})
    except (ValueError, IllDefined) as e:
        return {"ok": False, "error": str(e)}
    return {"ok": True, "premises": rows}


TRAP_NAMES = {"lhopital": "洛必达法则", "equivalent": "等价无穷小替换"}


def api_traps(problem: dict) -> dict:
    """方法前提核查（极限题）：洛必达的两条前提满不满足，各项换成等价无穷小会不会错。算不出的那项不列。"""
    try:
        r = traps.check(Problem.from_json(problem))
    except (ValueError, IllDefined) as e:
        return {"ok": False, "error": str(e)}
    items, tidy = [], lambda e: show(sp.sympify(e)).replace("*", "·")
    for k, v in r.items():
        ok = None if v is None else v.get("ok") if k == "lhopital" else (None if v.get("trap") is None else not v["trap"])
        if ok is not None:
            items.append({"method": TRAP_NAMES[k], "ok": ok, "why": v["why"],
                          "detail": f"f′/g′ = {tidy(v['ratio'])}" if k == "lhopital" else f"各项换完：{tidy(v['naive'])}"})
    return {"ok": True, "items": items}


CALLS = {"read": api_read, "llm_request": api_llm_request, "llm_result": api_llm_result,
         "see_request": api_see_request, "see_result": api_see_result, "generate": api_generate,
         "grade": api_grade, "rule_template": api_rule_template, "rule_request": api_rule_request,
         "rule_result": api_rule_result, "rule": api_rule,
         "null": api_null, "cdg": api_cdg, "checkup": api_checkup, "edits": api_edits, "whatif": api_whatif,
         "critical": api_critical, "traps": api_traps}


def call(name: str, args_json: str) -> str:
    """手机端和服务端只调这一个：call("generate", '{"problem": …}')。"""
    try:
        return json.dumps(CALLS[name](**json.loads(args_json)), ensure_ascii=False)
    except Exception as e:  # 引擎内部出错也要给手机一句人话，不能让页面卡住
        return json.dumps({"ok": False, "error": f"引擎出错（{type(e).__name__}），这道题先手动处理"}, ensure_ascii=False)
