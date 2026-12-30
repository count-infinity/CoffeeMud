#!/usr/bin/env python3
"""What Monster Summoning brings at each mage level: python3 sim/scripts/summons.py [casts]  (sims up; about a minute)  -> sim/data/level/summons.json"""
import collections, json, os, sys
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf
N = int(sys.argv[1]) if len(sys.argv) > 1 else 10
def one(port, l):
    i = cf.hero(port, "Mage", l)[0]; r = cf.call(port, "/api/script", dict(chars=[i], steps=[dict(who=i, rest=True), dict(who=i, cmd='cast "monster summoning"')] * N)); cf.call(port, "/api/close", dict(id=i))
    return [next(((x["name"], x["level"]) for x in s["room"] if x["follows"] == "Mage"), None) for s in r["steps"][1::2]]
O = cf.each([int(x) for x in os.environ["LEVELS"].split(",")] if "LEVELS" in os.environ else range(7, 92, 3), one); json.dump(O, open("sim/data/level/summons.json", "w"))
for l, v in sorted(O.items()):
    got = [x for x in v if x]; print(f"{l:3d}: fizzled {len(v)-len(got)}/{len(v)}, at or above his level {sum(x[1] >= l for x in got)}/{len(got)}   levels {dict(sorted(collections.Counter(x[1] for x in got).items()))}  e.g. {', '.join(sorted({x[0] for x in got})[:4])}")
