#!/usr/bin/env python3
"""The team's plan from 1 to 91: minutes a level on the map (apart_days_live<OUT>.json) and in instance copies (apart_copy_team<OUT>.json, times as seen live), and whichever is quicker.
python3 sim/scripts/team_plan.py [other seconds between two kills in copies, live 17.3]"""
import collections, json, statistics as st, sys
sys.path.insert(0, "sim/scripts"); from creatures import need, pays; from apart_sum import live, smooth
D, OTHER = "sim/data/level/", float(sys.argv[1]) if len(sys.argv) > 1 else 17.3
def copies(o, bard, slow=2):
    F = {int(a): b for a, b in json.load(open(f"{D}apart_copy_team{o}.json")).items()}; out = {}
    for L in range(1, 91):
        a = max((k for k in F if k <= L), default=min(F)); b = min((k for k in F if k >= L), default=max(F)); m = []
        for k in {a, b}:
            r = F[k]["rows"]; x = sum(pays(q["level"] - k) for q in r) / len(r) * 129 / 4 * (1.1 if bard else 1) / 94; t = OTHER + 2.7 + 4 * slow * st.mean(q["rounds"] for q in r); m.append((abs(L - k), t / x))
        w = sum(d for d, _ in m); out[L] = need(L) / 60 * (m[0][1] if w == 0 or len(m) == 1 else sum((w - d) / w * v for d, v in m))
    return out
def walked(o):
    v = [r["team"] for r in json.load(open(f"{D}apart_days_live{o}.json"))["team"]]; z = {}
    for q in v:
        for r in q:
            for a, n in r["zones"]: z.setdefault(r["level"], collections.Counter())[a] += n
    return smooth({l: st.median(q[l - 1]["minutes"] for q in v) if sum(q[l - 1]["ok"] for q in v) * 2 > len(v) else None for l in range(1, 91)}), z
if __name__ == "__main__":
    tl = smooth(live()); R = {}; c = copies("_TBHE0", 1); k = st.median(tl[l] / c[l] for l in range(45, 81) if tl[l]); print(f"copies as reckoned x {k:.2f} = as your team really did at 45-80")
    for name, o, b in (("THED swings only", "_THED0", 0), ("THED + Lightning", "_THED", 0), ("THED + Lightning + permanents", "_THEDp", 0), ("TBHE swings only", "_TBHE0", 1), ("TBHE + Lightning", "_TBHE", 1)):
        c = {l: v * k for l, v in copies(o, b).items()}; w, z = walked(o); R[name] = (w, c, z); best = {l: min(x for x in (w[l], c[l]) if x) for l in w}
        print(f"{name:30s} map {sum(v or 180 for v in w.values()) / 60:4.0f} h  copies {sum(c.values()) / 60:4.0f} h  the quicker {sum(best.values()) / 60:4.0f} h | " + " ".join(f"{a}-{a + 9}: {st.mean(best[l] for l in range(a, a + 10)):.0f}" for a in range(1, 91, 10)))
    print("copies, today's team: live / the sum"); print(" ".join(f"{l}:{tl[l]:.0f}/{R['TBHE swings only'][1][l]:.0f}" for l in range(37, 91, 4) if tl[l]))
    w, c, z = R["THED + Lightning + permanents"]
    for a in range(1, 91, 5):
        q = sum((z.get(l, collections.Counter()) for l in range(a, a + 5)), collections.Counter()); print(f"{a:2d}-{a + 4:2d} map {st.mean(w[l] or 180 for l in range(a, a + 5)):4.0f} copies {st.mean(c[l] for l in range(a, a + 5)):4.0f}  " + ", ".join(f"{n} {100 * k // sum(q.values())}%" for n, k in q.most_common(4)))
