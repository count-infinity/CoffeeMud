#!/usr/bin/env python3
"""What followers (befriended or charmed creatures) are worth to a lone Bard: PORTS=8771,8772,8773 python3 sim/scripts/followers.py [levels] [weapon]
n followers of level f x his own, generic humans, against generic humans gap levels above him. XP by coffeemud.ini FORMULA_TOTALCOMBATXP / INDCOMBATXP: a share goes by level squared."""
import json, sys
from class_fights import call, hero, tactic, each
from creatures import need, pays
LEVELS = [int(x) for x in (sys.argv[1] if len(sys.argv) > 1 else "10,20,30,40,50").split(",")]; WEAPON = sys.argv[2] if len(sys.argv) > 2 else "found"
PACKS = [(0, 1), (1, .6), (1, .95), (2, .6), (2, .95), (4, .6), (4, .95)]; GAPS = [0, 4, 8, 12]; WALK, ROUND = 15, 4
def share(level, n, f):   # of the 100 a lone kill is worth
    x = n + 1; pool = 100 + 25 * x - x * (25 * x) ** .5; return min(100, pool * level ** 2 / (level ** 2 + n * int(f * level) ** 2)) / 100
def ally(port, level):
    s = call(port, "/api/target", dict(kind="generic", level=level, race="Human"))["sheet"]
    i = call(port, "/api/new", dict(name="Friend", race="Human", charClass="Fighter", level=1, gear=False, proficiency=0))["id"]
    call(port, "/api/op", dict(id=i, ops=[dict(op="classLevel", id="Fighter", value=level)] + [dict(op="base", id=k, value=s[v]) for k, v in (("hp", "hp"), ("damage", "damage"), ("speed", "speed"))]))
    for _ in range(2):   # until the sheet reads like the creature's
        d = call(port, "/api/char?id=" + i); call(port, "/api/op", dict(id=i, ops=[dict(op="base", id="attack", value=d["base"]["attack"] + s["prowess"] - d["sheet"]["prowess"]), dict(op="base", id="armor", value=d["base"]["armor"] - s["defence"] + d["sheet"]["defence"])]))
    return i
def one(port, job):
    l, (n, f) = job; me = hero(port, "Bard", l, WEAPON, off=l >= 14 and WEAPON == "found")[0]; friends = [ally(port, max(1, int(l * f))) for _ in range(n)]; t = tactic("Bard", l); out = []
    for g in GAPS:
        r = call(port, "/api/party", dict(party=[dict(id=me, plan="attack", opener=t["opener"])] + [dict(id=a, plan="attack") for a in friends], target=dict(kind="generic", level=l + g, race="Human"), trials=60, maxRounds=80, lossWhen="any")); out.append(r)
    [call(port, "/api/close", dict(id=a)) for a in [me] + friends]; return out
if __name__ == "__main__":
    done = each([(l, p) for l in LEVELS for p in PACKS], one); json.dump({str(k): v for k, v in done.items()}, open("sim/data/level/followers.json", "w"))
    print(f"{WEAPON}: minutes a level, {WALK} s of walking a kill, sleeping off his own wounds; win% / rounds / XP a kill in brackets")
    for l in LEVELS:
        for n, f in PACKS:
            row = []
            for g, r in zip(GAPS, done[(l, (n, f))]):
                m = r["members"][0]; lost = m["takenPerRound"] * r["meanRounds"]; rest = lost / (5 + (l / 2 + 6) * 1.7) * 20; xp = m["xpPerKill"] * .94
                row.append(f"+{g}: " + (f"{need(l) / xp * (WALK + ROUND * r['meanRounds'] + rest) / 60:4.0f}" if r["winPct"] >= 90 and xp else "   -") + f" ({r['winPct']:.0f}% {r['meanRounds']:.0f}r {xp:.0f}xp)")
            print(f"L{l} {n} x {int(l * f):2d} | " + " | ".join(row))
