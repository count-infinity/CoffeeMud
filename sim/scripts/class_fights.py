#!/usr/bin/env python3
"""Layer 1 of sim/LEVELING-PLAN.md for any class: a new character at every third level against the real creatures near that level.
PORTS=8771,8772,8773 python3 sim/scripts/class_fights.py Thief|Bard|Healer [found|newbie|crafted|made] [tactic]  -> sim/data/level/fights_<class>_<weapon>.json (needs creatures.json)
Trains go to the skills in SKILLS as they open, then attributes in the order of WANT (the class's attack attribute first: every level gives attack points by what it is
at that moment, 0/1/2/3 below 18 / 18 / 22 / 25), then health. Half the practices go into train gain. "found" wields an ordinary weapon 3 levels below him, "crafted" a crafted two-hander, "newbie" 5 damage.
Armour points worn, by what the user's own characters had on: drops 2.5 a level (Gallows 32 at 10, Ganymede 77 at 33), crafted 6 a level (Ganymede 168 at 26). ARMOUR=0 for none."""
import collections, json, os, queue, sys, threading, time, urllib.error, urllib.request
PORTS = os.environ.get("PORTS", "8771,8772,8773").split(","); TRIALS, KINDS, LEVELS = 20, int(os.environ.get("KINDS", 220)), [int(x) for x in os.environ["LEVELS"].split(",")] if "LEVELS" in os.environ else list(range(1, 92, 3))
ARMOUR = dict(found=2.5, newbie=2.5, crafted=6, made=6)
# "made": the best two-handed weapon cm craft plans for him (features/gear.lua, every expertise): from this level, damage, attack
MADE = dict(Healer=((8, 55, -16), (12, 61, -16), (22, 63, -1), (50, 112, -24), (60, 126, -25)),    # great maul from lead, again at 12, from iron at 22: as good as a new one every few levels
            Thief=((8, 38, -11), (12, 40, -1), (18, 50, -6), (22, 55, -6), (25, 59, -6), (28, 62, -6), (30, 78, -21), (35, 85, -21), (40, 86, -11), (45, 90, -6), (50, 94, -6), (55, 102, -6), (60, 127, -31)))
PERM = [e for e in os.environ.get("PERM", "").split(",") if e]    # spells made permanent on him, for good: PERM=Spell_Stoneskin,Spell_Frenzy=370 (Frenzy keeps the health points of the day it was cast)
def made(cls, level): return next(((d, a) for l, d, a in reversed(MADE.get(cls, ())) if l <= level), None)
AWARDS = dict(damage=8, hp=20)  # past lives of the account, given to every new character
CLS = dict(
    Thief=dict(race="Elf", start=dict(STRENGTH=14, INTELLIGENCE=8, DEXTERITY=18, CONSTITUTION=12, CHARISMA=6, WISDOM=12), bonus=1, trains=3, practices=5, weapon="sword",
               want=(("DEXTERITY", 24, 1), ("STRENGTH", 18, 0), ("CONSTITUTION", 18, -1)),
               skills=[(1, "Specialization_Sword"), (2, "Thief_Hide"), (2, "Thief_SneakAttack"), (6, "Skill_Dodge"), (9, "Skill_Parry"), (10, "Thief_BackStab"), (17, "Skill_Attack2"), (20, "Skill_AttackHalf")]),
    Bard=dict(race="HalfElf", start=dict(STRENGTH=14, INTELLIGENCE=8, DEXTERITY=12, CONSTITUTION=12, CHARISMA=18, WISDOM=6), bonus=1, trains=3, practices=5, weapon="sword",
              want=(("CHARISMA", 25, 0), ("STRENGTH", 18, 0), ("CONSTITUTION", 18, 0), ("DEXTERITY", 18, 0)),
              skills=[(1, "Specialization_Sword"), (7, "Skill_Dodge"), (14, "Skill_TwoWeaponFighting"), (17, "Skill_Attack2")]),
    Healer=dict(race="Githyanki", align="good", start=dict(STRENGTH=14, INTELLIGENCE=6, DEXTERITY=14, CONSTITUTION=12, CHARISMA=6, WISDOM=18), bonus=2, trains=3, practices=5, weapon="mace",
                want=(("WISDOM", 22, 1), ("DEXTERITY", 18, 1), ("STRENGTH", 18, 0), ("CONSTITUTION", 18, 0)),
                skills=[(19, "Prayer_Godstrike"), (22, "Prayer_Bless"), (23, "Prayer_HolyAura"), (24, "Prayer_HolyWord")]),
    Mage=dict(race="Gnome", start=dict(STRENGTH=8, INTELLIGENCE=18, DEXTERITY=12, CONSTITUTION=14, CHARISMA=6, WISDOM=12), bonus=4, trains=3, practices=6, weapon="staff",
              want=(("INTELLIGENCE", 25, 0), ("CONSTITUTION", 18, 0), ("DEXTERITY", 18, 0)),
              skills=[(4, "Spell_MageArmor"), (7, "Spell_SummonMonster")]))
