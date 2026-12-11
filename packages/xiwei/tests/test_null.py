"""平行零世界：样本级切分必须报泄漏，按组切分不能误报，数据不合前提时拒跑并说明原因。"""

import json

import pytest

from xiwei.api import call
from xiwei.null import Refuse, audit, demo, load


@pytest.mark.parametrize("model", ["knn", "centroid"])
def test_sample_split_leaks_even_without_any_signal(model):
    r = audit(demo(0.0, 3), "sample", model)
    assert r["verdict"] == "leak" and r["nullMean"] > 0.55


@pytest.mark.parametrize("model", ["knn", "centroid"])
def test_group_split_keeps_the_null_world_near_chance(model):
    means = [audit(demo(0.0, s), "group", model, seed=s)["nullMean"] for s in range(10)]
    assert max(means) <= 0.55


def test_a_real_effect_passes_under_group_split():
    r = audit(demo(2.0, 1), "group", "knn")
    assert r["verdict"] == "pass" and r["real"] > r["nullMean"]


def test_feature_selection_before_the_split_leaks_even_under_group_split():
    """计划书点名的第二种泄漏：切分前用全部数据挑特征。按组切分也救不回来，零世界被抬高；折内挑特征则不误报。"""
    for s in range(5):
        assert audit(demo(0.0, s), "group", "centroid", seed=s, select="all")["verdict"] == "leak"
        assert audit(demo(0.0, s), "group", "centroid", seed=s, select="fold")["nullMean"] <= 0.55


def test_feature_selection_needs_the_centroid_model():
    with pytest.raises(Refuse):
        audit(demo(0.0), "group", "knn", select="all")


def test_null_labels_stay_one_per_group():
    d = demo(0.0, 0)
    r = audit(d, "group", "centroid", worlds=5)
    assert r["groups"] == 12 and len(r["null"]) == 5 and 0 < r["p"] <= 1


def _csv(rows):
    return "\n".join(",".join(map(str, r)) for r in rows)


def test_csv_without_groups_is_refused():
    with pytest.raises(Refuse, match="组号"):
        load(_csv([["f1", "label"], [1, 0], [2, 1], [3, 0]]))


def test_mixed_labels_inside_a_group_are_refused():
    with pytest.raises(Refuse, match="两种标签"):
        load(_csv([["f1", "label", "subject"], [1, "a", "s1"], [2, "b", "s1"], [3, "a", "s2"], [4, "b", "s3"]]))


def test_csv_round_trip_through_the_api():
    d = demo(0.0, 0)
    rows = [["f" + str(j) for j in range(len(d.x[0]))] + ["label", "Subject_ID"]]
    rows += [[*x, y, g] for x, y, g in zip(d.x, d.y, d.g, strict=True)]
    r = json.loads(call("null", json.dumps({"csv": _csv(rows), "split": "sample", "worlds": 20})))
    assert r["ok"] and r["verdict"] == "leak" and r["source"] == "csv" and r["badge"]["lines"]
    assert r["group"] == "Subject_ID"


def test_api_reports_refusals_in_words():
    r = json.loads(call("null", json.dumps({"csv": "a,b\n1,2\n3,4"})))
    assert r["ok"] is False and "标签" in r["error"]
