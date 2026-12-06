"""程序线（计划书 2.3 第六类算子）：Python 循环边界。

题目是一段代码模板，循环的起点、终点和比较符挖成前提槽（⟨c1⟩ 这样的占位符），其余代码一字不动。
答案只由受限沙箱实际运行得到：只放行少数语法和内置函数，每走一步循环计一次数，超过上限按不良定义处理。
"""

from __future__ import annotations

import ast
import re

STEPS = 100_000
FUNCS = {"range": range, "len": len, "abs": abs, "min": min, "max": max, "sum": sum}
_NODES = (ast.Module, ast.Assign, ast.AugAssign, ast.For, ast.While, ast.If, ast.Expr, ast.Call, ast.Name, ast.Constant,
          ast.BinOp, ast.UnaryOp, ast.Compare, ast.BoolOp, ast.Break, ast.Continue, ast.Pass, ast.Load, ast.Store,
          ast.operator, ast.unaryop, ast.cmpop, ast.boolop)
MARK = re.compile(r"⟨(c\d+)⟩")
FLIP = {"<": "<=", "<=": "<", ">": ">=", ">=": ">"}


class Unsafe(ValueError):
    """代码里有沙箱不放行的东西，或者跑不完、没有输出。"""


def fill(template: str, values: dict[str, object]) -> str:
    return MARK.sub(lambda m: str(values[m.group(1)]), template)


def _check(tree: ast.AST) -> None:
    for n in ast.walk(tree):
        if not isinstance(n, _NODES):
            raise Unsafe(f"沙箱不支持 {type(n).__name__}")
        if isinstance(n, ast.Call) and not (isinstance(n.func, ast.Name) and n.func.id in (*FUNCS, "print")):
            raise Unsafe("只能调用 range、len、abs、min、max、sum 和 print")
        if isinstance(n, ast.Name) and n.id.startswith("_"):
            raise Unsafe("变量名不能以下划线开头")


class _Tick(ast.NodeTransformer):
    """每个循环体开头插一句 _tick()：数步数，超过上限就停。"""

    def _loop(self, n: ast.For | ast.While) -> ast.AST:
        self.generic_visit(n)
        n.body.insert(0, ast.Expr(ast.Call(ast.Name("_tick", ast.Load()), [], [])))
        return n

    visit_For = visit_While = _loop


BITS = 64_000  # 一个整数最多这么多位（约两万位十进制）：大数乘方、移位在 C 层算，步数计数管不到
_BIG = (ast.Pow, ast.LShift, ast.Mult)


def _op(kind: str, a: object, b: object) -> object:
    if kind == "Pow" and isinstance(a, int) and isinstance(b, int) and b > 0 and abs(a) > 1 and b * abs(a).bit_length() > BITS:
        raise Unsafe("乘方结果太大")
    if kind == "LShift" and isinstance(b, int) and b > BITS:
        raise Unsafe("移位结果太大")
    text, times = (a, b) if isinstance(a, str) else (b, a)
    if kind == "Mult" and isinstance(text, str) and isinstance(times, int) and len(text) * times > STEPS:
        raise Unsafe("字符串太长")
    out = {"Pow": lambda: a ** b, "LShift": lambda: a << b, "Mult": lambda: a * b}[kind]()
    if isinstance(out, int) and out.bit_length() > BITS:  # 乘法一步步滚大（x = x * x 套循环）也拦得住
        raise Unsafe("数太大")
    return out


def _sized(f):
    """sum、min、max 在 C 层一口气跑完整个 range：range 太长直接按跑不完处理。"""
    def g(*args):
        if any(isinstance(a, range) and len(a) > STEPS for a in args):
            raise Unsafe(f"循环超过 {STEPS} 步还没结束")
        return f(*args)
    return g


_SAFE = {**FUNCS, **{k: _sized(FUNCS[k]) for k in ("sum", "min", "max")}, "_op": _op}


class _Guard(ast.NodeTransformer):
    """a ** b、a << b、a * b 改成 _op(…)：先估结果有多大，太大就停。"""

    def visit_BinOp(self, n: ast.BinOp) -> ast.AST:
        self.generic_visit(n)
        if not isinstance(n.op, _BIG):
            return n
        call = ast.Call(ast.Name("_op", ast.Load()), [ast.Constant(type(n.op).__name__), n.left, n.right], [])
        return ast.copy_location(call, n)

    def visit_AugAssign(self, n: ast.AugAssign) -> ast.AST:
        self.generic_visit(n)
        if not isinstance(n.op, _BIG):
            return n
        value = ast.BinOp(ast.Name(n.target.id, ast.Load()), n.op, n.value)
        return ast.copy_location(ast.Assign([n.target], self.visit_BinOp(value)), n)