KIND = dict(mace="BLUNT", staff="STAFF")
STAB = dict(opener=["wait", "backstab $t"], fx=["Thief_Hide"])
CURES = ((14, "cure critical wounds"), (6, "cure serious wounds"), (1, "cure light wounds"))
def cure(level): return next(n for l, n in CURES if level >= l)
def healer(level, foe=None, low=45, keep=50, strike=True, bless=True):
    """a cure when he's low; from 19 Godstrike on whatever is evil while more than half his mana is there (the walk to the next one gives that back, the rest is for cures); from 24
    Bless, Holy Aura and Holy Word up all the time (they're worth nothing before that: measured). A prayer comes on top of the swing, not instead of it."""
    rules = [f'self < {low} : pray "{cure(level)}" $self'] + ([f"mana > {keep} : pray godstrike $t"] if strike and level >= 19 and foe and foe.get("align") == "evil" else [])
    return dict(opener=["kill $t"], rules=rules, fx=["Prayer_Bless", "Prayer_HolyAura", "Prayer_HolyWord"] if bless and level >= 24 else [])
def fresh(pool, level, keep=50): return min(100, int(keep + (4500 if level < 24 else 3400) / max(1, pool)))     # % of mana after the walk (30 s) from the last fight; renewing the blessings takes a quarter of it
def tactic(cls, level, name=None, foe=None):
    """how this class fights at this level: the opener, what is up before it starts, what is done every round (against this creature: Healer)"""
    if cls == "Healer" and name in HEALER: return healer(level, foe, **HEALER[name])
    if name: return TACTICS[name]
    if cls == "Thief": return STAB if level >= 10 else dict(opener=["wait", "kill $t"], fx=["Thief_Hide"]) if level >= 2 else TACTICS["attack"]
    if cls == "Mage": return TACTICS["summon" if level >= 7 else "missile"]
    if cls == "Bard": return dict(opener=["sing " + ("clumsiness" if level >= 24 else "armor" if level >= 5 else "nothing"), "kill $t"]) if level >= 5 else TACTICS["attack"]
    return TACTICS["attack"]
HEALER = {None: {}, "cure": dict(strike=False, bless=False), "curebless": dict(strike=False)}
PET = ["formation $pet front", "formation $self 2", "automelee off", "autoassist off"]
MM = 'cast "magic missile" $t'
TACTICS = dict(attack=dict(opener=["kill $t"]), missile=dict(opener=[MM], rotation=[MM]),
    # a summoned monster in front, the mage two rows back, not swinging; called up before the fight (/api/party only), again while it's below his level. summon: one missile
    # to start it, then only watch (every further spell turns the creature on him); summon1: takes whatever comes; missiles: keeps casting
    summon=dict(fx=["Spell_SummonMonster"], opener=PET + [MM], tries=12), summon1=dict(fx=["Spell_SummonMonster"], opener=PET + [MM]), missiles=dict(fx=["Spell_SummonMonster"], opener=PET + [MM], rotation=[MM], tries=12), stab=STAB, hidekill=dict(opener=["wait", "kill $t"], fx=["Thief_Hide"]), oldstab=dict(opener=["hide", "backstab $t"]),
    sap=dict(opener=["wait", "sap $t", "backstab $t"], fx=["Thief_Hide"]), sapkill=dict(opener=["wait", "sap $t", "kill $t"], fx=["Thief_Hide"]),
    stabtrip=dict(STAB, rotation=["trip"]), stabdirt=dict(STAB, rotation=["dirt"]))
