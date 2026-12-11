"""平行零世界：结构保持的组间置换检验（v14 核心算法三）。

学生的「预处理—训练—评估」流水线在真实标签上跑一次，再在 B 个零世界里各跑一次。零世界的做法是：
每组（被试）只有一个标签，把组和标签的对应关系整体打乱，ỹᵢ = Y_G[π(gᵢ)]，组内结构原样保留。
零世界里没有真实信号，分数本该在 0.5 附近；均值明显偏高，说明分数里有不来自标签的东西（典型是同一被试的样本
同时出现在训练和测试里），不管 p 值多少都报泄漏。

除了样本划分，计划书点名的另一种泄漏是特征选择：在切分之前用全部数据（含测试集的标签）挑特征。
select="all" 模拟这种写法，select="fold" 是正确写法（只在训练折里挑）。零世界里同样每次重新挑，所以泄漏会把零世界也抬高。

为了在手机上跑得动：交叉验证的切分、标准化和近邻都和标签无关，只算一次；每个零世界只重算和标签有关的那一小步
（挑特征只用每组的特征和与平方和，按组汇总即可）。只用标准库，不依赖 numpy / scikit-learn。
"""

from __future__ import annotations

import csv
import io
import math
import random
from dataclasses import dataclass, replace

FOLDS = 5
NEIGHBORS = 5
LEAK_LINE = 0.55  # 二分类 AUC 的零世界均值超过它就报泄漏（v14 2.3 双判据）
MAX_WORK = 30_000_000  # 近邻要比所有样本对：n²·d 超过它就只让用类中心
SELECTS = ("none", "fold", "all")  # 不挑特征 / 只在训练折里挑（正确）/ 切分前用全部数据挑（泄漏）
LABELS = ("label", "y", "标签", "class")
GROUPS = ("group", "subject", "g", "组", "被试", "group_id", "subject_id")


class Refuse(ValueError):
    """数据不满足组间置换的前提：说清楚为什么不跑，而不是给一个不可信的数。"""


@dataclass(frozen=True)
class Data:
    x: list[list[float]]
    y: list[int]
    g: list[str]
    names: tuple[str, str]  # 两类原来的标签值，0 和 1 各对应哪个
    group: str = "subject"  # 组号列在表头里叫什么，审计摘要里照写

    @property
    def groups(self) -> list[str]:
        return sorted(set(self.g))


def load(text: str) -> Data:
    """CSV：一列标签、一列组号，其余全是数值特征。缺组号就拒跑，因为没有组就谈不上组间泄漏。"""
    rows = list(csv.reader(io.StringIO(text.strip())))
    if len(rows) < 3:
        raise Refuse("表里至少要有表头和两行数据")
    head = [h.strip() for h in rows[0]]
    low = [h.lower() for h in head]
    yi = next((low.index(n) for n in LABELS if n in low), None)
    gi = next((low.index(n) for n in GROUPS if n in low), None)
    if yi is None:
        raise Refuse(f"没找到标签列，请把它命名为 {' / '.join(LABELS)} 之一")
    if gi is None:
        raise Refuse("没找到组号列（被试编号）。没有组号就无法判断同一被试是否跨了训练和测试，零世界不跑")
    cols = [i for i in range(len(head)) if i not in (yi, gi)]
    try:
        x = [[float(r[i]) for i in cols] for r in rows[1:] if r]
    except (ValueError, IndexError) as e:
        raise Refuse(f"特征列里有非数字或缺格（{e}）") from None
    raw = [r[yi].strip() for r in rows[1:] if r]
    return replace(make(x, raw, [r[gi].strip() for r in rows[1:] if r]), group=head[gi])


def make(x: list[list[float]], raw: list, g: list[str]) -> Data:
    names = sorted({str(v) for v in raw})
    if len(names) != 2:
        raise Refuse(f"零世界目前只做二分类，这份数据有 {len(names)} 类标签")
    y = [names.index(str(v)) for v in raw]
    label: dict[str, int] = {}
    for gi, yi in zip(g, y, strict=True):
        if label.setdefault(gi, yi) != yi:
            raise Refuse(f"组 {gi} 里有两种标签。组间置换要求每组一个标签；组内标签不一致时应改用组内置换")
    if min(sum(1 for v in label.values() if v == c) for c in (0, 1)) < 2:
        raise Refuse("每一类至少要有两组，否则按组切分后测试集里只剩一类")
    if not x or not x[0] or len({len(r) for r in x}) != 1:
        raise Refuse("每一行的特征个数要一样，而且至少有一列特征")
    return Data(x, y, g, (names[0], names[1]))


