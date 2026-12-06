"""引擎的服务端形态（计划书 2.1 四层架构的后端层）：和手机里打包的是同一份 Python，同一套 call(name, args) 约定。

运行：XIWEI_LLM_KEY=… uvicorn xiwei.server:app --port 8000
钥匙只从环境变量读，不进代码、不进日志。没有钥匙时 /parse 直接走规则读题。
"""

from __future__ import annotations

import json
import os
import threading
import urllib.request

from fastapi import FastAPI
from pydantic import BaseModel

from .api import CALLS, api_llm_request, api_llm_result, api_read, call

BASE = os.environ.get("XIWEI_LLM_BASE", "https://openrouter.ai/api/v1")
MODEL = os.environ.get("XIWEI_LLM_MODEL", "deepseek/deepseek-chat")
TIMEOUT = 30

app = FastAPI(title="析微引擎", version="0.2.0")
lane = threading.Lock()  # 和手机端一样一次只算一道：SymPy 不是为多线程并发写的，结果缓存也按单线程设计


class Text(BaseModel):
    text: str


def _chat(body: dict, key: str) -> str:
    req = urllib.request.Request(f"{BASE}/chat/completions", data=json.dumps(body).encode(),
                                 headers={"Authorization": f"Bearer {key}", "Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
        return json.load(r)["choices"][0]["message"]["content"]


@app.get("/health")
def health() -> dict:
    return {"ok": True, "calls": sorted(CALLS), "llm": bool(os.environ.get("XIWEI_LLM_KEY"))}


@app.post("/parse")
def parse(t: Text) -> dict:
    """先让大模型拆结构，失败（没钥匙、超时、结构不合格）一律退回规则读题。"""
    key = os.environ.get("XIWEI_LLM_KEY")
    content, error = None, None
    if key:
        try:
            content = _chat(api_llm_request(t.text, MODEL)["body"], key)  # 等模型时不占着引擎
        except (OSError, KeyError, ValueError) as e:
            error = type(e).__name__
    with lane:
        if content is not None:
            return api_llm_result(t.text, content)
        return {**api_read(t.text), **({"llmError": error} if error else {})}


@app.post("/call/{name}")
def call_engine(name: str, args: dict) -> dict:
    """手机端的远程模式：请求体就是 call() 的参数，回的就是 call() 的结果。"""
    with lane:
        return json.loads(call(name, json.dumps(args, ensure_ascii=False)))
