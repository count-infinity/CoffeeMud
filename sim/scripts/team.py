#!/usr/bin/env python3
"""The next four (Thief, Healer, Enchanter, Druid) together: which light tactics are worth writing, one changed at a time. Sims up (SIMARENA=Plains).
[PORTS=..] [LEVELS=..] [PERMS=1] [TRIALS=12] python3 sim/scripts/team.py [variant,variant..]  -> sim/data/level/team_<perm|plain>.json
Creatures of an even level and 3 above, HP a level from HP=16 (the live logs: 14-20). lost = of the one hurt most, % of his health. Weapons: the best cm craft makes that the class may wield (Druid: wood and leather)."""
import json, os, statistics as st, sys, time
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf, mixes as mx
cf.MADE["Druid"] = ((8, 17, 14), (12, 19, 14), (16, 24, 14), (20, 28, -3), (25, 34, 21), (30, 42, -9), (42, 53, 27), (50, 62, -14), (55, 69, 25), (60, 78, -20))
cf.MADE["Enchanter"] = ((8, 22, -1), (12, 26, -1), (16, 31, 2), (20, 37, 3), (25, 42, 3), (30, 47, 5), (35, 52, 8), (40, 57, 9), (45, 65, 11), (50, 72, 12), (55, 78, 12))
cf.CLS["Druid"]["weapon"] = "staff"
cf.CLS["Druid"]["skills"] = [(19, "Chant_SummonAnimal"), (20, "Chant_SummonInsects"), (17, "Chant_Earthquake"), (24, "Chant_SummonElemental")]
cf.CLS["Enchanter"]["skills"] = [(4, "Spell_BurningHands"), (7, "Spell_SummonMonster"), (8, "Spell_Lightning"), (10, "Spell_Slow"), (12, "Spell_Haste"), (16, "Spell_ChainLightening"), (23, "Spell_Dragonfire")]
# what Gamble's casts leave on each for good (Frenzy: the health points of the day it was cast)
PERMS = {"Thief": ["Spell_CombatPrecognition", "Spell_Stoneskin", "Spell_Haste", "Spell_Frenzy=250"], "Healer": ["Spell_Haste", "Spell_Frenzy=350"], "Druid": ["Spell_Haste", "Spell_Frenzy=350"], "Enchanter": []} if os.environ.get("PERMS") else {}
LEVELS = [int(x) for x in os.environ.get("LEVELS", "4,9,14,20,30,45,60,75,88").split(",")]; TRIALS = int(os.environ.get("TRIALS", 12)); HP = float(os.environ.get("HP", 16)); FOES = [(r, g, c) for g in (0, 3) for r, c in (("Troll", None), ("Bear", None), ("Human", "Fighter"))]
def bolt(l): return "lightning" if l >= 8 else "burning hands" if l >= 4 else "magic missile"
def party(l, H, v):
    T, He, E, D = ({"id": i, "plan": "attack", "opener": ["kill $t"], "effects": []} for i in H)
    if l >= 2: T["effects"] = ["Thief_Hide"]
    T["opener"] = ["wait", "backstab $t"] if l >= 10 else ["wait", "kill $t"]
    if "nocure" not in v: He.update(plan="rules", rules=[f'lowest < 50 : pray "{cf.cure(l)}" $lowest'])
    if "bolt" in v: E.update(plan="rules", rules=[f'mana > 20 : cast "{bolt(l)}" $t'])
    if "boltonly" in v: E["opener"] = [f'cast "{bolt(l)}" $t']
    if "chain" in v and l >= 16: E.update(plan="rules", rules=['mana > 20 : cast "chain lightening" $t'])
    if "onebolt" in v: E["opener"] = [f'cast "{bolt(l)}" $t']
    if "slow" in v and l >= 10: E.update(plan="rules", rules=['once : cast slow $t'])
    if "monster" in v and l >= 7: E.update(effects=["Spell_SummonMonster"], petTries=3)
    if "strong" in v and l >= 13: T["effects"] = T["effects"] + ["Spell_GiantStrength"]
    if "haste" in v and l >= 12:
        for m in (T, He, D): m["effects"] = m["effects"] + ["Spell_Haste"]
    if "animal" in v and l >= 19: D["effects"] = ["Chant_SummonAnimal"]
    if "insects" in v and l >= 20: D.update(plan="rules", rules=['once : chant "summon insects" $t'])
    if "storm" in v and l >= 23: D.update(plan="rules", rules=['mana > 20 : chant "summon lightning" $t'])
    if "bark" in v and l >= 9: T["effects"] = T["effects"] + ["Chant_Barkskin"]
    if "holy" in v and l >= 24: He["effects"] = ["Prayer_Bless", "Prayer_HolyAura", "Prayer_HolyWord"]     # Holy Word reaches the whole group
    if "quake" in v and l >= 17: D.update(plan="rules", rules=['once : chant earthquake'])
    if "elemental" in v and l >= 24: D["effects"] = ["Chant_SummonElemental"]
    if "godstrike" in v and l >= 19: He["rules"] = He["rules"] + ['mana > 50 : pray godstrike $t']
    if "shift" in v: D["effects"] = ["Druid_ShapeShift"]
    return [T, He, E, D]
