#!/usr/bin/env python3
"""The days of day.py with packs in the rooms (packs.py). python3 sim/scripts/packs_day.py [class] [weapon] [packs file] [runs] [last level]   ROUGH=1: slow steps, closed exits and movement points too
Prints for: no packs, careful, careless, friends: how long, how many deaths, which levels took more than 20 minutes, and how sure each is."""
import multiprocessing, os, statistics as st, sys
sys.path.insert(0, os.path.dirname(__file__)); import day, sure
A = sys.argv[1:] + ["Thief", "found_class", "sim/data/level/packs_Thief_found.json", "6", "40"][len(sys.argv) - 1:]; ROUGH = os.environ.get("ROUGH") == "1"
def job(a):
    mode, seed = a; day.LAST = int(A[4]) + 1; day.PACKS = None if mode == "none" else A[2]; day.PACKMODE = mode; v = ("blocked",) if ROUGH else (); day.MOVES = ROUGH
    day.world = sure.world_of(v, seed); out, deaths = day.run((A[0], A[1], seed + 100, 2.4 if ROUGH else 1.2, False)); return mode, [r["minutes"] for r in out], deaths, [r["zones"] for r in out]
if __name__ == "__main__":
    last = int(A[4]); names = ["none", "careful", "careless", "friends"]; got = {n: [] for n in names}
    with multiprocessing.Pool(4) as p:
        for n, m, d, z in p.imap_unordered(job, [(n, s) for s in range(int(A[3])) for n in names]): got[n].append((m, d))
    for n, rs in got.items():
        mid = [st.median(r[0][j] for r in rs) for j in range(last)]; ok = [sum(r[0][j] <= 20 for r in rs) / len(rs) for j in range(last)]
        print(f"== {n}: {len(rs)} runs, deaths a run {sum(r[1] for r in rs) / len(rs):.1f}, hours to {last}: {sum(mid) / 60:.1f}; over 20 min (middle run): {[j + 1 for j in range(last) if mid[j] > 20]}")
        print("   " + " ".join(f"{j + 1}:{mid[j]:.0f}" + (f"({ok[j] * 100:.0f}%)" if ok[j] < 1 else "") for j in range(last)))
