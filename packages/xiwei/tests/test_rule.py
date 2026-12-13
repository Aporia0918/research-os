"""规则 → 反例 → 修复 → 回归（v14 2.3）：最短反例、方向检查、回归、空条件检查、大模型整理的结构校验。"""

from __future__ import annotations

import json

from xiwei.api import api_rule, api_rule_request, api_rule_result

ODD = {"if": ["odd", "sym"], "then": "zero"}


def test_missing_integrable_is_found_with_one_over_x():
    r = api_rule(ODD)
    ce = r["counterexample"]
    assert ce["f"] == "1/x" and (ce["a"], ce["b"]) == (-1, 1) and ce["breaks"] == "suff"
    assert ce["value"] == "发散" and ce["fix"] == ["f 在区间上可积（积分收敛）"]


def test_shortest_counterexample_when_symmetry_is_forgotten():
    ce = api_rule({"if": ["odd"], "then": "zero"})["counterexample"]
    assert ce["f"] == "-x" and (ce["a"], ce["b"]) == (0, 1) and ce["fix"] == ["积分区间关于 0 对称"]


def test_repaired_rule_passes_regression_and_says_not_found_is_not_proof():
    old = api_rule(ODD)["counterexample"]
    r = api_rule({"if": ["odd", "sym", "integrable"], "then": "zero"}, [old])
    assert r["counterexample"] is None and r["regression"][0]["still"] is False
    assert r["support"]["enough"] and "多项式" in r["family"]


def test_converse_counterexample_is_labelled_as_converse():
    ce = api_rule({"if": ["odd", "sym", "integrable"], "then": "zero", "iff": True})["counterexample"]
    assert ce["breaks"] == "conv" and "逆方向" in ce["why"]


def test_contradictory_conditions_are_flagged_as_empty():
    s = api_rule({"if": ["odd", "even"], "then": "zero"})["support"]
    assert s["trivial"] and s["count"] == 0


def test_llm_rule_is_schema_checked():
    body = api_rule_request("奇函数在对称区间上积分为 0", "m")["body"]
    assert body["response_format"] == {"type": "json_object"} and "JSON" in body["messages"][0]["content"]
    ok = api_rule_result(json.dumps({"if": ["odd", "sym"], "then": "zero", "iff": False}))
    assert ok["ok"] and "奇函数" in ok["text"]
    assert not api_rule_result(json.dumps({"if": ["prime"], "then": "zero", "iff": False}))["ok"]