WHO = ("Thief", "Healer", "Enchanter", "Druid")
def heroes(port, l):
    H = []
    for c in WHO:
        i, s, _ = cf.hero(port, c, l, "made")
        if PERMS.get(c): cf.call(port, "/api/op", dict(id=i, ops=[dict(op="addEffect", id=e.split("=")[0], text=e.split("=")[1] if "=" in e else "", prof=80) for e in PERMS[c]])); s.update({k: cf.call(port, "/api/char?id=" + i)["sheet"][k] for k in ("hp", "mana", "defence", "prowess")})
        H.append((i, s))
    return H
def main(variants):
    t0 = time.time()
    def one(port, job):
        l, v = job; H = heroes(port, l); rows = []
        for r, g, c in FOES:
            t = dict(kind="generic", level=l + g, race=r, hp=int((l + g) * HP), **(dict(charClass=c, armed=True) if c else {}))
            x = cf.call(port, "/api/party", dict(party=party(l, [i for i, _ in H], v.split("+")), pack=[t], foeAI=True, trials=TRIALS, maxRounds=40)); M = x["members"]
            rows.append(dict(win=x["winPct"], anydeath=x["anyDeathPct"], rounds=x["meanRounds"], lost=max(max(0, m["takenPerRound"] * x["meanRounds"] - m["healedPerFight"]) / s["hp"] * 100 for m, (_, s) in zip(M, H)), dealt=[m["dealtShare"] for m in M], mana=[m["manaPerFight"] for m in M], xp=[m["xpPerKill"] for m in M], warn=x["warnings"]))
            if x["anyDeathPct"] or any("starting state" in w for w in x["warnings"]): [cf.call(port, "/api/close", dict(id=i)) for i, _ in H]; H = heroes(port, l)
        [cf.call(port, "/api/close", dict(id=i)) for i, _ in H]; return dict(rows=rows, sheet=[s for _, s in H])
    R = cf.each([(l, v) for l in LEVELS for v in variants], one); f = f"sim/data/level/team_{'perm' if PERMS else 'plain'}.json"; old = json.load(open(f)) if os.path.exists(f) else {}
    for (l, v), x in R.items(): old[f"{l} {v}"] = x
    json.dump(old, open(f, "w")); print(f"{time.time() - t0:.0f} s; rounds / % lost by the one hurt most / % of fights somebody fell / mana of healer, enchanter, druid / share of damage T H E D")
    for l in LEVELS:
        for v in variants:
            x = R.get((l, v))
            if x: r = x["rows"]; m = lambda k: st.mean(q[k] for q in r); a = lambda k, n: st.mean(q[k][n] for q in r); print(f"{l:3d} {v:14s} {m('rounds'):5.2f} {m('lost'):4.0f}% {m('anydeath'):4.0f}%  mana {a('mana', 1):4.0f} {a('mana', 2):4.0f} {a('mana', 3):4.0f}  dmg {a('dealt', 0):3.0f} {a('dealt', 1):3.0f} {a('dealt', 2):3.0f} {a('dealt', 3):3.0f}  xp {a('xp', 0):.0f}", next((w[:110] for q in r for w in q["warn"]), ""))
if __name__ == "__main__": main(sys.argv[1].split(",") if len(sys.argv) > 1 else ["plain"])
