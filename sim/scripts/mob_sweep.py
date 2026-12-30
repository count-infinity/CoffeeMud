"""Fight every analyzed mob of levels 5-14 in data/coffeemud_scrape.db with the party (run from the repo root with the sim
running: sh sim.sh; it loads the party itself; LIMIT=n for a quick run). Prints one JSON line per mob; writes OUT."""
import json, sys, re, sqlite3, os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from simparty import call, setup
OUT = os.environ.get("OUT", "sim/data/mobs_party.json")
# read-only: the user's scrape database is never written
db = sqlite3.connect("file:data/coffeemud_scrape.db?mode=ro", uri=True)
rows = db.execute("""SELECT zone, name, MAX(level), race, class, MAX(max_hp), armor, prowess, stats, COUNT(*)
                     FROM mob_analyses WHERE level BETWEEN 5 AND 14 GROUP BY zone, name ORDER BY MAX(level), zone""").fetchall()
STAT = {"Str": "STRENGTH", "Int": "INTELLIGENCE", "Dex": "DEXTERITY", "Con": "CONSTITUTION", "Cha": "CHARISMA", "Wis": "WISDOM"}
def num(s):
    m = re.search(r"\((-?\d+)\)", s or ""); return int(m.group(1)) if m else None
ids = setup()
LIMIT = int(os.environ.get("LIMIT", "0"))   # fight only the first N mobs (0: all)
if LIMIT: rows = rows[:LIMIT]
party = [{"id": ids["Ganymede"], "plan": "attack"},
         {"id": ids["Ghast"], "plan": "rules", "rules": ["self missing Armor : sing armor"]},
         {"id": ids["Gallows"], "plan": "rules", "rules": ["lowest < 45 : pray \"cure serious wounds\" $lowest", "lowest < 70 & mana > 30 : pray \"cure light wounds\" $lowest"]}]
out = []
for zone, name, lvl, race, cls, hp, armor, prow, stats, n in rows:
    spec = {"kind": "observed", "level": lvl, "name": name, "race": (race or "Human").replace(" ", "").replace("-", ""), "hp": hp}
    if num(armor) is not None: spec["defence"] = num(armor)
    if num(prow) is not None: spec["prowess"] = num(prow)
    st = {STAT[k]: int(v) for k, v in re.findall(r"(Str|Int|Dex|Con|Cha|Wis) (\d+)/", stats or "")}
    if st: spec["stats"] = st
    try:
        r = call("/api/party", {"party": party, "target": spec, "trials": 120, "maxRounds": 80, "lossWhen": "any"})
    except SystemExit as e:
        if "race" in str(e).lower():
            spec["race"] = "Human"; r = call("/api/party", {"party": party, "target": spec, "trials": 120, "maxRounds": 80, "lossWhen": "any"})
        else:
            print("skip", zone, name, e); continue
    ms = {x["name"]: x for x in r["members"]}
    rec = dict(zone=zone, name=name, level=lvl, cls=cls, hp=hp, armor=num(armor), prowess=num(prow), win=r["winPct"],
               down=r.get("anyDeathPct", 0), rounds=r["meanWinRounds"], taken=round(r["takenPerRound"] * r["meanWinRounds"]),
               healMana=ms["Gallows"].get("manaPerFight", 0), xp=sum(x.get("xpPerFight", 0) for x in ms.values()))
    out.append(rec)
    print(json.dumps(rec), flush=True)
json.dump(out, open(OUT, "w"))