def demo(signal: float = 0.0, seed: int = 0, subjects: int = 12, trials: int = 16, features: int = 16) -> Data:
    """脑电式合成数据：每个被试有自己的「指纹」（比任何真实效应都大），每个被试只有一个标签。signal 是真实效应量。"""
    r = random.Random(seed)
    x, y, g = [], [], []
    for s in range(subjects):
        label = s % 2
        print_ = [r.gauss(0, 1.5) for _ in range(features)]
        for _ in range(trials):
            x.append([print_[j] + r.gauss(0, 1) + (signal * label if j < 4 else 0) for j in range(features)])
            y.append(label)
            g.append(f"S{s + 1:02d}")
    return Data(x, y, g, ("0", "1"))


def _folds(d: Data, split: str, r: random.Random) -> list[list[int]]:
    """样本级：随机打散后等分；按组：整组分到样本最少的那一折（GroupKFold 的分法）。"""
    n = len(d.y)
    if split == "sample":
        order = list(range(n))
        r.shuffle(order)
        return [order[k::FOLDS] for k in range(FOLDS)]
    size: dict[str, int] = {}
    for gi in d.g:
        size[gi] = size.get(gi, 0) + 1
    k = min(FOLDS, len(size))
    where, load_ = {}, [0] * k
    for gi in sorted(size, key=lambda t: (-size[t], t)):
        f = load_.index(min(load_))
        where[gi], load_[f] = f, load_[f] + size[gi]
    return [[i for i in range(n) if where[d.g[i]] == f] for f in range(k)]


def _standardize(x: list[list[float]], train: list[int]) -> list[list[float]]:
    """只用训练折的均值和标准差（不看标签），整张表一起换算。"""
    m = len(x[0])
    mu = [sum(x[i][j] for i in train) / len(train) for j in range(m)]
    sd = [math.sqrt(sum((x[i][j] - mu[j]) ** 2 for i in train) / len(train)) or 1.0 for j in range(m)]
    return [[(v - mu[j]) / sd[j] for j, v in enumerate(row)] for row in x]


Stats = dict[str, tuple[int, list[float], list[float]]]  # 每组：样本数、特征和、特征平方和


def _stats(z: list[list[float]], rows: list[int], g: list[str]) -> Stats:
    out: Stats = {}
    for i in rows:
        c, s, q = out.get(g[i], (0, [0.0] * len(z[i]), [0.0] * len(z[i])))
        out[g[i]] = (c + 1, [a + b for a, b in zip(s, z[i], strict=True)], [a + b * b for a, b in zip(q, z[i], strict=True)])
    return out


def _pick(st: Stats, label: dict[str, int], k: int) -> list[int]:
    """按标准化均值差挑前 k 个特征：|两类均值之差| / 总标准差。只要每组的和与平方和，零世界里重算很便宜。"""
    m = len(next(iter(st.values()))[1])
    n, s, q = [0, 0], [[0.0] * m, [0.0] * m], [0.0] * m
    for gi, (c, sg, qg) in st.items():
        y = label[gi]
        n[y] += c
        s[y] = [a + b for a, b in zip(s[y], sg, strict=True)]
        q = [a + b for a, b in zip(q, qg, strict=True)]
    tot = n[0] + n[1]
    gap = []
    for j in range(m):
        var = q[j] / tot - ((s[0][j] + s[1][j]) / tot) ** 2
        gap.append(abs(s[1][j] / max(n[1], 1) - s[0][j] / max(n[0], 1)) / math.sqrt(var or 1.0))
    return sorted(range(m), key=lambda j: -gap[j])[:k]


@dataclass(frozen=True)
class _Fold:
    test: list[int]
    z: list[list[float]]  # 这一折标准化后的整张表
    sums: Stats  # 训练折里每组的样本数、特征和、平方和（算类中心、在折内挑特征用）
    near: list[list[int]]  # 每个测试样本在训练折里的近邻（不看标签）


