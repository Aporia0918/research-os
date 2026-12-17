"""规则读题：AI 回答里的 LaTeX（\\lim、\\int）和打字写法 → 题目结构。读不出就交给用户手改。

截图和自由描述要靠大模型按同一结构填（计划书 2.4.1），那一步在手机端，有钥匙才走；这里是没有钥匙时的兜底。
"""

from __future__ import annotations

import re

import sympy as sp

from .code import Unsafe, extract, given, run, template
from .problem import UNKNOWNS, Problem, Slot, to_expr
from .steps import chain

_PARAM = re.compile(r"(?:设|令|其中|已知)\s*((?:[A-Za-z]\s*=\s*[-+]?[\d./]+\s*[,，、和及]?\s*)+)")
_LIM = re.compile(r"lim\s*[({_]?\s*\{?\s*([a-zα-ω])\s*(?:→|->|\\to)\s*([^)}\s]+?)\s*\}?\s*[)}]?\s+(.+)", re.S)
_PAREN = r"\((?:[^()]|\([^()]*\))*\)"  # 上下限可以带括号，如 sqrt(ln(2))；下限里不能有 ^（∫_0^1 的 ^ 是分隔）
_INT = re.compile(rf"∫\s*(?:从\s*)?[_(]?\s*\{{?((?:[^\s^到→{{}}()，,]|{_PAREN})+)\}}?\s*(?:\^|到|→)\s*"
                  rf"\{{?((?:[^\s{{}}()，,]|{_PAREN})+)\}}?\s*\)?\s*[，,]?\s*"
                  r"(?:被积函数\s*)?(.+?)\s*d([a-zα-ω])\b")
_EXT = re.compile(r"(?<![A-Za-z])[A-Za-z]\(([a-zα-ω])\)\s*=\s*(.+?)\s*在\s*[\[［]\s*([^,，\]]+)\s*[,，]\s*([^\]］]+?)\s*[\]］]\s*"
                  r"上的?\s*(最大值|最小值)")
_EQ = re.compile(r"[-+]?\s*\d*\s*[xyzw](?:\s*[-+]\s*\d*\s*[xyzw])+\s*=\s*[-+]?\s*[\d./]+")
_LATEX = re.compile(r"\$\$(.+?)\$\$|\\\[(.+?)\\\]|\$(.+?)\$|\\\((.+?)\\\)", re.S)
_CLAIM = re.compile(r"\\boxed\{([^{}]+)\}|(?:答案|结果|极限|积分|最大值|最小值)(?:是|为|等于)[:：]?\s*\$?([^\s$，。,]+)")

# AI 解答里出现的方法 → 方法标签；算子声明会让哪些方法失效（计划书 2.4.5 的「方法失效」项）
METHODS = {"等价无穷小": "equivalent", "sinx~x": "equivalent", "洛必达": "lhopital", "L'Hôpital": "lhopital",
           "直接代入": "substitute", "代入": "substitute", "奇函数": "odd_symmetry", "对称": "odd_symmetry",
           "牛顿-莱布尼茨": "newton_leibniz", "原函数": "newton_leibniz", "驻点": "critical", "导数为零": "critical",
           "端点": "endpoint", "逆矩阵": "inverse", "克拉默": "cramer", "Cramer": "cramer", "消元": "elimination",
           "求和公式": "arith", "等差": "arith", "n(n+1)/2": "arith"}


def methods(text: str) -> list[str]:
    return sorted({tag for word, tag in METHODS.items() if word.lower() in text.lower()})


def _params(text: str) -> tuple[list[Slot], str]:
    m = _PARAM.search(text)
    if not m:
        return [], text
    pairs = re.findall(r"([A-Za-z])\s*=\s*([-+]?[\d./]+)", m.group(1))
    return [Slot(f"p{i}", "param", v, k) for i, (k, v) in enumerate(pairs, 1)], text.replace(m.group(0), " ")


def _slots(slots: list[Slot], params: list[Slot]) -> tuple[Slot, ...]:
    """统一编号 c1、c2…：先题目自身的前提，再参数。"""
    return tuple(Slot(f"c{i}", s.type, s.value, s.name) for i, s in enumerate([*slots, *params], 1))


