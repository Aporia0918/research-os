"""截图读题的容错纠偏（计划书 2.2 难点二）。

第一级：把 OCR 常见的错字按确定的规则改回来（|x| 认成 1x1、x→0⁺ 的加号认成 t 或「十」、括号丢了半边……），
每一处改动都记下来给学生看。第二级：改完交给读题（规则读题，或有钥匙时大模型按 Schema 读）。
第三级：还是读不出就不硬出题，把纠偏后的文字和改了什么一起交给学生手改。
"""

from __future__ import annotations

import re

# (规则, 替换, 给学生看的说明)。顺序有讲究：先统一写法，再修绝对值，最后补括号。
_FIXES: tuple[tuple[re.Pattern[str], str, str], ...] = (
    (re.compile(r"\\left\s*\||\\right\s*\||\\[lr]vert|\\mid"), "|", "LaTeX 绝对值写法统一成 |"),
    (re.compile(r"[（]"), "(", "全角括号改成半角"),
    (re.compile(r"[）]"), ")", "全角括号改成半角"),
    (re.compile(r"[×·]"), "*", "乘号统一成 *"),
    (re.compile(r"[一—–]\s*>|->"), "→", "箭头统一成 →"),
    (re.compile(r"(?<=→)\s*(-?[\d.]+|oo|∞)\s*(?:t|十|\+)(?=[\s)])"), r"\1+", "右极限的加号被认成 t 或「十」"),
    (re.compile(r"(?<=→)\s*(-?[\d.]+)\s*[一—](?=[\s)])"), r"\1-", "左极限的减号被认成「一」"),
    (re.compile(r"(?<![\w.|])[1lI]([a-z](?:\s*[-+]\s*\d+)?)[1lI](?![\w|])"), r"|\1|", "绝对值竖线被认成 1、l 或 I"),
    (re.compile(r"(?<![a-zA-Z])1im(?=\s*[(_]|\s+[a-z]→)"), "lim", "lim 的 l 被认成 1"),
)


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


def clean(text: str) -> dict:
    """返回纠偏后的文字和逐条改动说明。没改动时 fixes 为空，原样交给读题。"""
    fixes: list[str] = []
    text, merged = _lim_lines(text)
    if merged:
        fixes.append("lim 和下面的趋近写法被拆成两行，已并回一行")
    for pattern, repl, why in _FIXES:
        text, n = pattern.subn(repl, text)
        if n and why not in fixes:
            fixes.append(why)
    lines = []
    for line in text.split("\n"):
        line, fixed = _balance(line)
        if fixed and "括号不配对，已补齐" not in fixes:
            fixes.append("括号不配对，已补齐")
        lines.append(line)
    return {"ok": True, "text": "\n".join(lines).strip(), "fixes": fixes}
