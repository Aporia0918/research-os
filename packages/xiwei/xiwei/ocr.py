"""截图读题的容错纠偏（计划书 2.2 难点二）。

第一级：把 OCR 常见的错字按确定的规则改回来（|x| 认成 1x1、x→0⁺ 的加号认成 t 或「十」、括号丢了半边……），
每一处改动都记下来给学生看。第二级：改完交给读题（规则读题，或有钥匙时大模型按 Schema 读）。
第三级：还是读不出就不硬出题，把纠偏后的文字和改了什么一起交给学生手改。
"""

from __future__ import annotations

import ast
import difflib
import re

import sympy as sp

# (规则, 替换, 给学生看的说明)。顺序有讲究：先统一写法，再修绝对值，最后补括号。
_FIXES: tuple[tuple[re.Pattern[str], str, str], ...] = (
    (re.compile(r"\\left\s*\||\\right\s*\||\\[lr]vert|\\mid"), "|", "LaTeX 绝对值写法统一成 |"),
    (re.compile(r"[（]"), "(", "全角括号改成半角"),
    (re.compile(r"[）]"), ")", "全角括号改成半角"),
    (re.compile(r"[，]"), ",", "全角逗号改成半角"),
    (re.compile(r"[×·]"), "*", "乘号统一成 *"),
    (re.compile(r"^[|丨]\s*(?=[\u4e00-\u9fff$])", re.M), "", "行首多出来的竖线删掉"),
    (re.compile(r"板限"), "极限", "「极」被认成「板」"),
    (re.compile(r"(?<![a-zA-Z])(?!lim)(?:[1lI|][il1|]m|l[il1]rm|l?inm|lirn)(?=\s*[(_]|\s+[a-z]→)"), "lim", "lim 认错"),
    (re.compile(r"(?<=极限)\s*(?:im|irm|imn|rm)(?=\s*\()"), " lim", "lim 认错"),
    (re.compile(r"[一—–]\s*>|->"), "→", "箭头统一成 →"),
    (re.compile(r"(?<=lim\()\s*([a-zA-Z])\s*(?:」|[-一—])\s*"), r"\1→", "极限里的箭头被认成减号"),
    (re.compile(r"(?<=→)\s*(-?[\d.]+|oo|∞)\s*(?:t|十|\+)(?=[\s)])"), r"\1+", "右极限的加号被认成 t 或「十」"),
    (re.compile(r"(?<=→)\s*(-?[\d.]+)\s*[一—](?=[\s)])"), r"\1-", "左极限的减号被认成「一」"),
    (re.compile(r"(lim\([^()]*\))(?=[^\s(])"), r"\1 ", "lim(…) 和后面的式子之间补个空格"),
    (re.compile(r"(?<=→)\s*(-?)\s*(?:8|c8|co|o8|0o|o|O)(?=\s*[+-]?\))|(?<=→)\s*(-)\s*0(?=\s*\))"),
     lambda m: (m.group(1) or m.group(2) or "") + "∞",
     "趋近的 ∞ 多半被认成了 8 或 o，已改成 ∞，请核对"),
    (re.compile(r"(?<=从)\s*(-?)\s*(?:8|c8|co|o8|0o|oo|o)(?=\s*到)|(?<=到)\s*[。.]?\s*(-?)\s*(?:8|c8|co|o8|0o|oo|o)(?=\s*[,，;；])"),
     lambda m: (m.group(1) or m.group(2) or "") + "∞", "积分上下限的 ∞ 多半被认成了 8 或 o，已改成 ∞，请核对"),
    (re.compile(r"(?<=从)\s*O(?=\s*到)"), "0", "下限 0 被认成字母 O"),
    (re.compile(r"(?<![A-Za-z])In(?=\s*\()"), "ln", "ln 的 l 被认成大写 I"),
    (re.compile(r"(?<![\w.|])[1lI]([a-z](?:\s*[-+]\s*\d+)?)[1lI](?![\w|])"), r"|\1|", "绝对值竖线被认成 1、l 或 I"),
    (re.compile(r"(?<![\w|])\|([a-z])(?=\s*/)"), r"|\1|", "绝对值少了右边那条竖线"),
    (re.compile(r"^[「『【了」J\[]\s*(?=从)", re.M), "∫ ", "积分号被认成「、「了」、J 或 ["),
    (re.compile(r"[被彼][积枳]{1,2}[函国医困]?[数教數]"), "被积函数", "「被积函数」有字认错"),
    (re.compile(r"(?<=从)\s*-\s*(?=到)"), "-∞", "积分上下限的 ∞ 多半被认成了 8 或 o，已改成 ∞，请核对"),
    (re.compile(r"(?<=\s)d[kK«](?=\s*$)", re.M), "dx", "dx 认错"),
    (re.compile(r"(?<=[a-z)])A(?=\d)"), "^", "乘方号 ^ 被认成 A"),
    (re.compile(r"(?<=[{^_])pi(?=})"), r"\\pi", "LaTeX 的 \\pi 丢了反斜杠"),
    (re.compile(r"(?<=求)\s*(?:f?x\)|«\)|f«\)|fx\)|f\))\s*=\s*"), " f(x) = ", "f(x) 的括号或 f 丢了"),
    (re.compile(r"(?<=[\d.])\s*}(?=\s*上)"), "]", "区间右括号被认成 }"),
    (re.compile(r"在\s*\[?\s*(-?[\d.]+\s*,\s*-?[\d.]+)\s*\]?\s*(?=上)"), r"在 [\1] ", "区间的方括号没认出来，已补上"),
    (re.compile(r"[最量嚴]{1,2}([大小])[值信]"), r"最\1值", "「最大值」「最小值」有字认错"),
)
_HEAD = re.compile(r"^(\s*求)\s*([^=\n在]{0,5}?)\s*=\s*([^\n]*?)(?=\s*在)", re.M)
_NAMES = re.compile(r"sin|cos|tan|sec|csc|cot|ln|log|sqrt|exp|e(?=\^)|pi")