def _point(raw: str) -> tuple[str, str]:
    """「0⁺」「0^{+}」「+∞」→（趋近点，方向）。方向是 "+"、"-" 或 ""。"""
    raw = raw.replace("∞", "oo").replace("⁺", "+").replace("⁻", "-")
    raw = re.sub(r"\^\{?([+-])\}?$|[{}\s]", r"\1", raw).removeprefix("+")  # 0^{+} 的 ^ 是方向记号，e^7 的 ^ 是乘方
    m = re.fullmatch(r"(.+?)([+-])", raw)
    return (m.group(1), m.group(2)) if m else (raw, "")


def _abs(f: str, var: str, wrapped: bool) -> list[Slot]:
    """绝对值前提：最外层一个（有没有都留槽，算子可以加上），式子里每个 |…| 各一个。"""
    inner = sorted({sp.sstr(a.args[0]) for a in to_expr(f, (var,)).atoms(sp.Abs)})
    return [Slot("", "abs", wrapped), *(Slot("", "abs", True, w) for w in inner)]


def _limit(f: str, var: str, at: str, side: str, wrapped: bool, params: list[Slot]) -> Problem:
    """极限的前提：趋近点、方向（趋近无穷时没有）、绝对值。"""
    finite = to_expr(at).is_finite is not False
    slots = [Slot("", "point", at), *([Slot("", "side", side)] if finite else []), *_abs(f, var, wrapped)]
    return Problem("limit", f, var, _slots(slots, params))


def _from_latex(tex: str, params: list[Slot]) -> Problem | None:
    from latex2sympy2_extended import latex2sympy  # Math-Verify 自带的 LaTeX 解析器

    side = re.search(r"\\to\s*[^}]*?\^\{?([+-])\}?", tex)
    tex = re.sub(r"\^([+-])(?![{\w])", r"^{\1}", tex)
    try:
        e = latex2sympy(tex)
    except Exception:
        return None
    if isinstance(e, sp.Limit):
        f, x, at, _ = e.args
        return _limit(sp.sstr(f.args[0] if isinstance(f, sp.Abs) else f), str(x), sp.sstr(at),
                      side.group(1) if side else "", isinstance(f, sp.Abs), params)
    if isinstance(e, sp.Integral) and len(e.limits[0]) == 3:
        x, a, b = e.limits[0]
        f, wrapped = (e.function.args[0], True) if isinstance(e.function, sp.Abs) else (e.function, False)
        return Problem("integral", sp.sstr(f), str(x),
                       _slots([Slot("", "lower", sp.sstr(a)), Slot("", "upper", sp.sstr(b)), *_abs(sp.sstr(f), str(x), wrapped)],
                              params))
    return None


def _plain_body(body: str) -> tuple[str, bool]:
    """去掉题面尾巴（句号、「的值」），认出外层绝对值 |…|。"""
    body = re.split(r"[。；;，\n=\u4e00-\u9fff]", body.strip())[0].strip().rstrip(".,")  # 式子里不会有汉字：到第一个汉字为止
    if whole := re.fullmatch(r"\|([^|]+)\|", body):
        return whole.group(1), True
    return re.sub(r"\|([^|]+)\|", r" Abs(\1) ", body).strip(), False  # 留空格，x|x| 才读成乘法


