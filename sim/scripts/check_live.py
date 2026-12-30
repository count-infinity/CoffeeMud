#!/usr/bin/env python3
"""Step 2 of sim/LEVELING-PLAN.md: the sim against Gulliver's real lone fights (sim/scripts/livefights.py makes the list).
PORT=8771 python3 sim/scripts/check_live.py    -- a sim has to be up on PORT; it's only given a copy of Gulliver."""
import json, os, statistics as st, urllib.request, urllib.error
PORT = os.environ.get("PORT", "8771"); SWORD = {8: 13, 9: 10, 10: 10}  # set from one creature only (sludge worm at 8, raven at 9-10); the others are predictions
ROLLS, EACH = 12, 25  # every call rolls the creature's health anew, so many small calls
def call(path, body=None):
    r = urllib.request.Request(f"http://127.0.0.1:{PORT}{path}", data=None if body is None else json.dumps(body).encode(), headers={"X-Sim": "1", "Content-Type": "application/json"}, method="GET" if body is None else "POST")
    try: return json.load(urllib.request.urlopen(r, timeout=100))
    except urllib.error.HTTPError as e: raise RuntimeError(e.read().decode()[:200])
# creature -> level (from what the kill paid, 100 x (1 + gap/6)), race
WHO = {"a giant sludge worm": (7, "Worm"), "a worm trail parasite": (6, "Worm"), "a shadow raven": (9, "Raven"), "a snarling coyote": (10, "Coyote"),
       "a white stripe badger": (8, "Badger"), "a foulspawn mangler": (11, "Human"), "a slag devil": (11, "Human"), "a nanny": (5, "Human"), "an apprentice healer": (5, "Human")}
ME = {8: dict(hp=140, con=13), 9: dict(hp=152, con=13), 10: dict(hp=165, con=13)}
def hero(level, armor, prowess):
    i = call("/api/new", {"name": "Gull", "race": "Dwarf", "charClass": "Fighter", "level": level, "gear": False, "stats": dict(STRENGTH=19, INTELLIGENCE=12, DEXTERITY=11, CONSTITUTION=12, CHARISMA=10, WISDOM=18)})["id"]
    call("/api/op", {"id": i, "ops": [{"op": "addItem", "kind": "weapon", "name": "a short sword", "level": 1}, {"op": "item", "i": 0, "damage": SWORD[level]}, {"op": "wear", "last": True, "slot": "wield"}, {"op": "base", "id": "hp", "value": ME[level]["hp"]}]})
    b = {"armor": 100, "attack": 0}
    for _ in range(5):
        s = call("/api/char?id=" + i); b["armor"] -= armor - s["sheet"]["defence"]; b["attack"] = s["base"].get("attack", 0) + prowess - s["sheet"]["prowess"]
        call("/api/op", {"id": i, "ops": [{"op": "base", "id": k, "value": v} for k, v in b.items()]})
    return i, call("/api/char?id=" + i)["sheet"]
if __name__ == "__main__":
    live = {}
    for f in json.load(open("sim/data/level/livefights.json")):
        if f["mob"] in WHO and f["level"] in ME and f.get("xp"): live.setdefault((f["level"], f["armor"], f["prowess"], f["mob"]), []).append(f)
    heroes = {}; R = []
    for k in sorted(live):
        lvl, arm, pro, mob = k; v = live[k]
        if (lvl, arm, pro) not in heroes: heroes[(lvl, arm, pro)] = hero(lvl, arm, pro)
        i, sheet = heroes[(lvl, arm, pro)]; ml, race = WHO[mob]
        t = {"kind": "generic", "level": ml, "race": race}
        body = {"attacker": i, "target": t, "tactics": {"plan": "attack", "opener": ["kill $t"]}, "trials": EACH, "maxRounds": 200}
        try: call("/api/fight", dict(body, trials=5))
        except RuntimeError: t["race"] = "Human"
        many = [call("/api/fight", body) for _ in range(ROLLS)]; r = {q: st.mean(x[q] for x in many) for q in ("meanRounds", "dealtPerRound", "takenPerRound")}
        n = sum(len(f["dealt"]) for f in v); row = dict(mob=f"{lvl} v {mob} ({ml})", n=len(v), rounds=(n / len(v), r["meanRounds"]), dealt=(sum(sum(f["dealt"]) for f in v) / n, r["dealtPerRound"]), taken=(sum(sum(f["taken"]) for f in v) / n, r["takenPerRound"]))
        R.append(row); print(f'{row["mob"]:42s} x{row["n"]} ' + "  ".join(f"{q} live {row[q][0]:5.1f} sim {row[q][1]:5.1f}" for q in ("rounds", "dealt", "taken")))
    for q in ("rounds", "dealt", "taken"):
        w = sum(x["n"] for x in R); a = sum(x[q][0] * x["n"] for x in R) / w; b = sum(x[q][1] * x["n"] for x in R) / w; print(f"{q}: live {a:.1f}, sim {b:.1f} ({100 * (b / a - 1):+.0f}%)")
