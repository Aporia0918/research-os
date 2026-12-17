"""标准答案只由求解器给：SymPy 符号求解，mpmath 独立数值复核（四重门控的门控 2 与门控 4）。"""

from __future__ import annotations

import ast
import ctypes
import signal
import sys
import threading
import time
from contextlib import contextmanager
from dataclasses import dataclass

import mpmath as mp
import sympy as sp
from sympy.calculus.util import maximum, minimum
from sympy.integrals.manualintegrate import manualintegrate

from .code import Unsafe, run
from .problem import UNKNOWNS, Problem

SECONDS = 2  # 每次 SymPy 调用的时限（计划书 2.4.4）
FINITE, POS_INF, NEG_INF, DIVERGE, DNE = "num", "oo", "-oo", "diverge", "dne"
UNIQUE, NONE, MANY = "unique", "none", "many"
WORDS = {POS_INF: "∞", NEG_INF: "-∞", DIVERGE: "发散", DNE: "不存在", NONE: "无解", MANY: "无穷多解"}


class IllDefined(Exception):
    """算不出确定的结果：振荡、积分算不出、超时。左右极限不等不算这一类，它的答案是「不存在」。"""


@dataclass(frozen=True)
class Answer:
    kind: str
    value: tuple[sp.Expr, ...] = ()

    def text(self) -> str:
        if self.kind in WORDS:
            return WORDS[self.kind]
        parts = [show(v) for v in self.value]
        return parts[0] if self.kind == FINITE else "，".join(f"{u}={v}" for u, v in zip(UNKNOWNS, parts, strict=False))

    def to_json(self) -> dict:
        return {"kind": self.kind, "value": [sp.sstr(v) for v in self.value], "text": self.text()}


def show(e: sp.Expr) -> str:
    """学生写法：e^2、ln2、√3、π。"""
    s = sp.sstr(e)
    for old, new in (("**", "^"), ("oo", "∞"), ("log(", "ln("), ("exp(", "e^("), ("sqrt", "√"), ("pi", "π"), ("Abs", "abs")):
        s = s.replace(old, new)
    return s.replace("E", "e")


@contextmanager
def deadline(seconds: int = SECONDS):
    """限时。CPython 主线程用 SIGALRM；手机里引擎跑在后台线程，收不到信号，改由计时线程往本线程里抛 IllDefined。

    抛进去的异常要等这条线程执行下一条 Python 字节码才生效，SymPy 基本是纯 Python，最多多等一个 C 调用。
    """
    if getattr(_inside, "on", False):  # 已经在一个限时里：外层的闹钟还在走，里层再设会把它关掉
        yield
        return
    _inside.on = True
    try:
        with _clock(seconds):
            yield
    finally:
        _inside.on = False


_inside = threading.local()


@contextmanager
def _clock(seconds: int):
    if threading.current_thread() is threading.main_thread() and hasattr(signal, "alarm"):
        old = signal.signal(signal.SIGALRM, _timeout)
        signal.alarm(seconds)
        try:
            yield
        finally:
            signal.alarm(0)
            signal.signal(signal.SIGALRM, old)
        return
    me, lock, armed = ctypes.c_ulong(threading.get_ident()), threading.Lock(), [True]

    def fire():
        with lock:
            if armed[0]:
                ctypes.pythonapi.PyThreadState_SetAsyncExc(me, ctypes.py_object(Timeout))

    timer = threading.Timer(seconds, fire)
    timer.daemon = True
    try:
        timer.start()
    except RuntimeError:  # WebAssembly 里的 Python（Pyodide）开不了线程：改成每进一个 Python 函数看一眼表
        with _watch(seconds):
            yield
        return
    try:
        yield
    finally:
        with lock:
            armed[0] = False
        timer.cancel()
        ctypes.pythonapi.PyThreadState_SetAsyncExc(me, None)  # 计时线程刚好在收尾时抛进来的，清掉，不让它漏到外面


