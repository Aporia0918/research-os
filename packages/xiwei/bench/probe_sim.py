"""模拟作答对比实验：随机出题 vs 按期望信息增益出题，只看答案 vs 答案加「原方法还能不能用」两轴，各问 1—3 题后能否认出漏看的前提。

不是真人实验，也不衡量学习效果。学生用「误解假设」模拟：h0 每个前提都看见了；h_s 对前提 s 的改动不敏感，
改到 s 时照原题答案作答、认为原方法照用，改到别的前提时正常作答。每次作答以 ε 的概率换成字母表里另一个随机观测。
候选题与 engine.sensitivity 相同：每个前提按改动成本取前 4 种改法，过四道门控、角色为「答案变」或「同答异理」的才进题池。

用法：PYTHONPATH=. python bench/probe_sim.py 输出.json [题集.jsonl ...] [--eps 0.1]（默认 275 道公开教材留出题、ε=0.1）
"""

from __future__ import annotations

import json
import math
import random
import sys
import time
from dataclasses import dataclass
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from xiwei.engine import PER_SLOT, _trusted, cost, gate  # noqa: E402
from xiwei.method import DIFFER, FAILS, HOLDS, REASON, UNKNOWN, primary  # noqa: E402
from xiwei.operators import changes  # noqa: E402
from xiwei.read import read  # noqa: E402
from xiwei.solve import IllDefined, solve  # noqa: E402

SETS = Path(__file__).resolve().parents[1] / "sets"
FILES = ["heldout-public.jsonl", "heldout-public-2.jsonl", "heldout-public-3.jsonl", "heldout-public-4.jsonl"]
EPS, RUNS, ROUNDS, SEED = 0.1, 20, 3, 2026
STRATEGIES = {"A 随机·只看答案": (False, False), "B 随机·两轴": (False, True),
              "C 信息增益·只看答案": (True, False), "D 信息增益·两轴": (True, True)}
OK = "h0"


@dataclass(frozen=True)
class Probe:
    slot: str
    role: str  # DIFFER 或 REASON
    method: str  # 变式上原方法的真实状态：HOLDS / FAILS / UNKNOWN


def pool(p) -> list[Probe]:
    """与 sensitivity 同一口径的题池：每个前提最多 4 种改法，过门控且角色是答案变或同答异理。"""
    original = solve(p)
    _trusted(p, original)
    m, out = primary(p), []
    for s in p.slots:
        for c in sorted((c for c in changes(p) if c.slot == s.id), key=lambda c: cost(p, c))[:PER_SLOT]:
            failed, _, ax = gate(p, c, original, m)
            if not failed and ax.role in (DIFFER, REASON):
                out.append(Probe(s.id, ax.role, ax.method))
    return out


def alphabet(q: Probe, dual: bool) -> list[tuple]:
    answers = ["对", "答成原题答案", "别的错答"] if q.role == DIFFER else ["对", "别的错答"]  # 同答异理时原题答案就是对的
    methods = [HOLDS, FAILS] if dual and q.method != UNKNOWN else [None]
    return [(a, m) for a in answers for m in methods]


def predict(h: str, q: Probe, dual: bool) -> tuple:
    """假设 h 下的无失误作答。只有被改的正好是漏看的那个前提时，作答才和懂的学生不同。"""
    method = q.method if dual and q.method != UNKNOWN else None
    if h != q.slot:
        return "对", method
    return ("答成原题答案" if q.role == DIFFER else "对"), (HOLDS if method else None)


def likelihood(obs: tuple, h: str, q: Probe, dual: bool) -> float:
    n = len(alphabet(q, dual))
    return 1 - EPS if obs == predict(h, q, dual) else EPS / (n - 1)


def entropy(ps) -> float:
    return -sum(p * math.log2(p) for p in ps if p > 0)


def gain(post: dict[str, float], q: Probe, dual: bool) -> float:
    after = 0.0
    for obs in alphabet(q, dual):
        joint = {h: w * likelihood(obs, h, q, dual) for h, w in post.items()}
        total = sum(joint.values())
        after += total * entropy(v / total for v in joint.values()) if total else 0.0
    return entropy(post.values()) - after