def _head(text: str) -> tuple[str, bool]:
    """「求 f(x) =」的函数名认坏了（求= / 求(x) = / 求fK=）：按式子里唯一的字母补成 f(字母)。"""
    def fix(m: re.Match) -> str:
        if re.fullmatch(r"[A-Za-z]\s*\(\s*[a-z]\s*\)", m.group(2)):
            return m.group(0)
        letters = set(re.findall(r"[a-z]", _NAMES.sub(" ", m.group(3))))
        return f"{m.group(1)} f({letters.pop()}) = {m.group(3)}" if len(letters) == 1 else m.group(0)
    new = _HEAD.sub(fix, text)
    return new, new != text


def _balance(line: str) -> tuple[str, bool]:
    """一行里的圆括号配平：少右括号就补在行尾，多出来的右括号删掉。"""
    out, depth, fixed = [], 0, False
    for ch in line:
        if ch == ")" and depth == 0:
            fixed = True
            continue
        depth += {"(": 1, ")": -1}.get(ch, 0)
        out.append(ch)
    return "".join(out) + ")" * depth, fixed or depth > 0


def _lim_lines(text: str) -> tuple[str, bool]:
    """lim 和它下面的 x→0 被拆成两行时并回一行：「lim\\nx→0+ f」→「lim(x→0+) f」。"""
    new = re.sub(r"\blim\s*\n\s*([a-z])\s*→\s*(\S+)\s*\n?\s*", r"lim(\1→\2) ", text)
    return new, new != text


_UPPER = re.compile(r"(?<![A-Za-z\\])([XYZK])(?![A-Za-z])")


def _case(text: str) -> tuple[str, bool]:
    """公式里单独的大写 X、Y、Z 多半是小写认错，K 多半是 x：题里已经用了对应的小写字母时才改。"""
    def lower(m: re.Match[str]) -> str:
        small = {"K": "x"}.get(m.group(1), m.group(1).lower())
        return small if small in text else m.group(1)

    new = _UPPER.sub(lower, text)
    return new, new != text