@contextmanager
def _watch(seconds: int):
    """开不了线程时的限时：每进一个 Python 函数看一眼表，过了时限就抛 Timeout。

    SymPy 几乎全是 Python 函数，所以停得很准；代价是这段时间慢四成左右，只在 Pyodide 里用。
    """
    mon, end = sys.monitoring, time.perf_counter() + seconds

    def tick(*_):
        if time.perf_counter() > end:
            mon.set_events(tool, 0)  # 只抛一次：退出时还要跑 with 的收尾函数，不能再抛
            raise Timeout

    tool = next(t for t in range(6) if mon.get_tool(t) is None)
    mon.use_tool_id(tool, "xiwei-deadline")
    mon.register_callback(tool, mon.events.PY_START, tick)
    mon.set_events(tool, mon.events.PY_START)
    try:
        yield
    finally:
        mon.set_events(tool, 0)
        mon.register_callback(tool, mon.events.PY_START, None)
        mon.free_tool_id(tool)


class Timeout(IllDefined):
    def __init__(self):
        super().__init__("超时")


def _timeout(*_):
    raise Timeout


def as_answer(v: sp.Expr) -> Answer:
    if v == sp.oo:
        return Answer(POS_INF)
    if v == -sp.oo:
        return Answer(NEG_INF)
    if v.has(sp.AccumBounds, sp.Limit, sp.Integral, sp.zoo, sp.nan, sp.I) or not v.is_real:
        raise IllDefined("结果不是确定的实数")
    return Answer(FINITE, (sp.nsimplify(v) if v.is_Float else sp.simplify(v),))


def _limit(p: Problem) -> Answer:
    f, x = p.function(), p.x
    at, side = p.approach()
    if not at.is_finite or side:
        return as_answer(sp.limit(f, x, at, side or "+"))
    right, left = as_answer(sp.limit(f, x, at, "+")), as_answer(sp.limit(f, x, at, "-"))
    return right if right == left else Answer(DNE)


def _integral(p: Problem) -> Answer:
    lo, hi = (p.value(str(p.first(t).value)) for t in ("lower", "upper"))
    f = p.function()
    v = _rational_infinite(f, p.x, lo, hi)
    if v is None:
        v = sp.integrate(f.rewrite(sp.Piecewise), (p.x, lo, hi))  # 绝对值先改写成分段，x|x| 这类才积得出
    if v.has(sp.Integral):
        v = _from_antiderivative(f, p.x, lo, hi)
    if v is sp.nan and _poles(f, p.x, lo, hi):  # 区间里有奇点、正负两边抵消不掉，SymPy 给 nan：反常积分发散
        return Answer(DIVERGE)
    if v.has(sp.AccumBounds) and not (lo.is_finite and hi.is_finite):  # 原函数在无穷远处来回摆（∫₀^∞ sin x）：振荡发散
        return Answer(DIVERGE)
    if v in (sp.oo, -sp.oo, sp.zoo):
        return Answer(DIVERGE)
    near = _real_part(v)
    if near is not v and near.is_Float:
        return Answer(FINITE, (near,))  # 近似值不再 nsimplify 成分数
    if v.is_real is None and not v.has(sp.I, sp.nan, sp.zoo, sp.Integral, sp.AccumBounds) and _real_number(v):
        return Answer(FINITE, (sp.simplify(v),))  # Si(1)、Ci(1) 这类特殊函数值 SymPy 说不准是不是实数，数值上是
    return as_answer(v)


def _real_number(v: sp.Expr) -> bool:
    try:
        z = complex(sp.N(v, 30))
    except (TypeError, ValueError):
        return False
    return abs(z.imag) < 1e-12 * max(1, abs(z.real))


def _rational_infinite(f: sp.Expr, x: sp.Symbol, lo: sp.Expr, hi: sp.Expr) -> sp.Expr | None:
    """有理函数的无穷限积分：SymPy 直接积要绕复数（∫₁^∞ 1/(x³+1) 要十几秒），先求原函数再取极限只要零点几秒。
    区间里有奇点、或者原函数求不出，交回原来的路。"""
    if lo.is_finite and hi.is_finite or not f.is_rational_function(x):
        return None
    try:
        return _from_antiderivative(f, x, lo, hi)
    except IllDefined:
        return None


