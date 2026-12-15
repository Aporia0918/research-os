"""大模型读题（计划书 2.2 核心算法一）：把 AI 对话或截图文字拆成 Q = <E, C, S>，只填结构，不算答案。

请求体和校验都在这里，发请求交给调用方（手机端用 Kotlin 发，服务端用 urllib 发），所以两端用的是同一份提示词和
同一份 JSON Schema。模型回的东西先过 Schema，再过 Problem.from_json；任何一步不对都退回规则读题。
"""

from __future__ import annotations

import json

from .problem import KINDS, SLOT_TYPES, Problem, Slot
from .rule import ATOMS, CLAIMS
from .steps import chain

_PREMISE = {
    "type": "object",
    "additionalProperties": False,
    "required": ["type", "value", "name"],
    "properties": {
        "type": {"type": "string", "enum": list(SLOT_TYPES)},
        "value": {"type": "string"},
        "name": {"type": "string"},
    },
}

SCHEMA = {
    "type": "object",
    "additionalProperties": False,
    "required": ["kind", "expr", "var", "ask", "rhs", "premises", "steps", "claim", "load_bearing"],
    "properties": {
        "kind": {"type": "string", "enum": list(KINDS)},
        "expr": {"type": "string"},
        "var": {"type": "string"},
        "ask": {"type": "string", "enum": ["value", "max", "min", "solve"]},
        "rhs": {"type": "array", "items": {"type": "string"}},
        "premises": {"type": "array", "items": _PREMISE},
        "steps": {"type": "array", "items": {"type": "string"}},
        "claim": {"type": "string"},
        "load_bearing": {"type": "integer"},
        "chain": {"type": "array", "items": {"type": "string"}},  # 选填：老回复没有它照样合格
    },
}

PROMPT = """你是理工科题目的结构化解析器。读下面这段学生和 AI 的对话（可能来自截图识别，有错字），只抽结构，不要解题。
输出 JSON：
- kind：limit（极限）、integral（定积分）、extremum（区间最值）、linear_system（线性方程组）之一。
- expr：被求的式子，SymPy 写法（x**2、sin(x)、Abs(x)、exp(x)、log(x)、pi、oo）。线性方程组填空串。
- var：自变量；方程组填空串。ask：value，最值题填 max 或 min，方程组填 solve。rhs：方程组右端常数，其余填 []。
- premises：决定答案的前提，一条一个。type 取值：point 趋近点（value 如 "0"、"oo"）；side 单侧方向（"+"、"-"，双侧填 ""）；
  lower / upper 积分下限、上限；interval 区间（value 写成 "a,b"）；abs 绝对值（value 为 "true"，name 写被套住的子式，
  整个式子外层的绝对值 name 填 ""）；param 参数取值（name 写参数名，value 写数）；entry 方程组系数（name 写 "行,列"，从 1 数）。
  其余字段不用时填 ""。
- steps：AI 给的解法，每步一句，最多 6 句。claim：AI 给的最终答案原文，没有就填 ""。
- load_bearing：你认为哪条前提一改、整个解法就不能照搬（premises 的下标，从 0 数）；看不出填 -1。
- chain：只对极限和定积分。把 AI 解答里的等式链按顺序抄成 SymPy 写法：中间每项是同一个极限（或同上下限的定积分）里
  被求式换的写法，只写被求式，不写 lim 和 ∫；最后一项是 AI 算出的数。不要写题目本身，不要替 AI 改对。看不清就填 []。
"""


EXAMPLE = ('输出一个 JSON 对象，例如：{"kind": "limit", "expr": "Abs(x)/x", "var": "x", "ask": "value", "rhs": [], '
           '"premises": [{"type": "point", "value": "0", "name": ""}, {"type": "side", "value": "+", "name": ""}], '
           '"steps": ["x>0 时 |x|=x"], "claim": "1", "load_bearing": 1, "chain": ["x/x", "1"]}\n')

SEE_PROMPT = (PROMPT.replace("读下面这段学生和 AI 的对话（可能来自截图识别，有错字）",
                             "看这张图（题目照片，或学生和 AI 的对话截图）")
              .replace("输出 JSON：\n", "输出 JSON：\n- text：把图里的题面和 AI 的解答照原样抄成文字，公式用常见写法"
                                       "（lim(x→0+)、∫、|x|、x^2、√），不要改动。\n")
              + EXAMPLE.replace('{"kind"', '{"text": "求 lim(x→0+) |x|/x", "kind"'))


def _body(model: str, content: object) -> dict:
    """OpenAI 兼容的 chat/completions 请求体（DeepSeek、OpenRouter 都认）。

    只要 JSON 对象，不用 json_schema：DeepSeek 官方接口只认 json_object。字段对不对由下面的 _check 自己查。
    思考模式关掉：读题不用推理，开着要多花几倍的输出钱。
    """
    return {"model": model, "temperature": 0, "max_tokens": 2000, "thinking": {"type": "disabled"},
            "response_format": {"type": "json_object"}, "messages": [{"role": "user", "content": content}]}


