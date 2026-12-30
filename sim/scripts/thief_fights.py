#!/usr/bin/env python3
"""Layer 1 of sim/LEVELING-PLAN.md: a new Elf thief at every third level against the real creatures near that level.
PORTS=8771,8772,8773 python3 sim/scripts/thief_fights.py [found|newbie]  -> sim/data/level/fights_<weapon>.json (needs creatures.json)
The build is a first guess, not searched: trains go to the fighting skills as they open, then dexterity to 24, strength 18, constitution 18, then health.
"found" wields an ordinary sword 3 levels below him (what a mob might drop), "newbie" the Mud School sword (5 damage)."""
import collections, json, os, queue, random, sys, threading, time
sys.path.insert(0, os.path.dirname(__file__)); import check_live as C
PORTS = os.environ.get("PORTS", "8771,8772,8773").split(","); TRIALS, KINDS, LEVELS = 20, 110, list(range(1, 92, 3))
SKILLS = [(1, "Specialization_Sword"), (2, "Thief_Hide"), (2, "Thief_SneakAttack"), (6, "Skill_Dodge"), (9, "Skill_Parry"), (10, "Thief_BackStab"), (20, "Skill_AttackHalf")]
AWARDS = dict(damage=8, hp=20)  # past lives of the account, given to every new character
def build(level):
    """attributes, health bought and skills known after spending everything a thief has had by this level; half the practices go into train gain.
    Dexterity first: a level gained at 18-21 gives 1 attack point for good, at 22-24 2, at 25 up 3 (an Elf's reads one above what is set here)"""
    s = dict(STRENGTH=14, INTELLIGENCE=8, DEXTERITY=18, CONSTITUTION=12, CHARISMA=6, WISDOM=12); hp, known, t = 0, [], 0
    for l in range(1, level + 1):
        t += 3 + 5 / 14 if l == 1 else 1 + 3 / 14
        for at, k in SKILLS:
            if at <= l and k not in known and t >= 1: known.append(k); t -= 1
        while len(known) == sum(at <= l for at, k in SKILLS):   # every open skill bought: the rest goes into attributes, saving up for the next point if need be
            stat = next((x for x, top in (("DEXTERITY", 24), ("STRENGTH", 18), ("CONSTITUTION", 18)) if s[x] < top), None)
            now = stat and s[stat] + (stat == "DEXTERITY"); c = 1 if not stat or now < 18 else 2 if now < 22 else 3
            if t < c: break
            t -= c
            if stat: s[stat] += 1
            else: hp += 10
    return s, hp, known
def call(port, path, body=None):
    import urllib.request, urllib.error
    r = urllib.request.Request(f"http://127.0.0.1:{port}{path}", data=None if body is None else json.dumps(body).encode(), headers={"X-Sim": "1", "Content-Type": "application/json"})
    try: return json.load(urllib.request.urlopen(r, timeout=100))
    except urllib.error.HTTPError as e: raise RuntimeError(e.read().decode()[:200])
def hero(port, level, weapon):
    prof = min(100, 50 + level); s = build(1)[0]
    i = call(port, "/api/new", dict(name="Thief", race="Elf", charClass="Thief", level=1, gear=False, stats=s, proficiency=prof))["id"]
    ops = []
    for l in range(1, level): ops += [dict(op="stat", id=k, value=v) for k, v in build(l)[0].items()] + [dict(op="levelUp")]   # trained first, then the level
    s, more, known = build(level); call(port, "/api/op", dict(id=i, ops=ops + [dict(op="stat", id=k, value=v) for k, v in s.items()]))
    c = call(port, "/api/char?id=" + i); have = {a["id"] for a in c["abilities"]}; b = c["base"]
    ops = [dict(op="addAbility", id=k, value=prof) for k in known if k not in have] + [dict(op="prof", id=a["id"], value=prof) for a in c["abilities"] if a["type"] != "LANGUAGE"] + [dict(op="addItem", kind="weapon", name="a sword", level=max(1, level - 3))]
    if weapon == "newbie": ops.append(dict(op="item", i=len(c["items"]), damage=5, attack=0))
    ops += [dict(op="wear", last=True, slot="wield"), dict(op="base", id="damage", value=b["damage"] + AWARDS["damage"]), dict(op="base", id="hp", value=b["hp"] + AWARDS["hp"] + more)]
    call(port, "/api/op", dict(id=i, ops=ops)); c = call(port, "/api/char?id=" + i)
    return i, dict(level=level, con=s["CONSTITUTION"], stats=s, damage=c["items"][-1]["damage"], **{k: c["sheet"][k] for k in ("hp", "defence", "prowess")}), "Thief_BackStab" in known