def _real_part(v: sp.Expr) -> sp.Expr:
    """非初等积分（∫₄^∞ e^(−y)/y = E₁(4)）SymPy 常写成带 i 的形式，数值上虚部是 0。这时只给实数近似值（15 位），
    不硬凑符号式；门控 4 照样拿 mpmath 独立复核这个数。虚部真不为 0 的照旧算不出。"""
    if not v.has(sp.I, sp.exp_polar):
        return v
    try:
        z = complex(sp.N(v, 30))
    except (TypeError, ValueError):
        return v
    return sp.Float(z.real, 15) if abs(z.imag) < 1e-12 * max(1, abs(z.real)) else v


def _from_antiderivative(f: sp.Expr, x: sp.Symbol, lo: sp.Expr, hi: sp.Expr) -> sp.Expr:
    """SymPy 积不出端点有奇点的反常积分（如 ∫₀¹ ln x/√x）时：先求原函数，再在两端取单侧极限相减。

    只在区间内部处处有定义时这样做；内部有奇点要拆段，这里不冒这个险，照旧算不出。
    """
    inside = [s for s in _poles(f, x, lo, hi) if s != lo and s != hi]
    F = None if inside else manualintegrate(f, x)
    if F is None or F.has(sp.Integral):
        raise IllDefined("这个定积分算不出")
    return sp.limit(F, x, hi, "-") - sp.limit(F, x, lo, "+")


def _poles(f: sp.Expr, x: sp.Symbol, lo: sp.Expr, hi: sp.Expr) -> list[sp.Expr]:
    """区间内（含端点）函数没有定义的点。"""
    found = sp.singularities(f, x, sp.Interval(sp.Min(lo, hi), sp.Max(lo, hi)))
    return sorted((s for s in found if s.is_real), key=float) if isinstance(found, sp.FiniteSet) else []


def _extremum(p: Problem) -> Answer:
    a, b = (p.value(str(t)) for t in p.first("interval").value)
    if not a < b:
        raise IllDefined("区间为空")
    x = p.x
    f = _real_roots(p.function(), x, a, b)
    if bad := _poles(f, x, a, b):
        raise IllDefined(f"函数在 {show(bad[0])} 处没有定义，闭区间上的最值无从谈起")
    find = maximum if p.ask == "max" else minimum
    cuts = [a, *_kinks(f, x, a, b), b]  # 有绝对值时在折点处切段，每段里去掉绝对值，SymPy 才找得到驻点
    best = [find(_unabs(f, x, (lo + hi) / 2), x, sp.Interval(lo, hi)) for lo, hi in zip(cuts, cuts[1:], strict=False)]
    return as_answer(sp.Max(*best) if p.ask == "max" else sp.Min(*best))


def _real_roots(f: sp.Expr, x: sp.Symbol, a: sp.Expr, b: sp.Expr) -> sp.Expr:
    """课本里 x^(2/3) 对负数也有定义（取实立方根），SymPy 默认取复数主值。

    分母是奇数的分数次幂、底数在区间里会取负的，改写成带绝对值的实数形式，交给后面按折点切段：
    p 偶时 u^(p/q) = |u|^(p/q)，p 奇时 = sign(u)·|u|^(p/q)。
    """
    def negative_somewhere(u: sp.Expr) -> bool:
        pts = [a + (b - a) * sp.Rational(k, 20) for k in range(21)]
        return any(v.is_real and v < 0 for v in (sp.N(u.subs(x, t)) for t in pts))

    def real(e: sp.Pow) -> sp.Expr:
        u, r = e.args
        return sp.Abs(u) ** r * (1 if r.p % 2 == 0 else sp.sign(u))

    odd = lambda e: e.is_Pow and e.exp.is_Rational and e.exp.q % 2 == 1 and e.exp.q > 1 and negative_somewhere(e.base)  # noqa: E731
    return f.replace(odd, real)


def _kinks(f: sp.Expr, x: sp.Symbol, a: sp.Expr, b: sp.Expr) -> list[sp.Expr]:
    out: set[sp.Expr] = set()
    for u in f.atoms(sp.Abs, sp.sign):
        found = sp.solveset(u.args[0], x, sp.Interval.open(a, b))
        if not isinstance(found, sp.FiniteSet):
            raise IllDefined("绝对值里的式子求不出零点")
        out |= {r for r in found if r.is_real}
    return sorted(out, key=float)