_DOTTED_I = str.maketrans("ịįİıìíï", "iiiiiii")
_LOOP = re.compile(r"^\s*(?:for|while)\b.*:\s*$")
_PROSE = re.compile(r"[\u4e00-\u9fff“”]|```|python\s*$")  # 题面文字、代码块标记：代码段到这里为止
_KEYWORDS = {w.lower(): w for w in ("True", "False", "None")}  # 大小写认混时统一成这个写法，不是统一成小写
_CODE_ASK = ("变量名大小写不一致，已统一，请核对",
             "变量 j 没赋过值，多半是 i 认错，已改成 i，请核对", "缩进错位，已按循环重新排过，请核对")


def _code(text: str) -> tuple[str, list[str]]:
    """截图里的 Python 循环：带点的 i、+= 认成 t=、同一变量大小写不一、缩进错位。只动循环所在的那段代码。"""
    lines = text.split("\n")
    head = next((k for k, ln in enumerate(lines) if _LOOP.match(ln.translate(_DOTTED_I))), None)
    if head is None:
        return text, []
    a, b = head, head
    while a > 0 and not _PROSE.search(lines[a - 1]):
        a -= 1
    while b + 1 < len(lines) and not _PROSE.search(lines[b + 1]):
        b += 1
    old = lines[a:b + 1]
    code, fixes = [ln.translate(_DOTTED_I) for ln in old], []
    if code != old:
        fixes.append("循环变量 i 被认成了带点的字母")
    plus = [re.sub(r"^(\s*[A-Za-z_]\w*)\s+t\s*=", r"\1 +=", ln) for ln in code]
    if plus != code:
        code, fixes = plus, [*fixes, "+= 的加号被认成 t"]
    names: dict[str, set[str]] = {}
    for w in re.findall(r"\b[A-Za-z_]\w*\b", "\n".join(ln.split("#")[0] for ln in code)):  # 注释里的大写不算
        names.setdefault(w.lower(), set()).add(w)
    for low, forms in names.items():
        if len(forms) > 1:  # S 和 s、Count 和 COunt、Print 和 print：截图里大小写最容易认混；关键字按 Python 的写法
            code = [re.sub(rf"\b(?:{'|'.join(forms)})\b", _KEYWORDS.get(low, low), ln) for ln in code]
            fixes.append(_CODE_ASK[0])
    src = "\n".join(code)
    try:
        ast.parse(src)
    except SyntaxError:  # 循环前几行顶格，循环头顶格，后面的行整体左移循环头原来的缩进
        h, shift = head - a, len(code[head - a]) - len(code[head - a].lstrip())
        moved = [ln.lstrip() for ln in code[:h + 1]] + [ln[min(shift, len(ln) - len(ln.lstrip())):] for ln in code[h + 1:]]
        try:
            ast.parse("\n".join(moved))
            code, fixes = moved, [*fixes, _CODE_ASK[2]]
        except SyntaxError:
            pass
    try:
        tree = ast.parse("\n".join(code))
        stored = {n.id for n in ast.walk(tree) if isinstance(n, ast.Name) and isinstance(n.ctx, ast.Store)}
        loaded = {n.id for n in ast.walk(tree) if isinstance(n, ast.Name) and isinstance(n.ctx, ast.Load)}
        if "i" in stored and "j" in loaded - stored:
            code = [re.sub(r"\bj\b", "i", ln) for ln in code]
            fixes.append(_CODE_ASK[1])
    except SyntaxError:
        pass
    return "\n".join([*lines[:a], *code, *lines[b + 1:]]), fixes


def clean(text: str) -> dict:
    """返回纠偏后的文字和逐条改动说明。没改动时 fixes 为空，原样交给读题。"""
    text, fixes = _code(text)
    text, lower = _case(text)
    if lower:
        fixes.append("变量的大写 X、Y、Z 改回小写")
    text, merged = _lim_lines(text)
    if merged:
        fixes.append("lim 和下面的趋近写法被拆成两行，已并回一行")
    text, head = _head(text)
    if head:
        fixes.append(_HEAD_FIX)
    doubts: list[dict] = []
    for pattern, repl, why in _FIXES:
        text, n = pattern.subn(lambda m, r=repl, w=why: _swap(m, r, w, doubts), text)
        if n and why not in fixes:
            fixes.append(why)
    lines = []
    for line in text.split("\n"):
        line, fixed = _balance(line)
        if fixed and "括号不配对，已补齐" not in fixes:
            fixes.append("括号不配对，已补齐")
        lines.append(line)
    text = "\n".join(lines).strip()
    return {"ok": True, "text": text, "fixes": fixes, "doubts": [d for d in doubts if d["text"] in text]}


