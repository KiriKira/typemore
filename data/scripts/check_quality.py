#!/usr/bin/env python3
"""Stops a change that makes the Chinese engine worse or slower. Prints what it measured, as Markdown for GITHUB_STEP_SUMMARY.

  check_quality.py TOOLS DICT REVIEW.tsv                    accuracy against data/quality.json
  check_quality.py TOOLS DICT REVIEW.tsv --than TOOLS DICT  and speed against another build on the same machine
  check_quality.py TOOLS DICT REVIEW.tsv --write            take what comes out now as the new floor

REVIEW.tsv is made by review_eval.py. Accuracy is the same on every machine, so its floor is tight. Time is not, so the two
builds take turns, the fastest run of each counts, and what looks slower is measured a second time before it is believed."""
import argparse, concurrent.futures, hashlib, json, os, pathlib, re, subprocess, sys, tempfile

ROOT = pathlib.Path(__file__).resolve().parents[2]; FLOOR = ROOT / "data/quality.json"
SETS = [("review", "full"), ("review", "t9"), ("review", "flypy"), ("mixed", "full")]
LEARN = {"learn/sentences": 0, "learn/pieces": 3}    # written by somebody the engine learns from: sentence by sentence, and in pieces of up to three characters
NAMES = {"first": "首选", "top5": "前五", "once": "选一次就排第一"}
DROP = {"first": 0.1, "top5": 0.1, "once": 2}    # percentage points that may be lost
SLOWER = {"p50": 1.20, "p95": 1.25}; ROUNDS = 5; SENTENCES = 800

def run(tools, dicts, tsv, scheme):
    out = subprocess.run([tools, "eval-zh", f"{dicts}/zh.bin", tsv, scheme], capture_output=True, text=True)
    m = re.search(r"exact ([\d.]+)%.*?top5 ([\d.]+)%.*?p50 (\d+)us p95 (\d+)us", out.stdout)
    if out.returncode or not m: sys.exit(f"{tools} eval-zh failed:\n{out.stdout}{out.stderr}")
    return dict(zip(("first", "top5", "p50", "p95"), map(float, m.groups())))

def learn(tools, dicts, tsv, most):
    out = subprocess.run([tools, "eval-learn", f"{dicts}/zh.bin", tsv, "full", str(most)], capture_output=True, text=True)
    m = re.search(r"learning ([\d.]+)%.*?first ([\d.]+)%", out.stdout)
    if out.returncode or not m: sys.exit(f"{tools} eval-learn failed:\n{out.stdout}{out.stderr}")
    return dict(zip(("first", "once"), map(float, m.groups())))

def accuracy(a, floor, bad):
    files = {"review": a.review, "mixed": str(ROOT / "data/curated/mixed_eval.tsv")}
    with concurrent.futures.ThreadPoolExecutor(os.cpu_count()) as ex:
        runs = {k: ex.submit(learn, a.tools, a.dict, a.review, n) for k, n in LEARN.items()} | {f"{f}/{s}": ex.submit(run, a.tools, a.dict, files[f], s) for f, s in SETS}
        got = {k: {x: v for x, v in runs[k].result().items() if x in DROP} for k in [f"{f}/{s}" for f, s in SETS] + list(LEARN)}
    if a.write: return got
    for title, second, keys in (("准确率", "top5", [k for k in got if k not in LEARN]), ("边打边学", "once", list(LEARN))):
        print(f"| {title} | 首选 | 底线 | {NAMES[second]} | 底线 |\n|---|---|---|---|---|")
        for k in keys:
            g, f = got[k], floor["accuracy"][k]; print(f"| {k} | {g['first']} | {f['first']} | {g[second]} | {f[second]} |")
            bad += [f"{k}：{NAMES[x]} {g[x]}%，低于底线 {f[x]}%" for x in g if g[x] < f[x] - DROP[x] - 1e-6]
        print()
    if any(g[x] > floor["accuracy"][k][x] + DROP[x] for k, g in got.items() for x in g): print("比底线好，可以用 `--write` 把底线提上去。")
    return got

def speed(a, bad):
    with tempfile.NamedTemporaryFile("w", suffix=".tsv", encoding="utf-8") as t:
        t.writelines(open(a.review, encoding="utf-8").readlines()[:SENTENCES]); t.flush()
        print("\n| 每键耗时（微秒） | 现在 p50 | 之前 p50 | 现在 p95 | 之前 p95 |\n|---|---|---|---|---|")
        for scheme in ("full", "t9", "flypy"):
            best = [{}, {}]
            for again in range(2):
                for _ in range(ROUNDS):
                    for b, (tools, dicts) in zip(best, ((a.tools, a.dict), a.than)):
                        for k, v in run(tools, dicts, t.name, scheme).items():
                            if k in SLOWER: b[k] = min(b.get(k, v), v)
                slow = [k for k, m in SLOWER.items() if best[0][k] > best[1][k] * m]
                if not slow: break
            new, old = best; print(f"| {scheme} | {new['p50']:.0f} | {old['p50']:.0f} | {new['p95']:.0f} | {old['p95']:.0f} |")
            bad += [f"{scheme}：{k} 从 {old[k]:.0f} 变成 {new[k]:.0f} 微秒，超过 {SLOWER[k]} 倍" for k in slow]

p = argparse.ArgumentParser(); p.add_argument("tools"); p.add_argument("dict"); p.add_argument("review"); p.add_argument("--than", nargs=2); p.add_argument("--write", action="store_true"); a = p.parse_args()
sha = hashlib.sha256(open(a.review, "rb").read()).hexdigest(); floor = {} if a.write else json.loads(FLOOR.read_text()); bad = []
if not a.write and sha != floor["review"]: sys.exit("评测句和定底线时用的不一样，准确率没法比。见 data/scripts/review_eval.py 开头的用法")
got = accuracy(a, floor, bad)
if a.write: FLOOR.write_text(json.dumps({"review": sha, "accuracy": got}, indent=2) + "\n"); print(FLOOR.read_text()); sys.exit()
if a.than: speed(a, bad)
for b in bad: print(f"::error::{b}", file=sys.stderr)
print("\n" + ("**没有通过**：" + "；".join(bad) if bad else "通过")); sys.exit(bool(bad))
