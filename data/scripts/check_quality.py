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
DROP = 0.1    # percentage points that the first candidate and the first five may lose
SLOWER = {"p50": 1.20, "p95": 1.25}; ROUNDS = 5; SENTENCES = 800

def run(tools, dicts, tsv, scheme):
    out = subprocess.run([tools, "eval-zh", f"{dicts}/zh.bin", tsv, scheme], capture_output=True, text=True)
    m = re.search(r"exact ([\d.]+)%.*?top5 ([\d.]+)%.*?p50 (\d+)us p95 (\d+)us", out.stdout)
    if out.returncode or not m: sys.exit(f"{tools} eval-zh failed:\n{out.stdout}{out.stderr}")
    return dict(zip(("first", "top5", "p50", "p95"), map(float, m.groups())))

def accuracy(a, floor, bad):
    files = {"review": a.review, "mixed": str(ROOT / "data/curated/mixed_eval.tsv")}
    with concurrent.futures.ThreadPoolExecutor(os.cpu_count()) as ex: got = list(ex.map(lambda s: run(a.tools, a.dict, files[s[0]], s[1]), SETS))
    got = {f"{f}/{s}": {k: g[k] for k in ("first", "top5")} for (f, s), g in zip(SETS, got)}
    if a.write: return got
    print("| 准确率 | 首选 | 底线 | 前五 | 底线 |\n|---|---|---|---|---|")
    for k, g in got.items():
        f = floor["accuracy"][k]; print(f"| {k} | {g['first']} | {f['first']} | {g['top5']} | {f['top5']} |")
        bad += [f"{k}：{n} {g[x]}%，低于底线 {f[x]}%" for x, n in (("first", "首选"), ("top5", "前五")) if g[x] < f[x] - DROP - 1e-6]
    if any(g[x] > floor["accuracy"][k][x] + DROP for k, g in got.items() for x in g): print("\n比底线好，可以用 `--write` 把底线提上去。")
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
