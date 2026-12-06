"""零世界公开数据测试：按 sets/zero-public.json 从原始出处下载数据、整理成「标签 + 被试 + 数值特征」，逐条跑零世界。

只在云端流水线里跑（要联网下载，整理脑电要 numpy）；App 和零世界本身都不依赖 numpy。
用法：python bench/zero_public.py sets/zero-public.json 输出目录
"""

from __future__ import annotations

import csv
import hashlib
import io
import json
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request
import zipfile
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from xiwei import null  # noqa: E402

UA = {"User-Agent": "xiwei-zero-public-bench"}
SEEN: dict[str, str] = {}  # 下载过的地址 → sha256，写进结果


def get(url: str) -> bytes:
    with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=300) as r:
        body = r.read()
    SEEN[url] = hashlib.sha256(body).hexdigest()
    return body


def uci_zip(uid: int) -> zipfile.ZipFile:
    """UCI 数据页上找到原始压缩包（地址里带数据集名，不好猜），整包下载。压缩包里套压缩包的也展开。"""
    page = get(f"https://archive.ics.uci.edu/dataset/{uid}").decode("utf-8", "replace")
    link = re.search(rf"/static/public/{uid}/[^\"'\s]+?\.zip", page)
    if not link:
        raise RuntimeError(f"UCI {uid}: 数据页上没找到压缩包链接")
    return zipfile.ZipFile(io.BytesIO(get("https://archive.ics.uci.edu" + link.group(0))))


def member(z: zipfile.ZipFile, name: str) -> bytes:
    """压缩包里按文件名找（不分大小写；套着的 zip、rar 也展开找）。找不到就把包里有什么列出来。"""
    for n in z.namelist():
        if n.lower().endswith(name.lower()):
            return z.read(n)
    for n in z.namelist():
        try:
            if n.lower().endswith(".zip"):
                return member(zipfile.ZipFile(io.BytesIO(z.read(n))), name)
            if n.lower().endswith(".rar"):
                return unrar(z.read(n), name)
        except KeyError:
            continue
    raise KeyError(f"{name} 不在压缩包里：{z.namelist()[:40]}")


def unrar(body: bytes, name: str) -> bytes:
    """UCI 有几份数据是 zip 里再套 rar：交给系统里的解压工具（流水线装了 unar 和 7z）。"""
    with tempfile.TemporaryDirectory() as d:
        (Path(d) / "a.rar").write_bytes(body)
        tools = [["unar", "-q", "-o", d], ["7z", "x", "-y", f"-o{d}"], ["bsdtar", "-xf"]]
        tool = next((t for t in tools if shutil.which(t[0])), None)
        if tool is None:
            raise RuntimeError("没有能解 rar 的工具")
        subprocess.run([*tool, str(Path(d) / "a.rar"), *(["-C", d] if tool[0] == "bsdtar" else [])], check=True,
                       capture_output=True)
        hit = [f for f in Path(d).rglob("*") if f.is_file() and str(f).lower().endswith(name.lower())]
        if not hit:
            raise KeyError(f"{name} 不在 rar 里：{[f.name for f in Path(d).rglob('*')][:40]}")
        return hit[0].read_bytes()


def pd_little(spec: dict) -> null.Data:
    rows = list(csv.DictReader(io.StringIO(member(uci_zip(spec["uci_id"]), spec["member"]).decode())))
    feats = [k for k in rows[0] if k not in ("name", "status")]
    return null.make([[float(r[k]) for k in feats] for r in rows], [r["status"] for r in rows],
                     [re.search(r"_S(\d+)_", r["name"]).group(1) for r in rows])


def pd_sakar2013(spec: dict) -> null.Data:
    """train_data.txt：被试编号、26 个声学特征、UPDRS、类别。UPDRS 只有病人有，等于把答案写进特征，去掉。"""
    rows = [r for r in csv.reader(io.StringIO(member(uci_zip(spec["uci_id"]), spec["member"]).decode())) if r]
    return null.make([[float(v) for v in r[1:27]] for r in rows], [r[-1] for r in rows], [r[0] for r in rows])


def pd_sakar2018(spec: dict) -> null.Data:
    lines = member(uci_zip(spec["uci_id"]), spec["member"]).decode().splitlines()
    start = next(i for i, line in enumerate(lines) if line.startswith("id,"))  # 第一行是特征分组名
    rows = list(csv.DictReader(io.StringIO("\n".join(lines[start:]))))
    feats = [k for k in rows[0] if k not in ("id", "class")]
    return null.make([[float(r[k]) for k in feats] for r in rows], [r["class"] for r in rows], [r["id"] for r in rows])


def edf(body: bytes) -> tuple[list[str], list[float], list[np.ndarray]]:
    """最小的 EDF 读取：返回导联名、各导联采样率、各导联物理量序列（各导联采样率可以不同）。"""
    h = body[:256]
    ns, nrec, dur = int(h[252:256]), int(h[236:244]), float(h[244:252])
    f = lambda off, size: [body[256 + off * ns + i * size: 256 + off * ns + (i + 1) * size].decode().strip() for i in range(ns)]  # noqa: E731
    labels = f(0, 16)
    pmin, pmax = (np.array([float(v) for v in f(o, 8)]) for o in (104, 112))
    dmin, dmax = (np.array([float(v) for v in f(o, 8)]) for o in (120, 128))
    nsamp = [int(v) for v in f(216, 8)]
    raw = np.frombuffer(body[256 + ns * 256:], dtype="<i2")[: nrec * sum(nsamp)].reshape(nrec, sum(nsamp))
    sig, at = [], 0
    for k, n in enumerate(nsamp):
        d = raw[:, at:at + n].reshape(-1).astype(float)
        sig.append((d - dmin[k]) * (pmax[k] - pmin[k]) / (dmax[k] - dmin[k]) + pmin[k])
        at += n
    return labels, [n / dur for n in nsamp], sig