def _from_plain(text: str, params: list[Slot]) -> Problem | None:
    if m := _LIM.search(text):
        var, pt, body = m.groups()
        f, wrapped = _plain_body(body)
        return _limit(f, var, *_point(pt), wrapped, params)
    if m := _INT.search(text):
        lo, hi, body, var = m.groups()
        f, wrapped = _plain_body(body)
        return Problem("integral", f, var, _slots([Slot("", "lower", _point(lo)[0]), Slot("", "upper", _point(hi)[0]),
                                                   *_abs(f, var, wrapped)], params))
    if m := _EXT.search(text):
        var, body, a, b, which = m.groups()
        f, wrapped = _plain_body(body)
        return Problem("extremum", f, var, _slots([Slot("", "interval", [a.strip(), b.strip()]), *_abs(f, var, wrapped)],
                                                  params), ask="max" if which == "最大值" else "min")
    eqs = _EQ.findall(text.replace(" ", ""))
    if 2 <= len(eqs) <= len(UNKNOWNS):
        names = tuple(UNKNOWNS[: len(eqs)])
        lhs = [to_expr(e.split("=")[0], names) - to_expr(e.split("=")[1], names) for e in eqs]
        a, b = sp.linear_eq_to_matrix(lhs, [sp.Symbol(n, real=True) for n in names])
        entries = [Slot("", "entry", sp.sstr(a[i, j]), f"{i + 1},{j + 1}") for i in range(a.rows) for j in range(a.cols)]
        return Problem("linear_system", var="", slots=_slots(entries, []), ask="solve", rhs=tuple(sp.sstr(v) for v in b))
    return None


_SUB, _SUP = str.maketrans("₀₁₂₃₄₅₆₇₈₉", "0123456789"), str.maketrans("⁰¹²³⁴⁵⁶⁷⁸⁹", "0123456789")


def _tidy(text: str) -> str:
    """AI 应用复制出来的排版字符换回键盘写法：∫₀² → ∫_0^2，x² → x^2，− → -。"""
    text = re.sub(r"[₀-₉]+", lambda m: "_" + m[0].translate(_SUB), text)
    text = re.sub(r"[⁰¹²³⁴-⁹]+", lambda m: "^" + m[0].translate(_SUP), text)
    return text.translate(str.maketrans({"−": "-", "×": "*", "÷": "/", "（": "(", "）": ")", "·": "*", "⋅": "*"}))


_HAN = r"\u3000-\u303f\u4e00-\u9fff\uff01-\uff0f\uff1a-\uff20"  # 汉字和全角标点
_EDGE = re.compile(rf"^[{_HAN}\s:]+|[{_HAN}\s.]+$")


def _piece(raw: str, p: Problem) -> str | None:
    """等式链里的一项 → 被求式或数。另一个极限、换了上下限的积分认不出，返回 None。"""
    raw = _EDGE.sub("", raw).strip("$ ")
    if not raw:
        return None
    if "\\" in raw:
        from latex2sympy2_extended import latex2sympy

        try:
            e = latex2sympy(_latex_brackets(re.sub(r"\\frac\s*(\d)\s*(\d)", r"\\frac{\1}{\2}", raw)))  # \frac12
        except Exception:
            return None
        if isinstance(e, sp.Integral) and len(e.limits[0]) == 3:
            if _same_bounds(p, *e.limits[0][1:]) and str(e.limits[0][0]) == p.var:
                return sp.sstr(e.function)
            return sp.sstr(e)  # 换元、分部后的另一个积分：体检照字面单独算它的值
        if isinstance(e, sp.Limit):
            return sp.sstr(e.args[0]) if str(e.args[1]) == p.var else sp.sstr(e)
        if isinstance(e, sp.Mul) and (same := _scaled(e, p)) is not None:
            return same  # 2∫₀¹ f dx：系数带进被积函数，仍是同一个积分
        return sp.sstr(e)
    if (other := _foreign(raw, p)) is not None:
        return other
    if m := _LIM.search(raw):
        raw = m.group(3) if m.group(1) == p.var else ""
    elif raw.startswith("lim"):  # 链里后面几项常省掉 (x→…)
        raw = raw[3:]
    elif m := _INT.search(raw):
        lo, hi, raw, var = m.groups()
        bounds = [str(s.value) for s in (p.first("lower"), p.first("upper")) if s]
        if var != p.var or [_point(lo)[0], _point(hi)[0]] != bounds:
            return None
    f, wrapped = _plain_body(raw) if raw else ("", False)
    return (f"Abs({f})" if wrapped else f) or None