def build(cls, level):
    c = CLS[cls]; s = dict(c["start"]); hp, known, t = 0, [], 0.0
    for l in range(1, level + 1):
        prac = c["practices"] if l == 1 else (s["WISDOM"] + (cls == "Healer")) // 6 + c["bonus"]; t += (c["trains"] if l == 1 else 1) + prac / 14
        for at, k in c["skills"]:
            if at <= l and k not in known and t >= 1: known.append(k); t -= 1
        while len(known) == sum(at <= l for at, k in c["skills"]):
            w = next((x for x in c["want"] if s[x[0]] < x[1]), None); now = w and s[w[0]] + w[2]; cost = 1 if not w or now < 18 else 2 if now < 22 else 3
            if t < cost: break
            t -= cost
            if w: s[w[0]] += 1
            else: hp += 10
    return s, hp, known
def call(port, path, body=None):
    r = urllib.request.Request(f"http://127.0.0.1:{port}{path}", data=None if body is None else json.dumps(body).encode(), headers={"X-Sim": "1", "Content-Type": "application/json"})
    try: return json.load(urllib.request.urlopen(r, timeout=200))
    except urllib.error.HTTPError as e: raise RuntimeError(e.read().decode()[:300])
def hero(port, cls, level, weapon="found", off=False, big=1.0, build=build):
    c = CLS[cls]; prof = min(100, 50 + level)
    i = call(port, "/api/new", dict(name=c.get("charClass", cls), race=c["race"], charClass=c.get("charClass", cls), level=1, gear=False, align=c.get("align", "neutral"), stats=build(cls, 1)[0], proficiency=prof))["id"]; ops = []
    for l in range(1, level): ops += [dict(op="stat", id=k, value=v) for k, v in build(cls, l)[0].items()] + [dict(op="levelUp")]   # trained first, then the level
    s, more, known = build(cls, level); d = call(port, "/api/op", dict(id=i, ops=ops + [dict(op="stat", id=k, value=v) for k, v in s.items()])) and call(port, "/api/char?id=" + i)
    have = {a["id"] for a in d["abilities"]}; b = d["base"]
    ops = [dict(op="addAbility", id=k, value=prof) for k in known if k not in have] + [dict(op="prof", id=a["id"], value=prof) for a in d["abilities"] if a["type"] != "LANGUAGE"]
    ops.append(dict(op="addItem", kind="weapon", name="a " + c["weapon"], level=max(1, level - 3))); n = len(d["items"])
    if c["weapon"] in KIND: ops.append(dict(op="item", i=n, wclass=KIND[c["weapon"]], wtype="BASHING"))
    if big != 1: ops.append(dict(op="item", i=n, damage=int((2 + .8 * max(1, level - 3)) * big), attack=0))
    if weapon == "crafted": ops.append(dict(op="item", i=n, damage=int(4 + 2 * max(1, level - 3)), attack=0))   # like Ganymede's flamberge: 64 at level 30, two hands
    if weapon == "made" and made(cls, level): ops.append(dict(op="item", i=n, damage=made(cls, level)[0], attack=made(cls, level)[1]))
    if weapon == "newbie": ops.append(dict(op="item", i=n, damage=5, attack=0))
    ops.append(dict(op="wear", last=True, slot="wield"))
    if off: ops += [dict(op="addItem", kind="weapon", name="another " + c["weapon"], level=max(1, level - 3))] + ([dict(op="item", i=n + 1, wclass="BLUNT", wtype="BASHING")] if c["weapon"] == "mace" else []) + [dict(op="wear", last=True, slot="held")]
    ops += [ dict(op="base", id="damage", value=b["damage"] + AWARDS["damage"]), dict(op="base", id="hp", value=b["hp"] + AWARDS["hp"] + more),
            dict(op="base", id="armor", value=b["armor"] - int(float(os.environ.get("ARMOUR", ARMOUR[weapon])) * level))]
    ops += [dict(op="addEffect", id=e.split("=")[0], text=e.split("=")[1] if "=" in e else "") for e in PERM]
    call(port, "/api/op", dict(id=i, ops=ops)); d = call(port, "/api/char?id=" + i)
    return i, dict(level=level, con=s["CONSTITUTION"], stats=s, damage=d["items"][n]["damage"], **{k: d["sheet"][k] for k in ("hp", "mana", "defence", "prowess")}), d
