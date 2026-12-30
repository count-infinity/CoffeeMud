#!/usr/bin/env python3
"""Which spells are worth making permanent? The usual four (thief, bard, healer, enchanter) at one level against the creatures of a copy, with one more spell on somebody each time.
SIMARENA=Plains sims up on 8771-8773. [L=85] [TRIALS=16] python3 sim/scripts/permanent.py [case ...]   a case: T:Haste+Frenzy,B:Haste   -> sim/data/level/permanent_<L>.json"""
import json, os, statistics as st, sys, time
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf, mixes as mx
L, TRIALS, MIX = int(os.environ.get("L", 85)), int(os.environ.get("TRIALS", 16)), "TBHE"
RACES, GAPS = ("Troll", "Spider", "Bear"), (-4, -1)
CASES = "none T:Haste T:Frenzy T:GiantStrength T:GraceOfTheCat T:Stoneskin T:ImprovedInvisibility T:Haste+Frenzy B:Haste B:Frenzy H:Haste E:Haste E:Stoneskin T:Haste+Stoneskin,B:Haste none2".split()
def main(cases):
    t0 = time.time()
    def one(port, case):
        extra = {} if case.startswith("none") else {p.split(":")[0]: ["Spell_" + s for s in p.split(":")[1].split("+")] for p in case.split(",")}
        got = {c: cf.hero(port, mx.WHO[c], L, "made" if mx.WHO[c] in cf.MADE else "found") for c in MIX}; rows = []
        for g in GAPS:
            for race in RACES:
                P = [mx.member(c, got[c][0], L) for c in MIX]
                for c, m in zip(MIX, P): m["effects"] = m["effects"] + extra.get(c, [])
                rows.append(cf.call(port, "/api/party", dict(party=P, pack=[dict(kind="generic", level=L + g, race=race, hp=int((L + g) * mx.HP))], foeAI=True, trials=TRIALS, maxRounds=40, effectLevel=L)))
        for c in MIX: cf.call(port, "/api/close", dict(id=got[c][0]))
        k = lambda f, i: round(st.mean(r["members"][i].get(f, 0) for r in rows))
        return dict(rounds=st.mean(r["meanRounds"] for r in rows), win=st.mean(r["winPct"] for r in rows), dealt=[k("dealtPerRound", i) for i in range(4)], took=[k("takenPerRound", i) for i in range(4)],
                    lost=st.mean(sum(m["takenPerRound"] for m in r["members"]) * r["meanRounds"] for r in rows), warn=sorted({w for r in rows for w in r["warnings"]})[:3])
    D = cf.each(cases, one); json.dump(D, open(f"sim/data/level/permanent_{L}{os.environ.get('OUT', '')}.json", "w")); base = [D[c] for c in D if c.startswith("none")]
    b, h = st.mean(x["rounds"] for x in base) if base else 1, st.mean(x["lost"] for x in base) if base else 1
    print("%.0f s" % (time.time() - t0))
    for c in cases:
        v = D[c]; print(f"{c:28s} rounds {v['rounds']:.2f} ({100 * (v['rounds'] / b - 1):+.0f}%)  damage taken a fight {v['lost']:.0f} ({100 * (v['lost'] / h - 1):+.0f}%)  win {v['win']:.0f}  dealt {v['dealt']} took {v['took']} {v['warn'][:2]}")
if __name__ == "__main__": main(sys.argv[1:] or CASES)
