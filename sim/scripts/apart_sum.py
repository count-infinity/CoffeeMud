#!/usr/bin/env python3
"""Together or apart, step 3: the answer. python3 sim/scripts/apart_sum.py [good|live] [walkers' group, e.g. Thief+Bard+Healer+Mage]
Lone in copies: from apart_copy_<class>.json: 8 s to walk to a creature, 5.5 s to hide, loot and share of a new copy (13.5 s between fights, your live copies at 60-83), 2.7 s + 4 s a round, sleep;
he leaves alone what isn't worth it. Team in copies: your live levels 10-83 (median of the four, stops cut out). On the real map: apart_days.py."""
import collections, json, os, sqlite3, statistics as st, sys
sys.path.insert(0, os.path.dirname(__file__)); from creatures import need, pays; from apart_days import heal, TEAMPAY
D = "sim/data/level/"
def copies(who, case):
    """minutes a level alone in copies he makes himself; None where he can't"""
    k = 1 if case == "good" else 2; F = {int(a): b for a, b in json.load(open(f"{D}apart_copy_{who}.json")).items()}; out = {}
    for L in range(1, 91):
        b = min(F, key=lambda q: (abs(q - L), q)); s = F[b]["sheet"]; top = s["hp"] * (1 + .02 * (L - b)); g = collections.defaultdict(list); asl = heal(L, s["con"], True)
        for r in F[b]["rows"]: g[r["level"] - b].append(r)
        best = None; deals = []
        for gap, v in g.items():
            x = pays(gap) * st.mean(r["share"] for r in v); ok = [r for r in v if r["win"] >= 97 and r["lost"] * k < .6 * top]
            if not ok or x <= 0: continue
            t = 5.5 + 2.7 + 4 * k * st.mean(r["rounds"] for r in ok) + st.mean(r["lost"] for r in ok) * k / asl * (.35 if who == "Healer" else .7); p = len(ok) / len(v)
            if who == "Healer": t += st.mean(max(0, r["mana"] - 15) for r in ok) / ((25 + (L / 12 + 5) * 1.7) / 20)
            if who == "Mage": t += 3
            deals.append((x / t, x * p, t * p))
        X = Z = 0; Z = 8 * len(g)
        for v, x, t in sorted(deals, reverse=True):
            if best is None or (X + x) / (Z + t) > X / max(Z, 1e-9): X += x; Z += t; best = 1
        out[L] = need(L) / X * Z / 60 if X else None
    return out
def live():
    """the team in copies: every member's own levels, stops over 5 minutes left out"""
    c = sqlite3.connect("file:data/coffeemud_scrape.db?mode=ro", uri=True); F = {}
    for t, s, k, i, n, l, x in c.execute("select f.started_at,f.seconds,f.kills,f.fight_id,m.name,m.level,m.xp from fights f join fight_members m using(fight_id) where f.zone='Instance of Mystery' and m.name in ('Ganymede','Ghast','Gallows','Gamble')"): F.setdefault(i, [t, s or 0, {}])[2][n] = (l, x or 0)
    F = sorted(F.values(), key=lambda f: f[0]); act, xp = collections.Counter(), collections.Counter()
    for a, b in zip(F, F[1:]):
        g = b[0] - a[0]; g = a[1] if g > 300 else g
        for n, (l, x) in a[2].items():
            if l: act[n, l] += g; xp[n, l] += x
    got = collections.defaultdict(list)
    for (n, l), x in xp.items():
        if x > .4 * need(l): got[l].append(need(l) / x * act[n, l] / 60)
    return {l: st.median(v) for l, v in got.items()}
def smooth(d, w=1): return {l: st.median([d[q] for q in range(l - w, l + w + 1) if d.get(q)]) if any(d.get(q) for q in range(l - w, l + w + 1)) else None for l in range(1, 91)}
def walked(days, group, w):
    """minutes a level on the map, the middle run; None where most runs gave up (3 hours)"""
    out = {}
    for r in range(90):
        v = [o[w][r] for o in days[group]]; out[r + 1] = st.median(x["minutes"] for x in v) if sum(x["ok"] for x in v) * 2 > len(v) else None
    return out
def low(*v): v = [x for x in v if x]; return min(v) if v else 240
def main(case, group):
    days = json.load(open(f"{D}apart_days_{case}.json")); who = group.split("+")
    real = {w: smooth(walked(days, group if group in days else w, w)) for w in who}; cop = {w: smooth(copies(w, case)) for w in who}; tr = smooth(walked(days, "team", "team")); tl = smooth(live())
    late = st.median(v for l, v in tl.items() if v and l >= 76); tl = {l: v or (late if l > 80 else None) for l, v in tl.items()}; f = lambda v: "   -" if v is None else f"{v:4.0f}"
    print(f"case {case}; minutes a level: map | copies\n lvl  " + " | ".join(f"{w:^9}" for w in who) + " | four: map, copies (live)")
    for l in range(1, 91, 3): print(f"{l:4d}  " + " | ".join(f"{f(real[w][l])} {f(cop[w][l])}" for w in who) + f" | {f(tr[l])} {f(tl[l])}")
    for name, sep, tog in (("without copies", {w: {l: low(real[w][l]) for l in range(1, 91)} for w in who}, {l: low(tr[l]) for l in range(1, 91)}), ("copies only", {w: {l: low(cop[w][l]) for l in range(1, 91)} for w in who}, {l: low(tl[l]) for l in range(1, 91)}),
                           ("either, whichever is quicker", {w: {l: low(real[w][l], cop[w][l]) for l in range(1, 91)} for w in who}, {l: low(tr[l], tl[l]) for l in range(1, 91)})):
        H = {w: sum(sep[w].values()) / 60 for w in who}; plan = sorted((max(sum(sep[w][l] for l in range(1, X)) for w in who) / 60 + sum(tog[l] for l in range(X, 91)) / 60, X) for X in range(1, 92)); g = sum(tog.values()) / 60
        print(f"== {name}: together all the way {g:.0f} h; apart all the way " + ", ".join(f"{w} {h:.0f}" for w, h in H.items()) + f" h; best: apart to level {plan[0][1]}, then together: {plan[0][0]:.0f} h for all four; within 3 h of that: joining at {min(x for h, x in plan if h < plan[0][0] + 3)}-{max(x for h, x in plan if h < plan[0][0] + 3)}")
        for a, b in ((1, 20), (21, 40), (41, 60), (61, 90)): print(f"     levels {a}-{b}: together {sum(tog[l] for l in range(a, b + 1)) / 60:.0f} h; " + ", ".join(f"{w} {sum(sep[w][l] for l in range(a, b + 1)) / 60:.0f}" for w in who))
if __name__ == "__main__": main(*(sys.argv[1:] + ["live", "Thief+Bard+Healer+Mage"][len(sys.argv) - 1:])[:2])
