"""大模型读题的结构校验与降级、AI 帮助隔离、服务端接口。模型回复是手写的假数据，不连真模型。"""

from __future__ import annotations

import json

import pytest
from fastapi.testclient import TestClient

from xiwei import server
from xiwei.api import api_generate, api_grade, api_llm_request, api_llm_result, api_read, api_see_request, api_see_result

TEXT = "DeepSeek：lim(x→0+) |x|/x = 1，因为 x>0 时 |x|=x"
REPLY = {
    "kind": "limit", "expr": "Abs(x)/x", "var": "x", "ask": "value", "rhs": [],
    "premises": [{"type": "point", "value": "0", "name": ""}, {"type": "side", "value": "+", "name": ""},
                 {"type": "abs", "value": "true", "name": "x"}],
    "steps": ["x>0 时 |x|=x", "所以 |x|/x = 1"], "claim": "1", "load_bearing": 1,
}


def test_request_asks_for_json_without_thinking():
    body = api_llm_request(TEXT, "deepseek-flash")["body"]
    assert body["response_format"] == {"type": "json_object"} and body["thinking"] == {"type": "disabled"}
    prompt = body["messages"][0]["content"]
    assert prompt.endswith(TEXT) and "JSON" in prompt  # DeepSeek 的 JSON 模式要求提示词里出现 json 并给例子


def test_see_request_leaves_room_for_the_image():
    body = api_see_request("deepseek-flash")["body"]
    content = body["messages"][0]["content"]
    assert body["model"] == "deepseek-flash" and [c["type"] for c in content] == ["text"]
    assert '"text"' in content[0]["text"] and "照原样抄" in content[0]["text"]


def test_seen_photo_becomes_problem_with_draft():
    r = api_see_result(json.dumps({"text": TEXT, **REPLY}, ensure_ascii=False))
    assert r["ok"] and r["seen"] and r["source"] == "llm" and r["draft"] == TEXT and r["aiKey"] == "c2"
    assert r["check"]  # 抄下来的题面也要对照原图核对


def test_seen_text_with_bad_structure_reads_by_rules():
    r = api_see_result(json.dumps({"text": TEXT, "kind": "derivative"}, ensure_ascii=False))
    assert r["ok"] and r["seen"] and r["source"] == "rules" and r["llmError"] and r["draft"] == TEXT


@pytest.mark.parametrize("broken", ["", "   ", "不是 JSON", "[]", json.dumps(REPLY), json.dumps({**REPLY, "text": " "})])
def test_unseen_photo_falls_back_to_phone(broken):
    r = api_see_result(broken)
    assert not r["ok"] and not r["seen"] and r["error"]


def test_valid_reply_becomes_problem_with_ai_key():
    r = api_llm_result(TEXT, json.dumps(REPLY))
    assert r["ok"] and r["source"] == "llm" and r["aiKey"] == "c2"
    assert [p["label"] for p in r["premises"]] == ["趋近点", "单侧方向", "绝对值与符号"]
    assert r["claim"] == "1" and len(r["steps"]) == 2


@pytest.mark.parametrize("broken", [
    "不是 JSON",
    json.dumps({**REPLY, "extra": 1}),
    json.dumps({k: v for k, v in REPLY.items() if k != "premises"}),
    json.dumps({**REPLY, "kind": "derivative"}),
    json.dumps({**REPLY, "premises": [{"type": "point", "value": "0", "name": ""}], "expr": "x+("}),
])
def test_bad_reply_falls_back_to_rules(broken):
    r = api_llm_result(TEXT, broken)
    assert r["ok"] and r["source"] == "rules" and r["llmError"]


def test_bad_reply_and_unreadable_text_goes_manual():
    r = api_llm_result("帮我看看这题", "{}")
    assert not r["ok"] and r["llmError"]


def _variant():
    p = api_read("lim(x→0+) |x|/x")["problem"]
    g = api_generate(p)
    return p, g["variant"]


def test_assisted_answer_leaves_mastery_alone():
    p, v = _variant()
    right = v["answer"]["text"]
    alone = api_grade(p, v["problem"], right, {v["kc"]: 0.3})
    helped = api_grade(p, v["problem"], right, {v["kc"]: 0.3}, assisted=True)
    assert alone["correct"] and helped["correct"] and helped["assisted"]
    assert alone["mastery"][v["kc"]] > 0.3
    assert helped["mastery"][v["kc"]] == 0.3


def test_server_parse_without_key_uses_rules(monkeypatch):
    monkeypatch.delenv("XIWEI_LLM_KEY", raising=False)
    c = TestClient(server.app)
    assert c.get("/health").json()["llm"] is False
    r = c.post("/parse", json={"text": TEXT}).json()
    assert r["ok"] and r["source"] == "rules"


def test_server_parse_with_model(monkeypatch):
    monkeypatch.setenv("XIWEI_LLM_KEY", "test")
    monkeypatch.setattr(server, "_chat", lambda body, key: json.dumps(REPLY))
    r = TestClient(server.app).post("/parse", json={"text": TEXT}).json()
    assert r["source"] == "llm" and r["aiKey"] == "c2"


def test_server_parse_model_down(monkeypatch):
    monkeypatch.setenv("XIWEI_LLM_KEY", "test")

    def down(body, key):
        raise OSError("timeout")

    monkeypatch.setattr(server, "_chat", down)
    r = TestClient(server.app).post("/parse", json={"text": TEXT}).json()
    assert r["source"] == "rules" and r["llmError"] == "OSError"


def test_server_call_matches_phone_contract():
    c = TestClient(server.app)
    p = c.post("/call/read", json={"text": "lim(x→0+) |x|/x"}).json()
    g = c.post("/call/generate", json={"problem": p["problem"]}).json()
    assert g["ok"] and g["variant"]["changed"]
    assert c.post("/call/nope", json={}).json()["ok"] is False


@pytest.mark.parametrize("wrap", ["```json\n{}\n```", "好的，结果如下：\n{}\n以上。", "{}"])
def test_plain_text_reply_still_parses(wrap):
    """接口不认 json_object 时手机端去掉 response_format 重发，回复可能带代码块或一句话，照样能取出 JSON。"""
    r = api_llm_result(TEXT, wrap.replace("{}", json.dumps(REPLY, ensure_ascii=False)))
    assert r["ok"] and r["source"] == "llm" and "llmError" not in r


def test_seen_plain_text_reply_still_parses():
    r = api_see_result("```json\n" + json.dumps({"text": TEXT, **REPLY}, ensure_ascii=False) + "\n```")
    assert r["ok"] and r["seen"] and r["source"] == "llm"


def test_chain_is_optional_and_checked():
    old = api_llm_result(TEXT, json.dumps(REPLY, ensure_ascii=False))
    assert old["ok"] and old["chain"] == ["1"]  # 老格式没有 chain：退回规则从原文「|x|/x = 1」拆
    new = api_llm_result(TEXT, json.dumps({**REPLY, "chain": ["x/x", "1"]}))
    assert new["chain"] == ["x/x", "1"]
    junk = api_llm_result(TEXT, json.dumps({**REPLY, "chain": ["y/x", "1"]}))
    assert junk["ok"] and junk["chain"] == ["1"]  # 带了题里没有的字母，整条不要，退回规则拆的
