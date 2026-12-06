"""在冻结题集上跑一遍：读题、核对答案、出变式、四道门控，再用模拟错答检验错答反推（补充方案 1.7 的四个指标）。

模拟错答：变式的每条前提消融答案当成「漏看了这个前提」的学生答案，错因库答案当成「不是漏看条件」的答案。
用法：python eval.py [题集.jsonl ...] [--json 输出.json]
"""

from __future__ import annotations

import json
import logging
import sys
import time
from pathlib import Path

from xiwei.diagnose import diagnose, errors
from xiwei.engine import TRIES, candidates, gate, generate
from xiwei.grade import parse_answer, same
from xiwei.method import SAME, UNKNOWN, primary, result_axis
from xiwei.ocr import clean
from xiwei.read import read
from xiwei.solve import IllDefined, as_answer, solve

SETS = Path(__file__).parent / "sets"  # 冻结题集进仓库；根目录 .gitignore 的 data/ 规则会挡掉 data 目录


def given(p, text: str):
    """题目自带的答案可以含参数（如 1/(2a)），先代入参数取值。"""
    try:
        return as_answer(p.value(text))
    except Exception:
        return parse_answer(text, p.kind)


def census(p, original) -> list[dict]:
    """把出题时会试的前 8 个候选全部过一遍新门控，不提前停；同时按旧规则（门控 ③ 只要答案变）记一遍结果。"""
    m, out = primary(p), []
    for c in candidates(p, {}, set(), set(), None):
        failed, a, ax = gate(p, c, original, m)
        result = ax.result if ax else None
        if failed == 4:  # 新顺序先做数值复核，旧规则是先比答案，这里补算一次答案好还原旧口径
            try:
                result = result_axis(original, solve(c.apply(p)))
            except IllDefined:
                result = UNKNOWN
        old = failed if failed in (1, 2) else 3 if result in (SAME, UNKNOWN) else failed if failed == 4 else 0
        out.append({"change": f"{c.slot}={c.new}", "gate": failed, "role": ax and ax.role, "old": old})
    return out


def replay(rows: list[dict]) -> list[dict]:
    """旧规则会试到哪里：按同一顺序，凑够 TRIES 个旧口径通过就停。返回这段前缀。"""
    passed, out = 0, []
    for r in rows:
        if passed == TRIES:
            break
        out.append(r)
        passed += r["old"] == 0
    return out


def _readable(text: str) -> bool:
    try:
        read(text)
        return True
    except ValueError:
        return False