# 这几种改动改的是式子的意思（不只是写法），改完还要学生对着原图点一下：改后的写法和原来认出的写法都列出来让他挑。
_ASK = {"右极限的加号被认成 t 或「十」", "左极限的减号被认成「一」", "趋近的 ∞ 多半被认成了 8 或 o，已改成 ∞，请核对",
        "积分上下限的 ∞ 多半被认成了 8 或 o，已改成 ∞，请核对", "下限 0 被认成字母 O", "绝对值竖线被认成 1、l 或 I",
        "绝对值少了右边那条竖线", "乘方号 ^ 被认成 A"}


def _swap(m: re.Match[str], repl, why: str, doubts: list[dict]) -> str:
    new = repl(m) if callable(repl) else m.expand(repl)
    if why in _ASK and new.strip() != m.group(0).strip():
        doubts.append({"text": new.strip(), "options": [new.strip(), m.group(0).strip()], "why": why.removesuffix("，请核对")})
    return new


_HEAD_FIX = "函数名 f(x) 没认全，已按式子里的字母补上"

# 识别文字里这些写法多半是认错了，但规则判断不了原图到底是什么，只能请学生核对。(规则, 说明)
# 每一条都来自截图读错的实例，只用调参用的那批题的截图，留出的新题不看。
_INF = r"(?:8|o|O|co|o8|0o)"
_PLAIN = "从到在上被积函数求极限的最大小值解方程组和是为输出结果答案等于这道题"  # 题面本来就有的字
_APPROACH = re.compile(r"m\s*\([^\W\d_]\s*(?:→|[-一—]+)[^()]*\)")  # lim(x→0+) 这一段：里面的 + - 是左右极限，不算可疑
_SUSPECTS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\(\s*\)|[*/^]\s*\)|[-+]\s*\)|\(\s*[+*/^]|\[\s*[,.]"), "括号里少了东西，可能有字没认出来"),
    (re.compile(r"(?<=[到从\[,(])\s*(?:[TLM元]|n(?=\s*/))\s*(?=[/,\]到上)x])|\b[Tn]\s*/\s*[a-z\d]|[到从\[,(]\s*/\s*\d|\d\s*[元司可]|\(\s*r\s*/|\bT\d"),
     "π 可能没认出来（读成了 T、n 或丢了）"),
    (re.compile(r"(?<![A-Za-z])[a-z]\d|e'\s*\(|[a-z]\s*\*\s*\d|[a-z)]A\d"), "字母后面紧跟数字，可能丢了 ^ 或减号"),
    (re.compile(r"\^\d+(?!d[a-zθ]\b|sin|cos|tan|sec|csc|cot|ln|log|sqrt|e\^)[a-zA-Z]|(?<![A-Za-z])([a-z])\1(?![A-Za-z])"),
     "两项挨在一起，中间的加号或减号可能丢了"),
    (re.compile(r"[+\-]\s*\d*2\s*="), "方程里的 z 可能被认成了 2"),
    (re.compile(rf"(?<=[(\[,^/\d])\s*(?![{_PLAIN}])[\u4e00-\u9fff]\s*(?=[)\]^/上x]|\d)"),
     "式子里混进了汉字，原图这里多半是 π、x 或别的符号"),
    (re.compile(r"[«»§¥!、]|[/*+\-]\s*[A-Z]\("), "出现了题目里不该有的符号"),
    (re.compile(r"(?<!si)(?<!ta)(?<![lIm])n\s*\("), "ln 可能少认了 l"),
    (re.compile(r"\sd\s*$", re.M), "dx 只剩一个 d，积分变量没认出来"),
    (re.compile(r"在\s*-?[\d.]+\s*,|,\s*-?[\d.]+\s*上"), "区间的方括号没认出来，端点前的负号可能也丢了"),
    (re.compile(r"(?<!\^)\(\s*[-+]\s*\d+\s*\)"), "括号里只剩一个带符号的数，可能丢了字母"),
    (re.compile(r"\)\s*\d"), "右括号后面直接跟数字，中间的加减号可能丢了"),
    (re.compile(r"^\s*[「『【了」J\[|]\s*从\s*[1-9]", re.M), "积分号没认出来时，紧跟着的下限负号也常被漏掉，请核对下限"),
    (re.compile(r"\|\s*-?\d+\s*\|"), "绝对值里只剩数字，可能丢了字母"),
    (re.compile(r"(?<![a-z])[a-z]\(\s*\d"), "字母后面直接跟括号里的数，可能丢了 ^"),
    (re.compile(r"\(e\)|\sde\s*$", re.M), "θ 可能被认成了 e"),
    (re.compile(r"\(\s*\d+\s*[-+]\s*\d+\s*\)"), "括号里两个数相加减，可能有字母被认成了数字"),
    (re.compile(r"(?<![\d.])1(?=\s*(?:sin|cos|tan|ln|sqrt|e\^)\s*\()"), "函数前面的 1 可能是绝对值竖线"),
    (re.compile(r"\^\s*\(\s*\d+\s*\)"), "指数的括号里只有一个正数，负号可能丢了"),
)
_INFINITY = re.compile(rf"(?:→|m\s*\(\s*[^\W\d_]\s*」?\s*[-一—]+)\s*-?\s*{_INF}\s*[+-]?\s*\)"
                       rf"|从\s*-?\s*(?!O){_INF}\s*到|到\s*[。.]?\s*-?\s*{_INF}\s*[,;，；]"
                       r"|(?:→\s*-|[-一—]{2})\s*[03]\s*\)")  # 趋近 -∞ 也常被认成 -0、-3


def suspects(raw: str, fixes: list[str], problem: object = None) -> list[str]:
    """要学生对照原图核对的地方。raw 是识别出的原始文字，fixes 是纠偏时改了什么，problem 是读出的题（没读出为 None）。"""
    out = ["趋近点或积分上下限读成了 8、o 或 -3，原图可能是 ∞"] if _INFINITY.search(raw) else []
    code = problem is not None and problem.kind == "loop"
    if not code:
        body = _APPROACH.sub(" ", raw)
        out += [why for pattern, why in _SUSPECTS if pattern.search(body)]
        if "%" in body or ("{" in body and "\\" not in body):
            out.append("出现了题目里不该有的符号")
    if _HEAD_FIX in fixes:
        out.append(_HEAD_FIX + "，请核对")
    out += [f for f in fixes if f in _CODE_ASK]
    if "括号不配对，已补齐" in fixes or raw.count("|") % 2:
        out.append("括号或绝对值竖线不配对，自动补的位置不一定对")
    if problem is not None:
        out += _structure(problem, raw)
    return list(dict.fromkeys(out))


def _structure(p, raw: str) -> list[str]:
    """读出来的题本身有破绽：式子里没有自变量、多出别的字母；积分下限、最值区间左端不比右端小（多半丢了负号）；
    趋近点只隔一道横线、直接代入就能算，原图多半是 -a 或 ∞。"""
    out = []
    if p.kind in ("limit", "integral", "extremum"):
        f = p.function()
        constant = p.kind != "extremum" and re.fullmatch(r"-?[\d.]+", p.expr.strip())  # 常数被积函数可以有
        if p.x not in f.free_symbols and not constant:
            out.append(f"式子里没有变量 {p.var}，可能把字母认成了数字")
        extra = sorted(str(s) for s in f.free_symbols - {p.x}) + (["i"] if f.has(sp.I) else [])
        if extra:
            out.append(f"式子里多出了字母 {'、'.join(extra)}，可能是函数名（sqrt、ln 这类）认错了")
    if p.kind == "limit" and _DASH.search(raw):
        out += _sign_or_infinity(p)
    if p.kind == "integral" and p.first("lower"):  # 倒着写的积分少见，截图里多半是下限丢了负号
        try:
            a, b = (p.value(str(p.first(k).value)) for k in ("lower", "upper"))
            if a.is_comparable and b.is_comparable and a >= b:
                out.append("积分下限不比上限小，可能下限丢了负号")
        except (ValueError, TypeError):
            pass
    if p.kind == "extremum" and p.first("interval"):  # 最值的区间不会左大右小（积分上下限可以倒过来写，不查）
        try:
            a, b = (p.value(str(v)) for v in p.first("interval").value)
            if a.is_comparable and b.is_comparable and a >= b:
                out.append("区间左端点不比右端点小，可能丢了负号")
        except (ValueError, TypeError):
            out.append("区间端点读不懂，可能有字没认出来")
    return out


_DASH = re.compile(r"m\s*\(\s*[^\W\d_]\s*[-一—]\s*[1-9][\d.]*\s*\)")  # lim(x-3)：箭头和负号、∞ 挤在一道横线里


def _sign_or_infinity(p) -> list[str]:
    """读出的趋近点 a 直接代入就能算，可如果原图是 -a（负号和箭头连成一道横线）或 ∞（∞ 常被认成 3）就成了真正的极限题。"""
    a, side = p.approach()
    if side or not a.is_number or a == 0:
        return []
    f, x = p.function(), p.x

    def plain(at) -> bool:
        try:
            v = f.subs(x, at)
        except (TypeError, ValueError, ZeroDivisionError):
            return False
        return bool(v.is_finite) and v.is_real is not False

    if plain(a) and (a == 3 or not plain(-a)):
        return [f"趋近点读成了 {a}，代进去直接能算；原图可能是 -{a}{' 或 ∞' if a == 3 else ''}（负号、∞ 和箭头容易认混）"]
    return []


_TOKEN = re.compile(r"\d+(?:\.\d+)?|[A-Za-z]+|∞|[^\s\u4e00-\u9fff]")
_LIM = re.compile(r"[1lI|]?[il1|]+r?[mn]+")  # lim、im、Iim、limn、irm……都当 lim
_QUIET = set("()[]{}|,.")  # 只差括号、逗号：读题时会补齐，不算两遍读得不一样


def differ_at(a: str, b: str) -> dict | None:
    """两遍识别逐字比，第一处实质不同（空白、括号、逗号不算）：在 a 里的位置，加上两遍各自读成什么，给学生二选一。"""
    word = re.compile(r"[\w.∞]")
    for op, i1, i2, j1, j2 in difflib.SequenceMatcher(a=a, b=b, autojunk=False).get_opcodes():
        if op == "equal" or not (set(a[i1:i2]) | set(b[j1:j2])) - set(" \n()[]{},") or op == "delete":
            continue
        while i1 > 0 and j1 > 0 and word.match(a[i1 - 1]) and a[i1 - 1] == b[j1 - 1]:
            i1, j1 = i1 - 1, j1 - 1
        while i2 < len(a) and j2 < len(b) and word.match(a[i2]) and a[i2] == b[j2]:
            i2, j2 = i2 + 1, j2 + 1
        if a[i1:i2].strip():
            return {"text": a[i1:i2], "at": i1, "options": [a[i1:i2], b[j1:j2] or "（空）"], "why": "两遍识别这里读得不一样"}
    return None


def disagree(a: str, b: str) -> str | None:
    """同一张图两遍识别（纠偏后）在式子上的第一处实质不同，返回一句话；括号逗号不看，只差 lim 的写法、箭头和横线的也不算。"""
    def tokens(s: str) -> list[str]:
        return ["lim" if _LIM.fullmatch(t.lower()) else t.lower() for t in _TOKEN.findall(s) if t not in _QUIET]

    ta, tb = tokens(a), tokens(b)
    ops = [o for o in difflib.SequenceMatcher(a=ta, b=tb, autojunk=False).get_opcodes()
           if o[0] != "equal" and not set(ta[o[1]:o[2]]) | set(tb[o[3]:o[4]]) <= {"→", "-"}]
    if not ops or all(op == "delete" for op, *_ in ops):  # 另一遍只是少认了几处（截断、漏字），不算矛盾
        return None
    _, i1, i2, j1, j2 = ops[0]
    near = lambda t, i, j: "".join(t[max(0, i - 2):j + 2])  # noqa: E731
    return f"同一张图认了两遍，这里不一样：「{near(ta, i1, i2)}」和「{near(tb, j1, j2)}」，请对照原图"
