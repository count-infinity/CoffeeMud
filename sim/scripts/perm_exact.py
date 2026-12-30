#!/usr/bin/env python3
"""Stoneskin without the noise: the very same fights (perm_runs.sh's "0" files), every wound a quarter smaller. python3 sim/scripts/perm_exact.py Thief Fighter ..."""
import copy, sys, os
sys.path.insert(0, os.path.dirname(__file__)); import perm_sum as q
import json
for w in sys.argv[1:]:
    B = q.load(w, "0"); a, b, sleep, pool = {}, {}, {}, []
    for L, d in B.items():
        x = q.level(w, L, d); e = copy.deepcopy(d)
        for r in e["rows"]: r["lost"] *= .75
        y = q.level(w, L, e); z = copy.deepcopy(d)
        for r in z["rows"]: r["lost"] = min(r["lost"], 0)
        n = q.level(w, L, z)
        if x and y: a[L], b[L], sleep[L] = x["min"], y["min"], 1 - n["min"] / x["min"]
    print(f"{w:8s} 1-91 {100 * (q.whole(b) / q.whole(a) - 1):+.1f}%   by level " + " ".join(f"{L}:{100 * (b[L] / a[L] - 1):+.0f}%" for L in a) + "\n         share of the time spent on wounds " + " ".join(f"{L}:{100 * sleep[L]:.0f}%" for L in a))
    hurt = [(r["lost"], s["lost"]) for L in B for r in B[L]["rows"] for s in q.load(w, "S")[L]["rows"] if (r["name"], r["zone"]) == (s["name"], s["zone"]) and min(r["win"], s["win"]) >= 90]
    print(f"         damage in all fights with it {100 * (sum(y for _, y in hurt) / sum(x for x, _ in hurt) - 1):+.0f}% ({len(hurt)} creatures); win % over all creatures {sum(r['win'] for L in B for r in B[L]['rows']) / sum(len(B[L]['rows']) for L in B):.1f} -> {sum(r['win'] for d in q.load(w, 'S').values() for r in d['rows']) / sum(len(d['rows']) for d in q.load(w, 'S').values()):.1f}")