def respond(truth: str, q: Probe, dual: bool, rng: random.Random) -> tuple:
    pred = predict(truth, q, dual)
    if rng.random() >= EPS:
        return pred
    return rng.choice([o for o in alphabet(q, dual) if o != pred])


def credit(post: dict[str, float], truth: str) -> float:
    """最大后验认定；并列时按随机挑一个的期望算分。"""
    top = max(post.values())
    best = [h for h, w in post.items() if w >= top - 1e-12]
    return 1 / len(best) if truth in best else 0.0


def session(hyps: list[str], probes: list[Probe], truth: str, smart: bool, dual: bool, rng: random.Random) -> list[float]:
    post = {h: 1 / len(hyps) for h in hyps}
    left, out = list(probes), [credit(post, truth)]
    for _ in range(ROUNDS):
        if not left:
            out.append(out[-1])
            continue
        if smart:
            scores = [gain(post, q, dual) for q in left]
            top = max(scores)
            q = rng.choice([q for q, s in zip(left, scores, strict=True) if s >= top - 1e-12])
        else:
            q = rng.choice(left)
        left.remove(q)
        obs = respond(truth, q, dual, rng)
        post = {h: w * likelihood(obs, h, q, dual) for h, w in post.items()}
        total = sum(post.values())
        post = {h: w / total for h, w in post.items()}
        out.append(credit(post, truth))
    return out


def main(out_path: str, files: list[str]) -> None:
    rng = random.Random(SEED)
    items = [json.loads(line) for f in files for line in (SETS / f).read_text(encoding="utf-8").splitlines()]
    acc = {name: [0.0] * (ROUNDS + 1) for name in STRATEGIES}
    sessions = problems = hyps_total = reason_only = with_reason = 0
    skipped: dict[str, int] = {}
    t0 = time.perf_counter()
    for i, item in enumerate(items):
        try:
            p, _ = read(item["text"])
            probes = pool(p)
        except (ValueError, IllDefined) as e:
            skipped[type(e).__name__] = skipped.get(type(e).__name__, 0) + 1
            continue
        slots = list(dict.fromkeys(q.slot for q in probes))
        if not slots:
            skipped["无可出变式"] = skipped.get("无可出变式", 0) + 1
            continue
        problems += 1
        hyps_total += len(slots)
        with_reason += any(q.role == REASON for q in probes)
        reason_only += sum(all(q.role == REASON for q in probes if q.slot == s) for s in slots)
        hyps = [OK, *slots]
        for truth in hyps:
            for _ in range(RUNS):
                sessions += 1
                for name, (smart, dual) in STRATEGIES.items():
                    for k, v in enumerate(session(hyps, probes, truth, smart, dual, rng)):
                        acc[name][k] += v
        if i % 25 == 0:
            print(f"{i}/{len(items)} {time.perf_counter() - t0:.0f}s", flush=True)
    result = {
        "说明": "模拟作答，不是真人实验；ε=失误率，每个（题，真实假设）重复 RUNS 次",
        "参数": {"ε": EPS, "RUNS": RUNS, "ROUNDS": ROUNDS, "SEED": SEED, "PER_SLOT": PER_SLOT},
        "题集": files, "题数": len(items), "进入实验的题": problems, "跳过": skipped,
        "前提假设数": hyps_total, "只能出同答异理题的前提": reason_only, "含同答异理候选的题": with_reason,
        "模拟会话数": sessions,
        "认出率": {name: [round(v / sessions, 3) for v in vs] for name, vs in acc.items()},
        "耗时秒": round(time.perf_counter() - t0, 1),
    }
    Path(out_path).write_text(json.dumps(result, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    args = sys.argv[1:]
    if "--eps" in args:
        i = args.index("--eps")
        EPS = float(args[i + 1])
        del args[i:i + 2]
        RUNS = RUNS if EPS else 5  # 不失误时结果只随出题和并列的随机性变化，重复 5 次即可
    main(args[0] if args else "probe-输出.json", args[1:] or FILES)