# what a creature was seen using (cmhelper features/mobskills.lua, mobcasts.lua) -> the ability
SEEN = {"trip": "Skill_Trip", "disarm": "Skill_Disarm", "dirt": "Skill_Dirt", "kick": "Fighter_Kick", "bash": "Skill_Bash", "parry": "Skill_Parry", "sweep": "Fighter_Sweep", "backstab": "Thief_BackStab",
        "spring attack": "Fighter_Spring", "deep cut": "Thief_DeepCut", "weaken": "Spell_Weaken", "tremor": "Prayer_Tremor", "summon insects": "Chant_SummonInsects", "drunken stupor": "Prayer_DrunkenStupor", "distract": "Thief_Distract"}
SKILLS = os.environ.get("SKILLS", "")    # creatures' skills: "" none, seen: what each was seen using, class: that and what its class teaches, all: every one trips, disarms, kicks dirt, kicks and bashes besides
def taught(m, level):
    """what a creature knows, for the target of a fight; start the sims with SIMARENA=Plains or nobody can kick dirt"""
    if not SKILLS: return {}
    a = [SEEN[s] for s in m["skills"] if s in SEEN]; t = {}
    if SKILLS == "all": a += [SEEN[s] for s in ("trip", "disarm", "dirt", "kick", "bash")]
    if SKILLS != "seen" and m["cls"] != "mob": t["charClass"] = m["cls"]
    if a: t["abilities"] = sorted(set(a))
    if "charClass" in t or "Skill_Disarm" in a or "Skill_Bash" in a: t["armed"] = True
    return t
def fight(port, i, target, tac, trials=TRIALS, rounds=60):
    b = dict(attacker=i, target=target, tactics=dict(plan="rotation" if tac.get("rotation") else "attack", opener=tac["opener"], rotation=tac.get("rotation", [])), trials=trials, maxRounds=rounds)
    if target.get("charClass") or target.get("abilities"): b["foeAI"] = True
    if tac.get("fx"): b["setup"] = dict(attackerEffects=tac["fx"])
    return call(port, "/api/fight", b)
def rules(port, i, t, tac, sheet, trials=TRIALS, rounds=60):
    """the same for a tactic made of rules; what he healed is taken off what he lost"""
    r = call(port, "/api/party", dict(party=[dict(id=i, plan="rules", rules=tac["rules"], opener=tac["opener"], effects=tac.get("fx", []), startMana=fresh(sheet["mana"], sheet["level"]))], pack=[t], foeAI=True, trials=trials, maxRounds=rounds)); m = r["members"][0]
    return dict(winPct=r["winPct"], lossPct=r["lossPct"], stallPct=0, timeoutPct=r["timeoutPct"], warnings=r["warnings"], meanRounds=r["meanRounds"], takenPerFight=max(0, m["takenPerRound"] * r["meanRounds"] - m["healedPerFight"]), manaPerFight=m["manaPerFight"], heroHitPct=m["hitPct"])
