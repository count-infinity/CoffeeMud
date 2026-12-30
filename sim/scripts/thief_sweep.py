#!/usr/bin/env python3
"""A lone level 10 thief (Ganymede, one level on) with a short sword against real analyzed creatures: one stat moved at a time,
skill proficiencies, random builds (to check sim/scripts/thief_model.js against the engine), and every analyzed mob of levels 6-14.
Run from the repo root with one or more sims up:  PORTS=8765 TRIALS=1000 OUT=sim/data/thief_sweep.json python3 sim/scripts/thief_sweep.py"""
import json, os, queue, random, re, sqlite3, sys, threading, urllib.error, urllib.request
PORTS = [int(p) for p in os.environ.get("PORTS", "8765").split(",")]
TRIALS = int(os.environ.get("TRIALS", "1000"))
OUT = os.environ.get("OUT", "sim/data/thief_sweep.json")
def call(port, path, body=None):
    r = urllib.request.Request("http://127.0.0.1:%d%s" % (port, path), data=None if body is None else json.dumps(body).encode(),
                               headers={"X-Sim": "1", "Content-Type": "application/json"}, method="GET" if body is None else "POST")
    try:
        return json.load(urllib.request.urlopen(r, timeout=900))
    except urllib.error.HTTPError as e:
        raise RuntimeError(e.read().decode())
# attack, damage: points added to the sheet; armor: the sheet's defence; the stats are base values (an Elf's DEX reads one higher)
BASE = dict(attack=0, damage=0, armor=10, STR=12, DEX=17, CON=11, INT=15, WIS=18, CHA=10, hp=122, speed=1.0, sneak=0, bs=0, opener="kill")
STATS = dict(STR="STRENGTH", DEX="DEXTERITY", CON="CONSTITUTION", INT="INTELLIGENCE", WIS="WISDOM", CHA="CHARISMA")
def make(port):
    i = call(port, "/api/load", {"path": "data/Ganymede.cmare"})["ids"][0]
    d = call(port, "/api/char?id=" + i)
    n = next(k for k, it in enumerate(d["items"]) if it["name"] == "a short sword")
    call(port, "/api/op", {"id": i, "ops": [{"op": "levelUp"}, {"op": "wear", "i": n, "slot": "wield"},
         {"op": "addAbility", "id": "Thief_SneakAttack", "value": 0}, {"op": "addAbility", "id": "Thief_BackStab", "value": 0}]})
    return i
def setup(port, i, c):
    ops = [{"op": "base", "id": "hp", "value": c["hp"]}, {"op": "base", "id": "attack", "value": 9 + c["attack"]},
           {"op": "base", "id": "damage", "value": 8 + c["damage"]}, {"op": "base", "id": "speed", "value": c["speed"]},
           {"op": "base", "id": "armor", "value": 100}, {"op": "prof", "id": "Thief_SneakAttack", "value": c["sneak"]},
           {"op": "prof", "id": "Thief_BackStab", "value": c["bs"]}] + [{"op": "stat", "id": v, "value": c[k]} for k, v in STATS.items()]
    d = call(port, "/api/op", {"id": i, "ops": ops})
    # armor asked for is what his gear gives on top of whatever DEX does: 10 on the sheet is his own clothes at DEX 17
    call(port, "/api/op", {"id": i, "ops": [{"op": "base", "id": "armor", "value": 100 - (c["armor"] - 10)}]})
def fight(port, i, c, target, trials):
    setup(port, i, c)
    if c["opener"] == "kill":
        tac, fx = {"plan": "attack", "opener": ["kill $t"]}, None
    else:
        tac = {"plan": "attack", "opener": ["wait", ("backstab" if c["opener"] == "backstab" else "kill") + " $t"]}
        fx = {"attackerEffects": ["Thief_Hide"]}
    r = call(port, "/api/fight", {"attacker": i, "target": target, "tactics": tac, "setup": fx, "trials": trials, "maxRounds": 400})
    keys = ("winPct", "meanRounds", "meanWinRounds", "dealtPerRound", "dealtPerFight", "takenPerRound", "takenPerFight", "heroHitPct", "foeHitPct", "hpLeftOnWinPct", "fights")
    out = {k: r[k] for k in keys}
    out["sheet"] = r["attackerSheet"]; out["foeSheet"] = r["target"]["sheet"]; out["foeStats"] = r["target"]["stats"]; out["saves"] = r["target"]["saves"]
    if r["warnings"]: out["warnings"] = r["warnings"]
    return out
