#!/usr/bin/env python3
"""A lone character in an instance copy: the kinds of creature the copies hold, from 5 levels below to 6 above, with his best crafted two-hander (cm craft's numbers).
python3 sim/scripts/solo_copy.py Thief|Healer|Bard [levels] [damage factor]   (sims up on 8771-8773)  -> sim/data/level/solo_<class>.json"""
import json, os, statistics as st, sys, time
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf
BLADE = ((8, 38, -11), (12, 40, -1), (18, 50, -6), (22, 55, -6), (25, 59, -6), (30, 78, -21), (35, 85, -21), (40, 86, -11), (45, 90, -6), (50, 94, -6), (55, 102, -6), (60, 127, -31), (65, 134, -30), (70, 136, -30), (75, 139, -28), (80, 140, -25), (85, 144, -25), (90, 146, -20))
MAUL = ((8, 55, -16), (12, 61, -16), (22, 63, -1), (50, 112, -24), (60, 126, -25), (65, 161, -30), (70, 163, -30), (75, 165, -28), (80, 167, -25), (85, 171, -25), (90, 174, -25))
cf.MADE = dict(Thief=BLADE, Bard=BLADE, Healer=MAUL)
RACES = ("Deer", "Lizard", "Troll", "Spider", "Rat", "Bear"); GAPS = (-5, -3, -1, 1, 2, 3, 4, 5, 6)
def main(cls, levels):
    t0 = time.time()
    def one(port, job):
        l, gaps = job; i, sheet, _ = cf.hero(port, cls, l, "made"); out = {}
        for g in gaps:
            rows = []
            for race in RACES:
                t = dict(kind="generic", level=l + g, race=race); tac = cf.tactic(cls, l, None, dict(align="neutral"))
                go = (lambda n: cf.rules(port, i, t, tac, sheet, n, 40)) if tac.get("rules") else (lambda n: cf.fight(port, i, t, tac, n, 40))
                try: r = go(20)
                except RuntimeError: t["race"] = "Human"; r = go(20)
                rows.append(r)
                if r["lossPct"] > 0 or r["timeoutPct"] > 0: cf.call(port, "/api/close", dict(id=i)); i = cf.hero(port, cls, l, "made")[0]
            out[g] = dict(win=st.mean(r["winPct"] for r in rows), worst=min(r["winPct"] for r in rows), rounds=st.mean(r["meanRounds"] for r in rows), lost=100 * st.mean(r["takenPerFight"] for r in rows) / sheet["hp"])
        cf.call(port, "/api/close", dict(id=i)); return dict(sheet=sheet, gaps=out)
    jobs = [(l, g) for l in levels for g in (GAPS[::2], GAPS[1::2])]; R = cf.each(jobs, one); D = {}
    for (l, _), v in R.items(): D.setdefault(l, dict(sheet=v["sheet"], gaps={}))["gaps"].update(v["gaps"])
    json.dump(D, open(f"sim/data/level/solo_{cls}.json", "w")); print(cls, "%.0f s" % (time.time() - t0))
    for l in sorted(D):
        s = D[l]["sheet"]; print(f"{l} hp{s['hp']} dmg{s['damage']} pro{s['prowess']} | " + "  ".join(f"{g:+d}: {v['win']:.0f}%({v['worst']:.0f}) {v['rounds']:.1f}r -{v['lost']:.0f}%" for g, v in sorted(D[l]["gaps"].items())))
if __name__ == "__main__": main(sys.argv[1], [int(x) for x in sys.argv[2].split(",")] if len(sys.argv) > 2 else [37, 46, 55, 61, 70, 80, 90])