UP = int(os.environ.get("UP", 6))    # how many levels above him to try
def prey(mobs, level):
    out = []
    for m in mobs:
        if m["law"]: continue
        n = m["share"] * sum(s["n"] for s in m["spawns"] if s["steps"] is not None); v = sorted(m["seen"], key=lambda x: x["level"])[len(m["seen"]) // 2]
        if n > 0 and -6 <= v["level"] - level <= UP and v["hp"]: out.append((n, m, v))
    return sorted(out, key=lambda x: -x[0])[:KINDS]
def each(jobs, fn):
    """fn(port, job) for every job, spread over the sims"""
    q = queue.Queue(); [q.put(j) for j in jobs]; out = {}; err = []
    def work(port):
        while True:
            try: j = q.get_nowait()
            except queue.Empty: return
            try: out[j] = fn(port, j)
            except Exception as e: err.append((j, str(e)[:200]))
    T = [threading.Thread(target=work, args=(p,)) for p in PORTS]; [t.start() for t in T]; [t.join() for t in T]
    if err: print(len(err), "FAILED", err[:3])
    return out
def main(cls, weapon, name):
    mobs = json.load(open("sim/data/level/creatures.json")); t0 = time.time()
    def one(port, l):
        i, sheet, _ = hero(port, cls, l, weapon, off=cls == "Bard" and l >= 14 and weapon == "found"); rows = []
        for n, m, v in prey(mobs, l):
            t = dict(kind="observed", level=v["level"], name=m["name"], race=(m["race"] or "Human").replace(" ", "").replace("-", ""), hp=v["hp"], stats=v["stats"], align=m.get("align", "neutral"))
            if v["armor"] is not None: t["defence"] = v["armor"]
            if v["prowess"] is not None: t["prowess"] = v["prowess"]
            t.update(taught(m, v["level"])); tac = tactic(cls, l, name, m); go = (lambda i, n=TRIALS: rules(port, i, t, tac, sheet, n)) if tac.get("rules") else (lambda i, n=TRIALS: fight(port, i, t, tac, n))
            try: r = go(i, 4)
            except RuntimeError: t["race"] = "Human"; r = go(i, 4)
            if r["winPct"] < 75 and r["lossPct"] == 0:   # nobody won: his doing, or something left on him by the last one? once more, fresh
                call(port, "/api/close", dict(id=i)); i = hero(port, cls, l, weapon, off=cls == "Bard" and l >= 14 and weapon == "found")[0]; r = go(i, 4)
            if r["winPct"] >= 75: r = go(i)
            if r["lossPct"] > 0 or r["stallPct"] > 0 or r["timeoutPct"] > 0 or any("starting state" in w for w in r["warnings"]): call(port, "/api/close", dict(id=i)); i = hero(port, cls, l, weapon, off=cls == "Bard" and l >= 14 and weapon == "found")[0]   # he may have lost a leg for good, or still be under a spell
            rows.append(dict(name=m["name"], zone=m["zone"], level=v["level"], n=round(n, 1), win=r["winPct"], rounds=r["meanRounds"], lost=r["takenPerFight"], mana=r["manaPerFight"], hit=r["heroHitPct"]))
        call(port, "/api/close", dict(id=i)); return dict(sheet=sheet, rows=rows)
    done = each(LEVELS, one); json.dump({str(k): done[k] for k in sorted(done)}, open(f"sim/data/level/fights_{cls}_{weapon}{os.environ.get('OUT', '')}.json", "w")); print(cls, weapon, "%.0f s" % (time.time() - t0))
    for l in sorted(done):
        s = done[l]["sheet"]; g = collections.defaultdict(list)
        for r in done[l]["rows"]: g[r["level"] - l].append(r)
        print(f"{l:3d} hp{s['hp']} dmg{s['damage']} pro{s['prowess']} | " + "  ".join(f"{k:+d}: {sum(x['win'] for x in v)/len(v):.0f}% {sum(x['rounds'] for x in v)/len(v):.0f}r -{100*sum(x['lost'] for x in v)/len(v)/s['hp']:.0f}%" for k, v in sorted(g.items()) if k in (-4, -2, 0, 2, 4, 6)))
if __name__ == "__main__": main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "found", sys.argv[3] if len(sys.argv) > 3 else None)