def trace(source: str, var: str = "") -> tuple[int | float, list[object]]:
    """跑一段代码，返回（最后一次 print 的那个数，每走一步循环时 var 的值）。"""
    try:
        tree = ast.parse(source)
    except SyntaxError as e:
        raise Unsafe(f"代码有语法错误（第 {e.lineno} 行）") from None
    _check(tree)
    tree = ast.fix_missing_locations(_Guard().visit(_Tick().visit(tree)))
    out: list[object] = []
    seen: list[object] = []

    def tick() -> None:
        seen.append(env.get(var))
        if len(seen) > STEPS:
            raise Unsafe(f"循环超过 {STEPS} 步还没结束")

    env = {"__builtins__": {}, **_SAFE, "print": lambda *a: out.append(a[0] if len(a) == 1 else a), "_tick": tick}
    try:
        exec(compile(tree, "<题目>", "exec"), env)  # noqa: S102  语法和函数都已按白名单查过
    except Unsafe:
        raise
    except Exception as e:  # 题目代码本身出错（除零、未定义变量）：这道变式不良定义
        raise Unsafe(f"运行出错：{type(e).__name__}") from None
    if not out or isinstance(out[-1], bool) or not isinstance(out[-1], int | float):
        raise Unsafe("代码没有用 print 输出一个数")
    return out[-1], seen


def run(source: str) -> int | float:
    return trace(source)[0]


def given(source: str, text: str) -> str:
    """代码用到却没赋值的变量（如 n），在题面文字里找「n = 10」补到代码开头。"""
    tree = ast.parse(source)
    stored = {n.id for n in ast.walk(tree) if isinstance(n, ast.Name) and isinstance(n.ctx, ast.Store)}
    loose = sorted({n.id for n in ast.walk(tree) if isinstance(n, ast.Name) and isinstance(n.ctx, ast.Load)} - stored - set(FUNCS)
                   - {"print"})
    found = [(v, m.group(1)) for v in loose if (m := re.search(rf"\b{v}\s*=\s*(-?\d+)", text.replace(source, "")))]
    return "\n".join([*(f"{v} = {x}" for v, x in found), source])


_CODE = re.compile(r"```(?:python|py)?\s*\n(.+?)```", re.S)
_LINE = re.compile(r"^\s*(?:[A-Za-z]\w*\s*(?:[-+*/]?=)|for |while |if |else|print\s*\(|break|continue)")


def extract(text: str) -> str | None:
    """从 AI 回答里取出代码：优先 ``` 代码块，否则取看起来是 Python 的连续行。"""
    if m := _CODE.search(text):
        return m.group(1).strip("\n")
    lines = text.splitlines()
    picked = [i for i, ln in enumerate(lines) if _LINE.match(ln)]
    if not picked or not any(re.match(r"\s*(for|while) ", lines[i]) for i in picked):
        return None
    return "\n".join(lines[picked[0]: picked[-1] + 1])


def _condition(loop: ast.While) -> ast.Compare | None:
    """while 循环的边界比较：while v < b 的那个比较，或 while True 里第一句「if v > b: break」的比较。"""
    test = loop.test
    if isinstance(test, ast.Constant) and test.value is True:
        test = next((n.test for n in loop.body if isinstance(n, ast.If) and isinstance(n.body[0], ast.Break)), None)
    ok = isinstance(test, ast.Compare) and len(test.ops) == 1 and isinstance(test.left, ast.Name) \
        and isinstance(test.ops[0], ast.Lt | ast.LtE | ast.Gt | ast.GtE)
    return test if ok else None


def template(source: str) -> tuple[str, str, list[tuple[str, str]]] | None:
    """代码 → （模板，循环变量，[(前提类型, 原值)…]）。只认第一个循环。

    for v in range(a, b)：起点 a、终点 b；while v < b：比较符和终点 b，起点取循环前最后一次给 v 赋的值。
    while True 配 if v > b: break 时，那句 if 的比较就是循环的边界。
    """
    tree = ast.parse(source)
    loop = next((n for n in ast.walk(tree) if isinstance(n, ast.For | ast.While)), None)
    lines = source.split("\n")
    spans: list[tuple[int, int, int, str]] = []  # (行, 起列, 止列, 前提类型)
    if isinstance(loop, ast.For) and isinstance(loop.target, ast.Name) and isinstance(loop.iter, ast.Call) \
            and getattr(loop.iter.func, "id", "") == "range" and 1 <= len(loop.iter.args) <= 3:
        var, args = loop.target.id, loop.iter.args
        if len(args) >= 2:
            spans.append((args[0].lineno, args[0].col_offset, args[0].end_col_offset, "start"))
        stop = args[1] if len(args) >= 2 else args[0]
        spans.append((stop.lineno, stop.col_offset, stop.end_col_offset, "stop"))
    elif isinstance(loop, ast.While) and (test := _condition(loop)) is not None:
        var, left, right = test.left.id, test.left, test.comparators[0]
        line = lines[left.lineno - 1]
        gap = line[left.end_col_offset: right.col_offset]
        op = gap.strip()
        start = left.end_col_offset + gap.index(op)
        init = [n for n in tree.body if isinstance(n, ast.Assign) and n.lineno < loop.lineno
                and any(isinstance(t, ast.Name) and t.id == var for t in n.targets)]
        if init:
            v = init[-1].value
            spans.append((v.lineno, v.col_offset, v.end_col_offset, "start"))
        spans += [(left.lineno, start, start + len(op), "cmp"), (right.lineno, right.col_offset, right.end_col_offset, "stop")]
    else:
        return None
    order = sorted(spans)
    slots = [(t, lines[ln - 1][a:b]) for ln, a, b, t in order]
    for k, (ln, a, b, _) in reversed(list(enumerate(order, 1))):
        lines[ln - 1] = f"{lines[ln - 1][:a]}⟨c{k}⟩{lines[ln - 1][b:]}"
    return "\n".join(lines), var, slots
