#!/usr/bin/env python3
"""What each low-level decision is worth, one at a time and all together, on the same days: the opener's time, the pause after a kill, the step, how far ahead he plans.
python3 sim/scripts/levers.py [weapon] [runs] [first] [last]   uses the fights of class_fights.py (stab after waiting), so only the times change here, not the damage (ONLY="as before,all three": just those)."""
import multiprocessing, os, statistics as st, sys
sys.path.insert(0, os.path.dirname(__file__)); import day, sure
LEVERS = {"as before": {}, "stab sooner (6 -> 3 s)": dict(open=3), "loot faster (4 -> 2 s)": dict(after=2), "walk 0.5 s a step": dict(step=.5), "all three": dict(open=3, after=2, step=.5)}
NAMES = os.environ["ONLY"].split(",") if os.environ.get("ONLY") else list(LEVERS)
def job(a):
    name, seed, weapon, lo, hi, hard = a; v = LEVERS[name]; real = sure.world_of(("blocked", "picky") if hard else (), seed); o = v.get("open", 6)
    def world(c, w):
        *x, F = real(c, w)
        for f in F.values():
            for r in f["rows"]: r["open"] = o
        return *x, F
    day.world, day.AFTER, day.FIRST, day.LAST = world, v.get("after", 4), lo, hi + 1
    return (name, hard), [r["minutes"] for r in day.run(("Thief", weapon, seed + 100, v.get("step", 1.2) * (1.6 if hard else 1), False))[0]]
if __name__ == "__main__":
    A = sys.argv[1:] + ["found", "3", "24", "50"][len(sys.argv) - 1:]; weapon, runs, lo, hi = A[0], int(A[1]), int(A[2]), int(A[3]); got = {}
    with multiprocessing.Pool(3) as p:
        for k, m in p.imap_unordered(job, [(n, s, weapon, lo, hi, h) for s in range(runs) for n in NAMES for h in (False, True)]): got.setdefault(k, []).append(m)
    for h in (False, True):
        print(f"\n{weapon}, " + ("with things going wrong (closed exits, a third of the kinds left alone, steps 60% slower)" if h else "as before")); print(" " * 24 + " ".join(f"{l:3d}" for l in range(lo, hi + 1)))
        for n in NAMES: print(f"{n:24s}" + " ".join(f"{st.median(x[j] for x in got[(n, h)]):3.0f}" for j in range(hi - lo + 1)))