def prey(mobs, level):
    out = []
    for m in mobs:
        if m["law"]: continue
        n = m["share"] * sum(s["n"] for s in m["spawns"] if s["steps"] is not None); v = sorted(m["seen"], key=lambda x: x["level"])[len(m["seen"]) // 2]
        if n > 0 and -4 <= v["level"] - level <= 2 and v["hp"]: out.append((n, m, v))
    return sorted(out, key=lambda x: -x[0])[:KINDS]
def main(weapon):
    mobs = json.load(open("sim/data/level/creatures.json")); jobs = queue.Queue(); done = {}; bad = []
    for l in LEVELS: jobs.put(l)
    def work(port):
        while True:
            try: l = jobs.get_nowait()
            except queue.Empty: return
            i, sheet, stab = hero(port, l, weapon); rows = []
            for n, m, v in prey(mobs, l):
                t = dict(kind="observed", level=v["level"], name=m["name"], race=(m["race"] or "Human").replace(" ", "").replace("-", ""), hp=v["hp"], stats=v["stats"])
                if v["armor"] is not None: t["defence"] = v["armor"]
                if v["prowess"] is not None: t["prowess"] = v["prowess"]
                b = dict(attacker=i, target=t, tactics=dict(plan="attack", opener=["hide", "backstab $t"] if stab else ["kill $t"]), trials=TRIALS, maxRounds=60)
                try: r = call(port, "/api/fight", b)
                except RuntimeError:
                    t["race"] = "Human"
                    try: r = call(port, "/api/fight", b)
                    except RuntimeError as e: bad.append((l, m["name"], str(e)[:80])); continue
                rows.append(dict(name=m["name"], zone=m["zone"], level=v["level"], n=round(n, 1), win=r["winPct"], rounds=r["meanRounds"], lost=r["takenPerFight"], timeout=r["timeoutPct"], hit=r["heroHitPct"]))
            done[l] = dict(sheet=sheet, rows=rows); call(port, "/api/close", dict(id=i))
    T = [threading.Thread(target=work, args=(p,)) for p in PORTS]; t0 = time.time()
    for t in T: t.start()
    for t in T: t.join()
    json.dump({str(k): done[k] for k in sorted(done)}, open(f"sim/data/level/fights_{weapon}.json", "w"))
    print(weapon, "%.0f s" % (time.time() - t0), len(bad), "failed", bad[:3])
    for l in sorted(done):
        s = done[l]["sheet"]; g = collections.defaultdict(list)
        for r in done[l]["rows"]: g[r["level"] - l].append(r)
        print(f"{l:3d} hp{s['hp']} dmg{s['damage']} pro{s['prowess']} def{s['defence']} dex{s['stats']['DEXTERITY']} | " + "  ".join(f"{k:+d}: {sum(x['win'] for x in v)/len(v):.0f}% {sum(x['rounds'] for x in v)/len(v):.0f}r -{100*sum(x['lost'] for x in v)/len(v)/s['hp']:.0f}%" for k, v in sorted(g.items())))
if __name__ == "__main__": main(sys.argv[1] if len(sys.argv) > 1 else "found")