def _unabs(f: sp.Expr, x: sp.Symbol, at: sp.Expr) -> sp.Expr:
    """在不含折点的一段上，|u| 换成 ±u、sign(u) 换成 ±1（符号取段中点处 u 的正负）。"""
    s = lambda e: sp.sign(e.args[0].subs(x, at))  # noqa: E731
    return f.replace(lambda e: isinstance(e, sp.Abs), lambda e: e.args[0] * s(e)).replace(lambda e: isinstance(e, sp.sign), s)


def _linear(p: Problem) -> Answer:
    a, b = p.matrix()
    r, ra = a.rank(), a.row_join(b).rank()
    if r < ra:
        return Answer(NONE)
    if r < a.rows:
        return Answer(MANY)
    return Answer(UNIQUE, tuple(sp.nsimplify(v) for v in a.LUsolve(b)))


def _loop(p: Problem) -> Answer:
    try:
        return Answer(FINITE, (sp.nsimplify(run(p.source())),))
    except Unsafe as e:
        raise IllDefined(str(e)) from None


SOLVERS = {"limit": _limit, "integral": _integral, "extremum": _extremum, "linear_system": _linear, "loop": _loop}


# 同一道题在一次会话里会反复求：排承重墙、出三道变式、判分都要原题和同一批候选的答案。结果只取决于题目，记下来直接用。
_MEMO: dict[object, object] = {}
MEMO_SIZE = 4096
RETRY = 60.0  # 超时只记这么久（秒）：同一轮出题里不再白等，过一会儿再点就重算


def memo(key: object, work):
    """算过的直接取；算不出（IllDefined）也记下，下次照样抛，不再白等时限。

    超时不一样：可能只是那一下手机忙（刚启动、在后台），所以只记 RETRY 秒，过期了重算。
    取出来的值先放进局部变量再用：服务端多线程时别的线程可能正好把表清空。
    """
    out = _MEMO.get(key, _MEMO)
    if isinstance(out, Timeout) and time.monotonic() - out.at > RETRY:
        out = _MEMO
    if out is _MEMO:
        if len(_MEMO) >= MEMO_SIZE:
            _MEMO.clear()
        try:
            out = work()
        except Timeout as e:
            e.at = time.monotonic()
            out = e
        except IllDefined as e:
            out = e
        _MEMO[key] = out
    if isinstance(out, IllDefined):
        raise out.with_traceback(None)
    return out


def solve(p: Problem) -> Answer:
    return memo(("solve", p.key), lambda: _solve(p))


def _solve(p: Problem) -> Answer:
    try:
        with deadline():
            return SOLVERS[p.kind](p)
    except IllDefined:
        raise
    except Exception as e:  # SymPy 解析或求解出错：一律算不良定义，不猜答案
        raise IllDefined(type(e).__name__) from e


# ---- 门控 4：mpmath 独立数值复核 -------------------------------------------------------------------------
def _close(y: mp.mpf, v: mp.mpf, rel: float = 1e-6) -> bool:
    return abs(y - v) <= rel * max(1, abs(v))


def _num(v: sp.Expr) -> mp.mpf:
    return mp.mpf(sp.N(v, mp.mp.dps))


