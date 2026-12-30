#!/usr/bin/env python3
"""How fast could a level be if fighting were no problem? A thief who kills everything up to REACH levels above him with one stab and no wound, walked by day.py.
python3 sim/scripts/floor.py [last level] [runs] [reaches]   What is left over 20 minutes here no training or gear can mend: only other creatures, other routes or faster steps."""
import json, multiprocessing, os, statistics as st, sys
sys.path.insert(0, os.path.dirname(__file__)); import day, sure
def job(a):
    reach, seed, hard, last = a; v = ("blocked", "slow", "picky") if hard else (); real = day.world
    def world(c, w):
        home, ex, zone, area, mobs, F = sure.world_of(v, seed)(c, w); out = {}
        for L in range(1, last + 1):
            s = dict(F[min(F, key=lambda q: abs(q - L))]["sheet"]); s["hp"] = 1000; rows = []
            for m in mobs:
                lv = sorted(m["seen"], key=lambda x: x["level"])[len(m["seen"]) // 2]["level"]
                if -6 <= lv - L <= reach: rows.append(dict(name=m["name"], zone=m["zone"], level=lv, win=100, rounds=.4, lost=0))
            out[L] = dict(sheet=s, rows=rows)
        return home, ex, zone, area, mobs, out
    day.LAST = last + 1; day.world = world
    try: return (reach, hard), [r["minutes"] for r in day.run(("Thief", "crafted", seed + 100, 2.4 if hard else 1.2, False))[0]]
    finally: day.world = real
if __name__ == "__main__":
    A = sys.argv[1:]; last = int(A[0]) if A else 54; runs = int(A[1]) if len(A) > 1 else 3; reaches = [int(x) for x in (A[2] if len(A) > 2 else "2,6,12,20").split(",")]
    got = {}
    with multiprocessing.Pool(4) as p:
        for k, m in p.imap_unordered(job, [(r, s, h, last) for s in range(runs) for r in reaches for h in (False, True)]): got.setdefault(k, []).append(m)
    for h in (False, True):
        print("with everything that can go wrong" if h else "\nas before"); print("level " + " ".join(f"{j + 1:3d}" for j in range(16, last)))
        for r in reaches: print(f"+{r:<4d} " + " ".join(f"{st.median(x[j] for x in got[(r, h)]):3.0f}" for j in range(16, last)))