BANDS = ((1, 4), (4, 8), (8, 13), (13, 30), (30, 45))


def eegmat(spec: dict) -> null.Data:
    """每人心算时的 60 秒脑电，切成 15 段 4 秒；每段每个 EEG 导联 5 个频段的对数功率（Hann 窗 FFT）。"""
    info = list(csv.DictReader(io.StringIO(get(spec["base"] + "subject-info.csv").decode())))
    x, y, g = [], [], []
    for row in info:
        sid = row["Subject"].strip()
        labels, rates, chans = edf(get(f"{spec['base']}{sid}_2.edf"))
        keep = [i for i, name in enumerate(labels) if name.startswith("EEG") and "A2-A1" not in name]
        fs = rates[keep[0]]  # 只取 EEG 导联：心电等别的导联采样率不同，不能拿来截短
        sig = np.array([chans[i][: min(len(chans[j]) for j in keep)] for i in keep])
        win = int(4 * fs)
        freqs = np.fft.rfftfreq(win, 1 / fs)
        for s in range(min(15, sig.shape[1] // win)):
            seg = sig[:, s * win:(s + 1) * win]
            power = np.abs(np.fft.rfft((seg - seg.mean(1, keepdims=True)) * np.hanning(win), axis=1)) ** 2
            x.append([float(np.log(power[c, (freqs >= lo) & (freqs < hi)].mean())) for c in range(len(keep)) for lo, hi in BANDS])
            y.append(row["Count quality"].strip())
            g.append(sid)
    return null.make(x, y, g)


def recipe(spec: dict, kind: str) -> null.Data:
    """按公开配方现生成随机数据：特征和标签毫无关系，任何高于随机的分数都只能来自泄漏。每个样本自成一组。"""
    r = spec["recipe"]
    rng = np.random.RandomState(r["seed"])
    x = rng.standard_normal((r["n"], r["p"]))
    y = rng.choice(2, r["n"]) if kind == "sklearn" else np.repeat([0, 1], r["n"] // 2)
    return null.make(x.tolist(), [int(v) for v in y], [f"s{i}" for i in range(r["n"])])


def har(spec: dict) -> null.Data:
    z = uci_zip(spec["uci_id"])
    subj = member(z, "train/subject_train.txt").decode().split()
    act = member(z, "train/y_train.txt").decode().split()
    moving = ["1" if a in ("1", "2", "3") else "0" for a in act]  # 走路类 vs 静止类，二分类
    return null.make([[0.0]] * len(act), moving, subj)  # 只看结构：同一被试两种标签都有，组间置换不适用，应当拒跑


LOAD = {"pd-little": pd_little, "pd-sakar2013": pd_sakar2013, "pd-sakar2018": pd_sakar2018, "eegmat": eegmat,
        "sklearn-pitfall": lambda s: recipe(s, "sklearn"), "esl-7102": lambda s: recipe(s, "esl"), "har": har}


KEEP = ("verdict", "real", "nullMean", "nullSd", "p", "samples", "groups", "features")


def main() -> None:
    manifest, out = json.loads(Path(sys.argv[1]).read_text()), Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    cache: dict[str, null.Data | str] = {}
    results = []
    for run in manifest["runs"]:
        name = run["data"]
        if name not in cache:
            try:
                cache[name] = LOAD[name](manifest["datasets"][name])
            except null.Refuse as e:
                cache[name] = f"拒跑：{e}"
            except Exception as e:  # 下载或整理数据出错：记下来，接着跑别的
                cache[name] = f"数据没取到：{type(e).__name__}: {e}"
        data = cache[name]
        t0 = time.perf_counter()
        if isinstance(data, str):
            got = {"ok": False, "error": data}
        else:
            try:
                got = null.audit(data, run["split"], run["model"], run.get("worlds", 100), 0, run.get("select", "none"),
                                 run.get("k", 0))
            except null.Refuse as e:
                got = {"ok": False, "error": f"拒跑：{e}"}
        row = {**run, "seconds": round(time.perf_counter() - t0, 1),
               **({k: got[k] for k in KEEP} if got["ok"] else {"error": got["error"]})}
        if str(got.get("error", "")).startswith("数据没取到"):
            row["correct"] = None
        elif "refuse" in run:
            row["correct"] = not got["ok"]
        else:
            row["correct"] = got["ok"] and (got["verdict"] == "leak") == run["leak"]
        results.append(row)
        print(json.dumps(row, ensure_ascii=False), flush=True)
    body = json.dumps({"downloads": SEEN, "results": results}, ensure_ascii=False, indent=1)
    (out / "zero-public-results.json").write_text(body)
    print(json.dumps({"downloads": SEEN}, ensure_ascii=False), flush=True)  # 下载地址和 sha256 也进日志，方便核对出处


if __name__ == "__main__":
    main()