def _prepare(d: Data, split: str, model: str, seed: int) -> list[_Fold]:
    folds = _folds(d, split, random.Random(seed))
    out = []
    for test in folds:
        held = set(test)
        train = [i for i in range(len(d.y)) if i not in held]
        z = _standardize(d.x, train)
        sums = _stats(z, train, d.g)
        near = []
        if model == "knn":
            for t in test:
                dist = sorted(train, key=lambda i, t=t: sum((a - b) ** 2 for a, b in zip(z[i], z[t], strict=True)))
                near.append(dist[:NEIGHBORS])
        out.append(_Fold(test, z, sums, near))
    return out


def _auc(score: list[float], y: list[int]) -> float:
    """Mann–Whitney：正类得分高于负类的概率，平分算一半。"""
    order = sorted(range(len(y)), key=lambda i: score[i])
    rank = [0.0] * len(y)
    i = 0
    while i < len(order):
        j = i
        while j + 1 < len(order) and score[order[j + 1]] == score[order[i]]:
            j += 1
        for k in range(i, j + 1):
            rank[order[k]] = (i + j) / 2 + 1
        i = j + 1
    pos = sum(y)
    neg = len(y) - pos
    return (sum(rank[i] for i in range(len(y)) if y[i]) - pos * (pos + 1) / 2) / (pos * neg)