# ---- 难题解答里的三类步骤：系数提到积分号外、换元或分部后的另一个积分（另一个极限）、原函数代上下限 [F]_a^b ----
_BRACKET = re.compile(r"\[([^\[\]]+)\]\s*_\s*(\{[^{}]*\}|[^\s^{}]+)\s*\^\s*(\{[^{}]*\}|[^\s{}+*/=-]+)")
_TEX_BRACKET = re.compile(r"\\(?:left|[Bb]ig{1,2})\s*\[(.+?)\\(?:right|[Bb]ig{1,2})\s*\]"
                          r"\s*_\s*(\{[^{}]*\}|\S)\s*\^\s*(\{[^{}]*\}|\S)")


def _bracket_value(F: sp.Expr, a: sp.Expr, b: sp.Expr) -> sp.Expr:
    """原函数代上下限：F(b⁻) − F(a⁺)。端点是无穷或瑕点也照样取单侧极限。只有一个变量才算。"""
    syms = list(F.free_symbols)
    if len(syms) > 1:
        raise ValueError("原函数里不止一个变量")
    if not syms:
        return sp.Integer(0)
    v = syms[0]
    out = sp.limit(F, v, b, "-") - sp.limit(F, v, a, "+")
    if out.has(sp.Limit, sp.nan, sp.AccumBounds):
        raise ValueError("原函数在端点处没有确定的值")
    return out


def _latex_brackets(tex: str) -> str:
    from latex2sympy2_extended import latex2sympy

    def one(m: re.Match) -> str:
        F, a, b = latex2sympy(m.group(1)), *(latex2sympy(g.removeprefix("{").removesuffix("}")) for g in m.groups()[1:])
        return rf"\left({sp.latex(_bracket_value(F, a, b))}\right)"

    return _TEX_BRACKET.sub(one, tex)


def _scaled(e: sp.Mul, p: Problem) -> str | None:
    """c·∫ₐᵇ f dx（同一个积分，前面一个常数）→ c*f；c·lim f 同理。"""
    inner = [a for a in e.args if isinstance(a, (sp.Integral, sp.Limit))]
    if len(inner) != 1:
        return None
    a = inner[0]
    coef = e / a
    if coef.free_symbols:
        return None
    if isinstance(a, sp.Limit):
        return sp.sstr(coef * a.args[0]) if str(a.args[1]) == p.var else None
    if len(a.limits[0]) != 3 or str(a.limits[0][0]) != p.var:
        return None
    return sp.sstr(coef * a.function) if _same_bounds(p, *a.limits[0][1:]) else None


def _same_bounds(p: Problem, lo: object, hi: object) -> bool:
    """上下限和题目一样（按值比：π 和 pi、(-1) 和 -1 算同一个）。"""
    try:
        mine = [p.value(str(q.value)) for q in (p.first("lower"), p.first("upper"))]
        got = [to_expr(sp.sstr(v) if isinstance(v, sp.Basic) else str(v)) for v in (lo, hi)]
        return all(a == m or (a.is_finite and m.is_finite and sp.simplify(a - m) == 0) for a, m in zip(got, mine, strict=True))
    except Exception:
        return False


def _foreign(raw: str, p: Problem) -> str | None:
    """打字写法里的这三类项。整项就是同一个积分（同一个极限）、前后什么都没有的，交回原来的读法（返回 None）。"""
    has_int, has_br = "∫" in raw, bool(_BRACKET.search(raw))
    lim = _LIM.search(raw)
    if not has_int and not has_br:
        if lim and lim.group(1) != p.var:  # 换元后的另一个极限：lim(t→0+) …
            at, side = _point(lim.group(2))
            body = _plain_body(lim.group(3))[0]
            d = side or ("+-" if to_expr(at).is_finite is not False else "+")
            return f"Limit({body}, {lim.group(1)}, {at}, '{d}')" if body else None
        if lim and lim.start() > 0:  # 3·lim(x→0) …：系数提到极限外
            coef = raw[: lim.start()].strip(" ·*")
            body = _plain_body(lim.group(3))[0]
            return _coef_form(coef, body, p)
        return None
    try:
        s = _BRACKET.sub(lambda m: f"({sp.sstr(_bracket_value(*(_plain(g, p) for g in m.groups())))})", raw)
    except Exception:
        return ""  # 原函数在端点没有确定的值（[−cos x]₀^∞）：这一项跳过，后面的项接着核
    found = list(_INT.finditer(s))
    if len(found) == 1 and not has_br:
        m = found[0]
        lo, hi, body, var = m.groups()
        same_one = var == p.var and _same_bounds(p, _point(lo)[0], _point(hi)[0])
        prefix, suffix = s[: m.start()].strip(), s[m.end():].strip()
        if same_one and not suffix:
            return None if not prefix else _coef_form(prefix.strip(" ·*"), _plain_body(body)[0], p)
    out, last = [], 0
    for m in found:
        lo, hi, body, var = m.groups()
        out += [s[last: m.start()], f"Integral({_plain_body(body)[0]}, ({var}, {_point(lo)[0]}, {_point(hi)[0]}))"]
        last = m.end()
    expr = "".join([*out, s[last:]]).strip(" ·")
    try:
        e = to_expr(expr, p.names)
    except Exception:
        return None
    return expr if p.x not in e.free_symbols else None  # 积分号外面还剩自变量：这一项拼得不对，不认


