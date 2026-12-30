#!/usr/bin/env python3
"""Two 91 lives of every class: do the rewards of whole class families, collected first, make the weak teams fast enough to be worth it? Fight length of teams by type
(T backstabber, F fighter, B bard, H cleric, E mage, D druid) with nothing, or with a family's rewards on everyone. python3 sim/scripts/rounds.py [levels]  -> sim/data/level/rounds.json"""
import json, os, statistics as st, sys, time
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf, mixes as mx
STAFF = tuple((l, int(d * float(os.environ.get("STAFF", .75))), a) for l, d, a in cf.MADE["Fighter"])
cf.MADE.update(Enchanter=STAFF, Druid=STAFF)
# what both lives of every class of a family add to each later character
PACK = {"none": {}, "fighters": dict(attack=42, STRENGTH=6), "thieves": dict(damage=16, DEXTERITY=8), "clerics": dict(armor=-63), "mages": dict(), "both": dict(attack=42, STRENGTH=6, damage=16, DEXTERITY=8), "all": dict(attack=42, STRENGTH=6, damage=16, DEXTERITY=8, armor=-63, hp=120, CONSTITUTION=6, WISDOM=9, INTELLIGENCE=9, CHARISMA=5)}
TEAMS = "EEEE HHHH DDDD FFFF EEHH BEEH TEEH FEEH TBEE FBEE FFEE TBHH".split()
def main(levels, packs):
    t0 = time.time()
    def one(port, job):
        l, p = job; cache = {}; out = {}
        def got(c, n):
            if (c, n) not in cache:
                i, _, d = cf.hero(port, mx.WHO[c], l, "made"); b, s = d["base"], cf.build(mx.WHO[c], l)[0]; r = PACK[p]
                ops = [dict(op="stat", id=k, value=s[k] + v) for k, v in r.items() if k in s] + [dict(op="base", id=k, value=b[k] + v) for k, v in r.items() if k in b]
                if ops: cf.call(port, "/api/op", dict(id=i, ops=ops))
                cache[c, n] = i
            return cache[c, n]
        for mix in TEAMS:
            rows = []
            for race in mx.RACES[:3]:
                r = cf.call(port, "/api/party", dict(party=[mx.member(c, got(c, mix[:k].count(c)), l) for k, c in enumerate(mix)], pack=[dict(kind="generic", level=max(1, l - 2), race=race, hp=int(max(1, l - 2) * mx.HP))], foeAI=True, trials=8, maxRounds=60)); rows.append(r)
                if r["lossPct"] > 0 or any(m["deathPct"] for m in r["members"]): cache.clear()
            out[mix] = (round(st.mean(r["meanRounds"] for r in rows), 2), min(r["winPct"] for r in rows))
        return out
    D = cf.each([(l, p) for l in levels for p in packs], one); json.dump([[l, p, v] for (l, p), v in D.items()], open("sim/data/level/rounds.json", "w")); print("%.0f s" % (time.time() - t0))
    print("            " + " ".join(f"{t:>9}" for t in TEAMS))
    for l, p in sorted(D): print(f"{l:3d} {p:8}" + " ".join(f"{D[l, p][t][0]:6.1f}{'' if D[l, p][t][1] == 100 else '!%d' % D[l, p][t][1]:3}" for t in TEAMS))
if __name__ == "__main__": main([int(x) for x in sys.argv[1].split(",")] if len(sys.argv) > 1 else [10, 30, 60, 85], sys.argv[2].split(",") if len(sys.argv) > 2 else ["none", "fighters", "thieves", "all"])