def _check_limit(p: Problem, ans: Answer) -> bool:
    g = sp.lambdify(p.x, p.function(), "mpmath")
    at, side = p.approach()

    def path(s: int) -> list[mp.mpf]:
        """沿一侧逼近的三个点。离得越近相减抵消越厉害，精度随深度加（10^-30 处用 160 位）。"""
        out = []
        for k in ((8, 15, 30) if at.is_finite else (6, 10, 20)):
            with mp.workdps(40 + 4 * k):
                y = g(_num(at) + s * mp.mpf(10) ** -k if at.is_finite else s * mp.mpf(10) ** k)
                if abs(mp.im(y)) > mp.mpf(10) ** -20 * max(1, abs(mp.re(y))):
                    raise ValueError("逼近路上取到了复数")  # 例如负数的非整数次幂，实数范围里没有定义
                out.append(+mp.re(y))
        return out

    sides = ([1] if side == "+" else [-1] if side == "-" else [1, -1]) if at.is_finite else [1 if at == sp.oo else -1]
    paths = [path(s) for s in sides]
    if ans.kind == DNE:  # 左右各自复核，两侧数值确实分开
        return len(paths) == 2 and abs(paths[0][-1] - paths[1][-1]) > 1e-6
    for ys in paths:
        if ans.kind in (POS_INF, NEG_INF):
            sign = 1 if ans.kind == POS_INF else -1
            if not (all(sign * y > 0 for y in ys) and abs(ys[0]) < abs(ys[1]) < abs(ys[2]) and abs(ys[2]) > 10):
                return False
            continue
        v = _num(ans.value[0])
        errs = [abs(y - v) for y in ys]
        if not (_close(ys[-1], v) or (errs[0] > errs[1] > errs[2] and errs[2] < 1e-3 * max(1, abs(v)))):
            return False
    return True


def _roots(e: sp.Expr, x: sp.Symbol, where: sp.Set) -> list[sp.Expr]:
    found = sp.solveset(e, x, where)
    return [r for r in found if r.is_real] if isinstance(found, sp.FiniteSet) else []


def _check_integral(p: Problem, ans: Answer) -> bool:
    f, x = p.function(), p.x
    lo, hi = (p.value(str(p.first(t).value)) for t in ("lower", "upper"))
    g = sp.lambdify(x, f, "mpmath")
    inner = sorted(float(s) for s in sp.singularities(f, x, sp.Interval.open(lo, hi)).intersect(sp.Interval(lo, hi))
                   if s.is_real) if f.is_rational_function(x) else []
    kinks = [_num(k) for a in f.atoms(sp.Abs) for k in _roots(a.args[0], x, sp.Interval.open(lo, hi))]

    def cut(eps: mp.mpf) -> mp.mpf:
        a = _num(lo) + eps if lo.is_finite else -1 / eps
        b = _num(hi) - eps if hi.is_finite else 1 / eps
        pts = [a, *(q for s in inner for q in (mp.mpf(s) - eps, mp.mpf(s) + 2 * eps)), b]
        return mp.fsum(mp.quad(g, [pts[i], pts[i + 1]]) for i in range(0, len(pts), 2))

    if ans.kind == DIVERGE:  # 奇点两侧不对称地截掉（右侧截两倍宽），奇函数型的奇点才不会正负抵消成主值
        inner = [float(s) for s in _poles(f, x, lo, hi) if lo < s < hi]
        small, big = abs(cut(mp.mpf(10) ** -3)), abs(cut(mp.mpf(10) ** -7))
        return big > 2 * small and big > 10 or _swings(g, lo, hi)
    if inner:
        return False
    a = _num(lo) if lo.is_finite else -mp.inf
    b = _num(hi) if hi.is_finite else mp.inf
    if _close(mp.quad(g, [a, *sorted(kinks), b]), _num(ans.value[0])):  # 绝对值的拐点处分段，积分才准
        return True
    w = _omega(f, x)  # 无穷限上的振荡积分（∫ sin x / x）普通求积不准，按周期分段求和外推
    if w is None or (lo.is_finite and hi.is_finite) or kinks:
        return False
    if hi.is_finite:  # 只做 [a, ∞)；(-∞, b] 翻过来
        g, a = (lambda t, h=g: h(-t)), -b
    return _close(mp.quadosc(g, [a, mp.inf], omega=w), _num(ans.value[0]))


def _omega(f: sp.Expr, x: sp.Symbol) -> mp.mpf | None:
    """被积函数里 sin(kx)、cos(kx) 的角频率 k；有不止一种、或者里面不是 x 的一次式，就不算。"""
    ks = {sp.Poly(t.args[0], x).coeff_monomial(x) for t in f.atoms(sp.sin, sp.cos)
          if t.args[0].is_polynomial(x) and sp.degree(t.args[0], x) == 1}
    return mp.mpf(abs(sp.N(next(iter(ks))))) if len(ks) == 1 else None


