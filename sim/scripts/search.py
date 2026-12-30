#!/usr/bin/env python3
"""Layer 3 of sim/LEVELING-PLAN.md: the wide search for a thief. Every STAGE levels each build still alive branches on where its trains go; every branch fights the real
creatures near its level in the engine, taking the quicker opener for each kind, and day.py walks the level. The best KEEP by minutes so far go on, and the best of each main attribute besides,
so that a slow start that pays later isn't dropped at once.
PORTS=8771,8772,8773 python3 sim/scripts/search.py [found|crafted] [first level] [last level]   -> sim/data/level/search_<weapon>.json
OPEN, by the game's own times: out of a fight a skill takes 0.4 s (DEFABLETIME 0.10), hiding fails 10% more often for each level the creature is above him, and Sneak Attack
(+25% damage) counts from the next tick, so waiting for it costs 4 s more."""
import json, multiprocessing, os, statistics as st, sys, time
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as C, day
STAGE, KEEP, SEEDS, KINDS = 3, 5, 3, 130
D, S, K, W = "DEXTERITY", "STRENGTH", "CONSTITUTION", "WISDOM"; TOP = {D: 24, S: 18, K: 18, W: 18}
WAYS = {"dex": (D, S, K), "str": (S, D, K), "con": (K, D, S), "wis": (W, D, S, K), "health": ()}
WAIT, NOW, HIT = C.STAB, dict(C.STAB, opener=["backstab $t"]), dict(opener=["wait", "kill $t"], fx=["Thief_Hide"])
MOBS = None
def grow(b, way, to):
    """b: dict(at=level, s=stats, hp, t=trains left, known, trace=[stats at each level]) -> the same a few levels on, trains spent this way"""
    b = dict(b, s=dict(b["s"]), known=list(b["known"]), trace=list(b["trace"]), path=b["path"] + [way]); c = C.CLS["Thief"]
    while b["at"] < to:
        b["trace"].append(dict(b["s"])) if b["at"] else None; b["at"] += 1; first = b["at"] == 1; b["t"] += (c["trains"] if first else 1) + (c["practices"] if first else b["s"][W] // 6 + c["bonus"]) / 14
        for at, k in c["skills"]:
            if at <= b["at"] and k not in b["known"] and b["t"] >= 1: b["known"].append(k); b["t"] -= 1
        while len(b["known"]) == sum(at <= b["at"] for at, k in c["skills"]):
            a = next((x for x in WAYS[way] if b["s"][x] < TOP[x]), None); now = b["s"][a] + (1 if a == D else -1 if a == K else 0) if a else 0; cost = 1 if now < 18 else 2 if now < 22 else 3
            if b["t"] < cost: break
            b["t"] -= cost
            if a: b["s"][a] += 1
            else: b["hp"] += 10
    return b
def build_of(b): return lambda cls, l: ((b["trace"] + [b["s"]])[l - 1], b["hp"], b["known"])
def fights(port, b, weapon):
    L = b["at"]; make = lambda: C.hero(port, "Thief", L, weapon, build=build_of(b)); i, sheet, _ = make(); prof = min(100, 50 + L); rows = []; asl = day.heal(L, sheet["con"], True) / 20
    for n, m, v in C.prey(MOBS, L)[:KINDS]:
        t = dict(kind="observed", level=v["level"], name=m["name"], race=(m["race"] or "Human").replace(" ", "").replace("-", ""), hp=v["hp"], stats=v["stats"], **{k: v[a] for k, a in (("defence", "armor"), ("prowess", "prowess")) if v[a] is not None}); best = None
        for tac, wait in ((WAIT, 4), (NOW, 0)) if L >= 10 else ((HIT if L >= 2 else C.TACTICS["attack"], 4 if L >= 2 else 0),):
            for tries in (4, 16):
                try: r = C.fight(port, i, t, tac, tries, 30)
                except RuntimeError: t["race"] = "Human"; r = C.fight(port, i, t, tac, tries, 30)
                if r["lossPct"] > 0: C.call(port, "/api/close", dict(id=i)); i = make()[0]          # he may have lost a leg for good
                if r["winPct"] < 100: break
            if r["winPct"] < 97: break                       # the stronger opener fails, so the quicker one would too
            hide = .5 / min(.98, max(.05, (prof + 10 * (L - v["level"])) / 100)) if L >= 2 else 0
            row = dict(name=m["name"], zone=m["zone"], level=v["level"], win=r["winPct"], rounds=r["meanRounds"], lost=r["takenPerFight"], open=hide + .5 + wait); cost = 4 * row["rounds"] + row["open"] + .6 * row["lost"] / asl
            if not best or cost < best[0]: best = (cost, row)
        if best: rows.append(best[1])
    C.call(port, "/api/close", dict(id=i)); return dict(sheet=sheet, rows=rows)
_w = None
def walk(a):
    """minutes for this level with this table, from the temple in a fresh world"""
    global _w; table, L, seed, step, after = a; _w = _w or day.world("Thief", "found"); home, ex, zone, area, mobs, _ = _w; old = day.world, day.AFTER
    day.world = lambda c, w: (home, ex, zone, area, mobs, {L: table}); day.FIRST, day.LAST, day.AFTER = L, L + 1, after
    try: return day.run(("Thief", "found", seed + 50, step, False))[0][0]["minutes"]
    finally: day.world, day.AFTER = old
def start(): c = C.CLS["Thief"]; return dict(at=0, s=dict(c["start"]), hp=0, t=0.0, known=[], trace=[], path=[], minutes=[])
def show(b): return "/".join(x[0] for x in b["path"]) + " " + " ".join(f"{k[:3]}{b['s'][k]}" for k in (D, S, K, W)) + f" hp+{b['hp']}"
if __name__ == "__main__":
    A = sys.argv[1:]; weapon = A[0] if A else "found"; lo = int(A[1]) if len(A) > 1 else 1; hi = int(A[2]) if len(A) > 2 else 34; MOBS = json.load(open("sim/data/level/creatures.json")); t0 = time.time(); alive = [start()]; log = []
    with multiprocessing.Pool(2) as pool:
        for L in range(lo, hi + 1, STAGE):
            kids = {}
            for b in alive:
                for w in WAYS: k = grow(b, w, L); kids.setdefault((tuple(k["s"].values()), k["hp"], tuple(k["known"]), k["trace"][-1][D] if k["trace"] else 0), k)
            kids = list(kids.values()); F = C.each(range(len(kids)), lambda port, j: fights(port, kids[j], weapon))
            jobs = [(j, s) for j in F for s in range(SEEDS)]; M = pool.map(walk, [(F[j], L, s, 1.2, 4.0) for j, s in jobs])
            for j in F: kids[j]["minutes"] = kids[j]["minutes"] + [st.mean(m for m, (x, s) in zip(M, jobs) if x == j)]; kids[j]["reach"] = max((r["level"] - L for r in F[j]["rows"]), default=-9); kids[j]["kinds"] = len(F[j]["rows"])
            kids = sorted((kids[j] for j in F), key=lambda k: sum(k["minutes"])); alive = kids[:KEEP]
            for w in (D, S, K, W):
                k = max(kids, key=lambda k: (k["s"][w], -sum(k["minutes"])))
                if k not in alive and len(alive) < KEEP + 3: alive.append(k)
            log.append(dict(level=L, builds=[dict(path=k["path"], s=k["s"], hp=k["hp"], minutes=k["minutes"], reach=k["reach"], kinds=k["kinds"]) for k in kids])); json.dump(log, open(f"sim/data/level/search_{weapon}.json", "w"))
            print(f"level {L}: {len(kids)} builds, {time.time() - t0:.0f} s; this level best {min(k['minutes'][-1] for k in kids):.1f} worst {max(k['minutes'][-1] for k in kids):.1f} min", flush=True)
            for k in kids[:3] + kids[-1:]: print(f"   {k['minutes'][-1]:5.1f} min, {sum(k['minutes']):5.1f} so far, {k['kinds']} kinds, up to +{k['reach']}  {show(k)}", flush=True)
