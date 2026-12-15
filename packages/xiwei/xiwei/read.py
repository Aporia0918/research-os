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
    return text.translate(str.maketrans({"−": "-", "×": "*", "÷": "/", "（": "(", "）": ")"}))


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
            e = latex2sympy(raw)
        except Exception:
            return None
        if isinstance(e, sp.Integral) and len(e.limits[0]) == 3:
            bounds = [sp.sstr(v) for v in e.limits[0][1:]]
            e = e.function if bounds == [str(s.value) for s in (p.first("lower"), p.first("upper")) if s] else None
        elif isinstance(e, sp.Limit):
            e = e.args[0]
        return sp.sstr(e) if e is not None else None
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


def solution(text: str, p: Problem) -> list[str]:
    """AI 解答里最长的一条等式链（不含题目本身）→ 体检的步骤，最后一项须是一个数。只认极限和定积分；认不出返回 []，
    这道题就不做体检，照常出变式。"""
    if p.kind not in ("limit", "integral"):
        return []
    best: list[str] = []
    for sentence in re.split(r"[。；;\n，,]", _params(_tidy(text))[1]):
        if "=" not in sentence:
            continue
        pieces = chain(p, [q for raw in sentence.split("=") if (q := _piece(raw, p)) is not None])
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