def num(s):
    m = re.search(r"\((-?\d+)\)", s or ""); return int(m.group(1)) if m else None
def mobs(lo, hi):
    db = sqlite3.connect("file:data/coffeemud_scrape.db?mode=ro", uri=True)
    out = []
    for zone, name, lvl, race, cls, hp, armor, prow, stats in db.execute(
        "SELECT zone,name,MAX(level),race,class,MAX(max_hp),armor,prowess,stats FROM mob_analyses WHERE level BETWEEN ? AND ? GROUP BY zone,name ORDER BY MAX(level),zone", (lo, hi)):
        st = {STATS[k.upper()]: int(v) for k, v in re.findall(r"(Str|Int|Dex|Con|Cha|Wis) (\d+)/", stats or "")}
        out.append(dict(kind="observed", zone=zone, cls=cls, level=lvl, name=name, race=(race or "Human").replace(" ", "").replace("-", ""), hp=hp, defence=num(armor), prowess=num(prow), stats=st))
    return out
def main():
    M = mobs(6, 14)
    T = {k: next(m for m in M if m["name"] == n) for k, n in (("L6", "a gnome man"), ("L10", "the fighter"), ("L14", "the sea hag"))}
    jobs = []
    SW = dict(attack=range(0, 101, 10), damage=[0, 2, 4, 6, 8, 10, 15, 20], armor=range(10, 131, 10), STR=[3, 6, 8, 10, 12, 14, 16, 18],
              DEX=[5, 8, 11, 14, 17, 19, 21, 23, 25], hp=[80, 100, 122, 150, 180, 220], speed=[1.0, 1.5, 2.0],
              CON=[3, 11, 18], INT=[3, 15, 18], WIS=[3, 18], CHA=[3, 10, 18])
    for tk in T:
        for op in (dict(opener="kill"), dict(opener="backstab", sneak=100, bs=100)):
            for s, vals in SW.items():
                for v in vals: jobs.append(("sweep", tk, dict(BASE, **op, **{s: v}), s))
        for p in (0, 25, 50, 75, 100):
            jobs.append(("prof", tk, dict(BASE, opener="hiddenkill", sneak=p), "sneak"))
            jobs.append(("prof", tk, dict(BASE, opener="backstab", bs=p), "bs"))
            jobs.append(("prof", tk, dict(BASE, opener="backstab", bs=100, sneak=p), "sneak+bs"))
    rnd = random.Random(7)
    for k in range(180):
        c = dict(BASE, attack=rnd.randrange(0, 101, 5), damage=rnd.randrange(0, 21), armor=rnd.randrange(10, 131, 5), STR=rnd.randint(8, 18), DEX=rnd.randint(8, 25),
                 hp=rnd.randrange(90, 220, 10), opener=rnd.choice(["kill", "hiddenkill", "backstab"]), sneak=rnd.choice([0, 50, 100]), bs=100)
        jobs.append(("random", ("L6", "L10", "L14")[k % 3], c, "random"))
    for n, m in enumerate(M):
        for op in (dict(opener="kill"), dict(opener="backstab", sneak=100, bs=100)):
            jobs.append(("mob", n, dict(BASE, **op), "mob"))
    q = queue.Queue()
    for n, j in enumerate(jobs): q.put((n, j))
    res = [None] * len(jobs); lock = threading.Lock()
    def work(port):
        i = make(port)
        while True:
            try: n, (kind, t, c, s) = q.get_nowait()
            except queue.Empty: return
            tgt = dict(M[t] if kind == "mob" else T[t])
            try:
                r = fight(port, i, c, tgt, TRIALS)
            except RuntimeError as e:
                if "race" in str(e).lower():
                    tgt["race"] = "Human"; r = fight(port, i, c, tgt, TRIALS); r["raceSwap"] = True
                else: r = {"error": str(e)}
            res[n] = dict(kind=kind, target=t, sweep=s, cfg=c, r=r)
            if n % 50 == 0: print(n, "/", len(jobs), flush=True)
    th = [threading.Thread(target=work, args=(p,)) for p in PORTS]
    [t.start() for t in th]; [t.join() for t in th]
    json.dump(dict(trials=TRIALS, targets=T, mobs=M, runs=res), open(OUT, "w"))
    print("done", sum(1 for r in res if r is None or "error" in r["r"]), "errors")
if __name__ == "__main__": main()
