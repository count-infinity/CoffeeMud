#!/usr/bin/env python3
"""Which four level together fastest? Mixes of four plain characters of one level, simple tactics (thieves stab from hiding, the bard sings Valor, the healer cures who is low,
the rest attack), against the creatures of an instance copy. python3 sim/scripts/mixes.py [levels] [mixes]   (sims up on 8771-8773)  -> sim/data/level/mixes.json"""
import json, os, statistics as st, sys, time
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf, solo_copy as sc
BIG = ("DEXTERITY", 18, 0), ("CONSTITUTION", 18, 0)
def like(base, **kw): d = dict(cf.CLS[base]); d.update(kw); return d
FIGHT = dict(race="Human", start=dict(STRENGTH=18, INTELLIGENCE=6, DEXTERITY=14, CONSTITUTION=14, CHARISMA=6, WISDOM=12), bonus=1, trains=3, practices=5, weapon="sword", want=(("STRENGTH", 25, 0),) + BIG)
cf.CLS.update(Assassin=like("Thief", charClass="Assassin", skills=[(1, "Specialization_Sword"), (2, "Thief_Hide"), (10, "Thief_BackStab"), (15, "Skill_Attack2"), (16, "Skill_AttackHalf")]),
    Fighter=dict(FIGHT, skills=[(1, "Specialization_Sword"), (8, "Skill_Attack2"), (9, "Fighter_CritStrike"), (18, "Skill_Attack3")]),
    Druid=dict(FIGHT, weapon="mace", start=dict(STRENGTH=14, INTELLIGENCE=6, DEXTERITY=12, CONSTITUTION=18, CHARISMA=6, WISDOM=14), want=(("CONSTITUTION", 22, 0), ("STRENGTH", 18, 0), ("DEXTERITY", 18, 0)), skills=[]),
    Enchanter=like("Mage", charClass="Enchanter", skills=[(8, "Spell_Lightning")]))
cf.MADE.update(Thief=sc.BLADE, Assassin=sc.BLADE, Bard=sc.BLADE, Fighter=sc.BLADE, Healer=sc.MAUL)
HP = float(os.environ.get("HP", 16))    # hit points a level: 14-20 in the live logs, twice the stock creature
WHO = dict(T="Thief", A="Assassin", B="Bard", H="Healer", E="Enchanter", D="Druid", F="Fighter")
MIXES = "THED TBHE TBHD TBHF TABH TABF TAHF BHEF BHED".split(); RACES = ("Deer", "Troll", "Spider", "Bear"); GAPS = (-3, 0)
def member(c, i, l):
    m = dict(id=i, plan="attack", opener=["kill $t"], effects=[])
    if c in "TA" and l >= 10: m.update(opener=["wait", "backstab $t"], effects=["Thief_Hide"])
    if c == "B": m.update(opener=["sing valor", "kill $t"])
    if c == "H": m.update(plan="rules", rules=[f'lowest < 50 : pray "{cf.cure(l)}" $lowest'])
    return m
def main(levels, mixes):
    t0 = time.time()
    def one(port, l):
        out = {}; cache = {}
        def got(c, n):    # a second bard is another character
            if (c, n) not in cache: cache[c, n] = cf.hero(port, WHO[c], l, "made" if WHO[c] in cf.MADE else "found")[0]
            return cache[c, n]
        for mix in mixes:
            rows = []
            for g in GAPS:
                for race in RACES:
                    b = lambda: dict(party=[member(c, got(c, mix[:k].count(c)), l) for k, c in enumerate(mix)], pack=[dict(kind="generic", level=max(1, l + g), race=race, hp=int(max(1, l + g) * HP))], foeAI=True, trials=12, maxRounds=40)
                    r = cf.call(port, "/api/party", b()); rows.append(r)
                    if r["lossPct"] > 0 or r["timeoutPct"] > 0 or any(m.get("deathPct", m.get("downPct", 0)) for m in r["members"]): cache.clear()
            out[mix] = dict(win=st.mean(r["winPct"] for r in rows), rounds=st.mean(r["meanRounds"] for r in rows), warn=sorted({w for r in rows for w in r["warnings"]})[:3],
                            dmg=[round(st.mean(r["members"][k].get("dealtPerRound", 0) for r in rows)) for k in range(4)], took=[round(st.mean(r["members"][k].get("takenPerRound", 0) for r in rows)) for k in range(4)], keys=sorted(rows[0]["members"][0]))
        return out
    D = cf.each([(l) for l in levels], one); old = {}
    json.dump(D, open("sim/data/level/mixes.json", "w")); print("%.0f s" % (time.time() - t0))
    for l in sorted(D):
        for m, v in D[l].items(): print(l, m, f"win {v['win']:.0f}% rounds {v['rounds']:.2f} dmg/round {v['dmg']} took {v['took']}", v["warn"][:2])
    if D: print(next(iter(next(iter(D.values())).values()))["keys"])
if __name__ == "__main__": main([int(x) for x in sys.argv[1].split(",")] if len(sys.argv) > 1 else [10, 25, 45, 61, 80], sys.argv[2].split(",") if len(sys.argv) > 2 else MIXES)