def _plain(g: str, p: Problem) -> sp.Expr:
    """原函数或上下限的打字写法：外层花括号去掉，ln|w+2| 的绝对值认成 Abs，参数代成题里给的数。"""
    g = re.sub(r"\|([^|]+)\|", r"Abs(\1)", g.removeprefix("{").removesuffix("}"))
    return to_expr(g, p.names).subs(p.params)


def _coef_form(coef: str, body: str, p: Problem) -> str | None:
    if coef in ("-", "−"):
        coef = "-1"
    try:
        c = to_expr(coef, p.names)
    except Exception:
        return None
    return f"({coef})*({body})" if body and not (c.free_symbols - set(p.params)) and p.x not in c.free_symbols else None


def solution(text: str, p: Problem) -> list[str]:
    """AI 解答里最长的一条等式链（不含题目本身）→ 体检的步骤，最后一项须是一个数。只认极限和定积分；认不出返回 []，
    这道题就不做体检，照常出变式。"""
    if p.kind not in ("limit", "integral"):
        return []
    best: list[str] = []
    for sentence in re.split(r"[。；;\n，,：]", re.sub(r"\\[,;:!]", " ", _params(_tidy(text))[1])):  # \,dx 的逗号是空格
        if "=" not in sentence:
            continue
        pieces = chain(p, [q for raw in sentence.split("=") if (q := _piece(raw, p))])
        if len(pieces) > len(best):
            best = pieces
    return best


def _from_code(text: str) -> Problem | None:
    """程序题：取出代码，循环边界挖成前提槽。代码先在沙箱里跑通才算读出来。"""
    source = extract(text)
    found = source and template(given(source, text))
    if not found:
        return None
    expr, var, slots = found
    p = Problem("loop", expr, var, tuple(Slot(f"c{i}", t, v) for i, (t, v) in enumerate(slots, 1)))
    run(p.source())
    return p


def read(text: str) -> tuple[Problem, str | None]:
    """返回（题目结构，AI 给的答案原文或 None）。认不出抛 ValueError。"""
    try:
        code = _from_code(text)
    except (SyntaxError, Unsafe):
        code = None
    if code:
        claims = re.findall(r"(?:输出|结果|答案)(?:是|为|等于)[:：]?\s*`?(-?[\d.]+)", text)
        return code, (claims[-1] if claims else None)
    text = _tidy(text)
    params, rest = _params(text)
    blocks = [next(g for g in m.groups() if g) for m in _LATEX.finditer(rest)]
    p = next((q for b in blocks if ("\\lim" in b or "\\int" in b) and (q := _from_latex(b, params))), None)
    try:
        p = p or _from_plain(re.sub(r"\\[()\[\]]|\$", " ", rest), params)
        p = p and Problem.from_json(p.to_json())
    except (ValueError, SyntaxError, TypeError, sp.SympifyError):
        p = None
    if p is None:
        raise ValueError("认不出题目，请按「求极限 lim(x→0) sin(x)/x」这样的写法改一下")
    claims = [c for m in _CLAIM.finditer(text) for c in m.groups() if c]
    return p, (claims[-1] if claims else None)