def run(path: Path) -> dict:
    n = read_ok = solved = agree = made = raw_ok = 0
    located = review = wrong = slips = slip_as_miss = 0
    times: list[float] = []
    gates = [0, 0, 0, 0, 0]  # 过门控的候选按卡住的门控号计数，下标 0 是通过
    passed: dict[str, int] = {}  # 过门控的候选按角色计数
    roles: dict[str, int] = {}  # 真正出出来的变式按角色计数
    old_gates, regated = [0, 0, 0, 0, 0], {}  # 旧规则重放：各门控计数；旧门控 ③ 拒掉的按新规则重新归类
    rows = []
    for line in path.read_text(encoding="utf-8").splitlines():
        item = json.loads(line)
        n += 1
        row = {"id": item["id"]}
        t0 = time.perf_counter()
        try:
            if item.get("ocr"):  # 合成的 OCR 脏文字：先记规则读题能不能直接读，再走纠偏
                raw_ok += _readable(item["text"])
                p, _ = read(clean(item["text"])["text"])
            else:
                p, _ = read(item["text"])
            read_ok += 1
            truth = solve(p)
            solved += 1
            ok = same(given(p, item["given"]), truth)
            agree += ok
            r = generate(p)
            v = r.variant
            for t in r.tried:
                gates[t["gate"]] += 1
                if t["gate"] == 0:
                    passed[t["role"]] = passed.get(t["role"], 0) + 1
        except (ValueError, IllDefined) as e:
            rows.append({**row, "error": str(e)})
            continue
        times.append(time.perf_counter() - t0)
        for c in replay(census(p, truth)):
            old_gates[c["old"]] += 1
            if c["old"] == 3:
                k = c["role"] or f"gate{c['gate']}"
                regated[k] = regated.get(k, 0) + 1
        row.update(agree=ok, variant=None)
        if v is not None:
            made += 1
            roles[v.role] = roles.get(v.role, 0) + 1
            row["variant"] = {"change": f"{v.change.slot}={v.change.new}", "answer": v.answer.text(), "readings": len(v.misses)}
            for m in v.misses:  # 漏看前提 m.slot 的学生会答 m.answer
                d = diagnose(v.problem, p, m.answer)
                if d["verdict"] == "missed":
                    located += d["slots"] == [m.slot]
                    wrong += d["slots"] != [m.slot]
                else:
                    review += d["verdict"] == "review"
            for _, a in errors(v.problem, v.answer):
                slips += 1
                slip_as_miss += diagnose(v.problem, p, a)["verdict"] == "missed"
        rows.append(row)
    sims = sum(r["variant"]["readings"] for r in rows if r.get("variant"))
    times.sort()
    return {"set": path.name, "questions": n, "read": read_ok,
            "read_before_cleaning": raw_ok, "solved": solved, "answer_agrees": agree, "variants": made,
            "simulated_misses": sims, "located": located, "review": review, "mislocated": wrong,
            "library_errors": slips, "library_errors_judged_missed": slip_as_miss,
            "candidates": sum(gates), "passed": gates[0], "rejected_by_gate": dict(zip("1234", gates[1:], strict=True)),
            "passed_roles": passed, "variant_roles": roles, "old_rule": {"candidates": sum(old_gates), "passed": old_gates[0],
                                                 "rejected_by_gate": dict(zip("1234", old_gates[1:], strict=True))},
            "old_gate3_now": regated,
            "median_seconds": round(times[len(times) // 2], 3) if times else None,
            "p95_seconds": round(times[min(len(times) - 1, int(0.95 * len(times)))], 3) if times else None,
            "max_seconds": round(times[-1], 3) if times else None, "rows": rows}


def main(argv: list[str]) -> None:
    logging.disable(logging.WARNING)
    out = argv[argv.index("--json") + 1] if "--json" in argv else None
    paths = [Path(a) for a in argv if a.endswith(".jsonl")] or sorted(SETS.glob("*.jsonl"))
    results = [run(p) for p in paths]
    for r in results:
        raw = f"（纠偏前 {r['read_before_cleaning']}）" if r["set"].startswith("ocr") else ""
        print(f"{r['set']}: 题 {r['questions']}，读出 {r['read']}{raw}，答案一致 {r['answer_agrees']}，出变式 {r['variants']}；"
              f"模拟漏看 {r['simulated_misses']} 条：定位正确 {r['located']}、待复核 {r['review']}、定位错 {r['mislocated']}；"
              f"错因库答案 {r['library_errors']} 条，误判为漏看 {r['library_errors_judged_missed']}；"
              f"候选 {r['candidates']} 个，过门控 {r['passed']} {r['passed_roles']}，各门控拒发 {r['rejected_by_gate']}；"
              f"出的变式按角色 {r['variant_roles']}；"
              f"旧规则重放 {r['old_rule']}，其中旧门控 ③ 拒掉的按双轴重标 {r['old_gate3_now']}；"
              f"单题耗时中位 {r['median_seconds']}s，P95 {r['p95_seconds']}s，最长 {r['max_seconds']}s")
        for row in r["rows"]:
            if row.get("error") or not row.get("agree") or not row.get("variant"):
                print("   ", row)
    if out:
        Path(out).write_text(json.dumps(results, ensure_ascii=False, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main(sys.argv[1:])