def _swings(g, lo: sp.Expr, hi: sp.Expr) -> bool:
    """振荡发散的数值复核：在 100 和 10⁴ 附近各取一段长 20 的窗，看部分积分在窗里摆动多大。
    收敛的积分（∫ sin x / x）越往外摆得越小；振荡发散的（∫ sin x）摆幅不衰减。只看无穷限那一头。"""
    if lo.is_finite == hi.is_finite:
        return False
    sign = 1 if not hi.is_finite else -1

    def spread(t0: int) -> mp.mpf:
        pts = [sign * (t0 + k / 2) for k in range(41)]
        acc, seen = mp.mpf(0), [mp.mpf(0)]
        for a, b in zip(pts, pts[1:], strict=False):
            acc += mp.quad(g, [a, b])
            seen.append(acc)
        return max(seen) - min(seen)

    near, far = spread(100), spread(10**4)
    return near > 1e-2 and far > 1e-2 and far > near / 2


def _check_extremum(p: Problem, ans: Answer) -> bool:
    ends = [p.value(str(t)) for t in p.first("interval").value]
    g = sp.lambdify(p.x, _real_roots(p.function(), p.x, *ends), "mpmath")  # 和求解用同一个约定：x^(2/3) 对负数取实根
    a, b = (_num(e) for e in ends)
    sign = 1 if p.ask == "max" else -1
    xs = [a + (b - a) * i / 2000 for i in range(2001)]
    best = max(xs, key=lambda t: sign * g(t))
    lo, hi = max(a, best - (b - a) / 2000), min(b, best + (b - a) / 2000)
    for _ in range(80):  # 在最好的采样点附近三分法细化
        m1, m2 = lo + (hi - lo) / 3, hi - (hi - lo) / 3
        lo, hi = (m1, hi) if sign * g(m1) < sign * g(m2) else (lo, m2)
    top = max(g(t) * sign for t in (lo, a, b))
    return _close(sign * top, _num(ans.value[0]))


def _check_linear(p: Problem, ans: Answer) -> bool:
    a, b = p.matrix()
    m = mp.matrix([[_num(v) for v in row] for row in a.tolist()])
    rhs = mp.matrix([_num(v) for v in b])

    def rank(rows: list[list[mp.mpf]]) -> int:  # 自己做一遍高斯消元，不借 SymPy 的秩
        rows, r = [list(row) for row in rows], 0
        for c in range(len(rows[0])):
            piv = max(range(r, len(rows)), key=lambda i: abs(rows[i][c]), default=None)
            if piv is None or abs(rows[piv][c]) < mp.mpf(10) ** -30:
                continue
            rows[r], rows[piv] = rows[piv], rows[r]
            for i in range(r + 1, len(rows)):
                k = rows[i][c] / rows[r][c]
                rows[i] = [u - k * w for u, w in zip(rows[i], rows[r], strict=True)]
            r += 1
        return r

    plain = [[m[i, j] for j in range(m.cols)] for i in range(m.rows)]
    ra, rab = rank(plain), rank([row + [rhs[i]] for i, row in enumerate(plain)])
    if ans.kind == NONE:
        return ra < rab
    if ans.kind == MANY:
        return ra == rab < m.rows
    sol = mp.lu_solve(m, rhs)
    return ra == m.rows and all(_close(sol[i], _num(v)) for i, v in enumerate(ans.value))


def _check_loop(p: Problem, ans: Answer) -> bool:
    """程序题的门控 4：学生看到的代码（AST 规范化后重新生成的源码）再跑一遍，输出要和答案一致。"""
    return _close(mp.mpf(run(ast.unparse(ast.parse(p.source())))), _num(ans.value[0]))


CHECKS = {"limit": _check_limit, "integral": _check_integral, "extremum": _check_extremum, "linear_system": _check_linear,
          "loop": _check_loop}


def numeric_agrees(p: Problem, ans: Answer) -> bool:
    return memo(("check", p.key, ans), lambda: _agrees(p, ans))


def _agrees(p: Problem, ans: Answer) -> bool:
    try:
        with mp.workdps(60), deadline():
            return bool(CHECKS[p.kind](p, ans))
    except Exception:
        return False