def _score(d: Data, folds: list[_Fold], label: dict[str, int], model: str, select: str = "none",
           whole: Stats | None = None, k: int = 0) -> float:
    """在给定的组标签下跑一遍交叉验证，返回合并所有测试折得分后的 AUC。whole 是全部数据按组的统计（select="all" 用）；
    k 是挑几个特征（0 表示四分之一）。"""
    y = [label[gi] for gi in d.g]
    score = [0.0] * len(y)
    k = min(k, len(d.x[0])) if k > 0 else max(2, len(d.x[0]) // 4)
    early = _pick(whole, label, k) if select == "all" and whole else None  # 泄漏写法：切分前就用了全部标签
    for f in folds:
        if model == "knn":
            for t, near in zip(f.test, f.near, strict=True):
                score[t] = sum(y[i] for i in near) / len(near)
            continue
        cols = early or (_pick(f.sums, label, k) if select == "fold" else range(len(f.z[0])))
        cent = []
        for c in (0, 1):
            n = sum(cnt for gi, (cnt, _, _) in f.sums.items() if label[gi] == c)
            cent.append([sum(s[j] for gi, (_, s, _) in f.sums.items() if label[gi] == c) / n if n else 0.0 for j in cols])
        for t in f.test:
            zt = [f.z[t][j] for j in cols]
            score[t] = sum((a - b) ** 2 for a, b in zip(zt, cent[0], strict=True)) - sum(
                (a - b) ** 2 for a, b in zip(zt, cent[1], strict=True))
    return _auc(score, y)


def audit(d: Data, split: str = "group", model: str = "knn", worlds: int = 100, seed: int = 0, select: str = "none",
          k: int = 0) -> dict:
    """真实世界跑一次，零世界跑 worlds 次。split：sample（样本级随机）或 group（按组）；model：knn 或 centroid；
    select：none / fold / all（见模块说明），k 是学生流水线里挑的特征个数（0 表示四分之一）。
    挑特征只配类中心模型：近邻每换一组特征都要重算，手机上跑不动。"""
    if split not in ("sample", "group") or model not in ("knn", "centroid") or select not in SELECTS:
        raise Refuse("切分方式只能是 sample 或 group，模型只能是 knn 或 centroid，挑特征只能是 none、fold 或 all")
    if select != "none" and model == "knn":
        raise Refuse("挑特征的流水线请用类中心模型：近邻模型每个零世界都要重算距离，手机上算不完")
    if model == "knn" and len(d.y) ** 2 * len(d.x[0]) > MAX_WORK:
        raise Refuse("数据太大，手机上算不完近邻；请改用类中心模型，或在电脑上用命令行跑")
    folds = _prepare(d, split, model, seed)
    whole = _stats(_standardize(d.x, list(range(len(d.y)))), list(range(len(d.y))), d.g) if select == "all" else None
    truth = {gi: yi for gi, yi in zip(d.g, d.y, strict=True)}
    real = _score(d, folds, truth, model, select, whole, k)
    r = random.Random(seed + 1)
    groups = d.groups
    labels = [truth[gi] for gi in groups]
    null = []
    for _ in range(worlds):
        r.shuffle(labels)
        null.append(_score(d, folds, dict(zip(groups, labels, strict=True)), model, select, whole, k))
    mean = sum(null) / len(null)
    sd = math.sqrt(sum((v - mean) ** 2 for v in null) / len(null))
    p = (1 + sum(v >= real for v in null)) / (worlds + 1)
    verdict = "leak" if mean > LEAK_LINE else "pass" if p < 0.05 else "nosignal"
    return {"ok": True, "verdict": verdict, "real": round(real, 4), "null": [round(v, 4) for v in null],
            "nullMean": round(mean, 4), "nullSd": round(sd, 4), "p": round(p, 4), "worlds": worlds,
            "split": split, "model": model, "select": select, "k": k,
            "samples": len(d.y), "groups": len(groups), "features": len(d.x[0]), "group": d.group,
            "classes": list(d.names), "text": explain(verdict, split, select, mean, real, p),
            "badge": badge(verdict, split, model, select, worlds, mean, sd, real, p)}


SPLIT = {"sample": "样本级随机切分", "group": "按被试分组切分"}
MODEL = {"knn": "5 近邻", "centroid": "最近类中心"}
SELECT = {"none": "", "fold": " · 折内挑特征", "all": " · 切分前挑特征"}


def explain(verdict: str, split: str, select: str, mean: float, real: float, p: float) -> str:
    if verdict == "leak":
        why = "同一被试的样本同时出现在训练和测试里，模型认的是人，不是标签" if split == "sample" else \
            "特征是在切分前用全部数据（含测试集标签）挑的，测试集的答案提前漏进了流水线" if select == "all" else \
            "按组切分后零世界仍偏高，检查预处理或特征是否在切分前用到了标签"
        return f"泄漏警报：零世界里标签是打乱的，流水线仍拿到平均 AUC {mean:.2f}（随机应在 0.50 附近）。{why}。"
    if verdict == "pass":
        return f"通过：零世界平均 AUC {mean:.2f}，接近随机；真实 AUC {real:.2f}，100 个零世界里很少有这么高（p = {p:.2f}）。"
    return f"没有泄漏，但真实 AUC {real:.2f} 和零世界分不开（p = {p:.2f}），还不能说模型学到了标签。"


def badge(verdict: str, split: str, model: str, select: str, worlds: int, mean: float, sd: float, real: float,
          p: float) -> dict:
    """可贴进课程报告的审计徽章：只放复现这次审计需要的数。"""
    title = {"leak": "未通过 · 疑似泄漏", "pass": "通过 · 未见泄漏", "nosignal": "未见泄漏 · 信号不显著"}[verdict]
    return {"title": f"析微零世界审计：{title}", "lines": [
        f"{SPLIT[split]} · {MODEL[model]}{SELECT[select]} · 零世界 {worlds} 个（组间置换）",
        f"零世界 AUC {mean:.2f} ± {sd:.2f} · 真实 AUC {real:.2f} · p = {p:.3f}",
        f"判据：零世界均值 > {LEAK_LINE} 即报泄漏，不看 p 值"]}


def main() -> None:
    """桌面端：python -m xiwei.null 数据.csv [--split sample|group] [--model knn|centroid] [--select none|fold|all]
    [--worlds 100]。"""
    import argparse
    import json

    a = argparse.ArgumentParser(description="平行零世界：组间置换检验数据泄漏")
    a.add_argument("csv")
    a.add_argument("--split", default="group", choices=("sample", "group"))
    a.add_argument("--model", default="knn", choices=("knn", "centroid"))
    a.add_argument("--worlds", type=int, default=100)
    a.add_argument("--select", default="none", choices=SELECTS)
    a.add_argument("--k", type=int, default=0, help="挑几个特征（0 表示四分之一）")
    o = a.parse_args()
    with open(o.csv, encoding="utf-8") as f:
        try:
            r = audit(load(f.read()), o.split, o.model, o.worlds, select=o.select, k=o.k)
        except Refuse as e:  # 拒跑是正常结论，不是程序出错
            r = {"ok": False, "error": f"拒跑：{e}"}
    print(json.dumps({k: v for k, v in r.items() if k != "null"}, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