def request(text: str, model: str) -> dict:
    return _body(model, PROMPT + EXAMPLE + "对话：" + text)


def see_request(model: str) -> dict:
    """看图读题的请求体。图片不在这里：调用方把 {"type": "image_url", ...} 补到 content 末尾，
    几百 KB 的图就不用经过引擎进程。"""
    return _body(model, [{"type": "text", "text": SEE_PROMPT}])


def _json(content: str) -> object:
    """模型回复里的 JSON。正常是纯 JSON；接口不认 response_format 时会退回普通文本模式（见手机端 Reader.send），
    那时回复可能包在 ```json 代码块里、前后带一句话，取第一个 { 到最后一个 } 之间。"""
    try:
        return json.loads(content)
    except json.JSONDecodeError:
        start, end = content.find("{"), content.rfind("}")
        if start < 0 or end < start:
            raise
        return json.loads(content[start:end + 1])


def seen(content: str) -> tuple[str, str]:
    """看图读题的回复 → (抄下来的题面, 去掉 text 后的结构)；结构交给 result 照常校验。连题面都没抄出来就报错。"""
    data = _json(content)
    text = data.pop("text", None) if isinstance(data, dict) else None
    if not isinstance(text, str) or not text.strip():
        raise ValueError("没从图里读出题面")
    return text.strip(), json.dumps(data, ensure_ascii=False)


def _check(value: object, schema: dict, path: str = "") -> None:
    """Schema 里用到的那几条规则自己查一遍：不依赖服务商真的执行了 strict。"""
    kind = schema["type"]
    ok = {"object": dict, "array": list, "string": str, "integer": int, "boolean": bool}[kind]
    if not isinstance(value, ok) or (kind == "integer" and isinstance(value, bool)):
        raise ValueError(f"{path or '根'} 应为 {kind}")
    if "enum" in schema and value not in schema["enum"]:
        raise ValueError(f"{path} 取值 {value!r} 不在允许范围")
    if kind == "array":
        for i, item in enumerate(value):
            _check(item, schema["items"], f"{path}[{i}]")
    if kind == "object":
        if missing := [k for k in schema["required"] if k not in value]:
            raise ValueError(f"{path or '根'} 缺字段 {missing}")
        if extra := set(value) - set(schema["properties"]):
            raise ValueError(f"{path or '根'} 多出字段 {sorted(extra)}")
        for k, sub in schema["properties"].items():
            if k in value:
                _check(value[k], sub, f"{path}.{k}")


def _value(type_: str, raw: str) -> object:
    if type_ == "interval":
        a, b = (t.strip() for t in raw.strip("[]（）() ").split(","))
        return [a, b]
    if type_ == "abs":
        return raw.strip().lower() != "false"
    return raw.strip()


def result(content: str) -> dict:
    """模型回复的 message.content → {problem, claim, steps, key}；key 是 AI 提议的承重墙前提编号（可能为 None）。"""
    data = _json(content)
    _check(data, SCHEMA)
    slots = tuple(Slot(f"c{i}", s["type"], _value(s["type"], s["value"]), s["name"].strip())
                  for i, s in enumerate(data["premises"], 1))
    p = Problem.from_json({"kind": data["kind"], "expr": data["expr"], "var": data["var"] or "x", "ask": data["ask"],
                           "rhs": data["rhs"], "slots": [{"id": s.id, "type": s.type, "value": s.value, "name": s.name}
                                                         for s in slots]})
    k = data["load_bearing"]
    return {"problem": p, "claim": data["claim"] or None, "steps": data["steps"][:6],
            "key": slots[k].id if 0 <= k < len(slots) else None, "chain": chain(p, data.get("chain", []))}


# ---- 学生的理解规则（v14 2.3 ①）：AI 只把学生的原话整理成 对象/条件/结论，条件和结论只能从固定清单里挑 ---------
RULE_SCHEMA = {
    "type": "object",
    "additionalProperties": False,
    "required": ["if", "then", "iff"],
    "properties": {
        "if": {"type": "array", "items": {"type": "string", "enum": list(ATOMS)}},
        "then": {"type": "string", "enum": list(CLAIMS)},
        "iff": {"type": "boolean"},
    },
}

RULE_PROMPT = ("把学生用自己的话写的定积分规则整理成结构，不要补充学生没说的条件，也不要判断对错。\n"
               "if：学生说的条件，只能从这些里挑：" + "；".join(f"{k}={v}" for k, v in ATOMS.items()) + "。\n"
               "then：学生说的结论，只能是：" + "；".join(f"{k}={v}" for k, v in CLAIMS.items()) + "。\n"
               "iff：学生说的是「当且仅当」「反过来也对」时为 true，只说「如果…那么…」时为 false。\n"
               '输出一个 JSON 对象，例如：{"if": ["条件代号"], "then": "结论代号", "iff": false}\n学生的话：')


def rule_request(words: str, model: str) -> dict:
    return _body(model, RULE_PROMPT + words)


def rule_result(content: str) -> dict:
    data = _json(content)
    _check(data, RULE_SCHEMA)
    return data
