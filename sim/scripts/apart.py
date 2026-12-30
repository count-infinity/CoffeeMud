#!/usr/bin/env python3
"""Together or apart? Step 1 for apart_days.py: how each class fights alone, and four together, against every real creature near its level and against the creatures of an instance copy.
SIMARENA=Plains sims up. [PORTS=..] [LEVELS=1,4,..] [KINDS=160] [TRIALS=10] python3 sim/scripts/apart.py real|copy Thief|Bard|Healer|Mage|Fighter|Druid|team   -> sim/data/level/apart_<real|copy>_<who>.json
Everyone has the best two-hander cm craft makes and crafted armour (the mage: a summoned monster in front, one missile, then hands off). Creatures have the skills their class teaches.
Creatures of a copy: L-5 to L (whoever steps in first sets L), HP a level from HP=16 (live logs 14-20; the stock creature has 10). team = thief, bard, healer, enchanter as in mixes.py.
A row: name, zone, level, win %, rounds, lost (health points, of the one hurt most), share (of the 94 a lone kill pays: 1, less with a pet), mana."""
import json, os, statistics as st, sys, time
os.environ.setdefault("SKILLS", "class"); os.environ.setdefault("KINDS", "160")
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf, mixes as mx
RACES, GAPS, HP = ("Deer", "Lizard", "Troll", "Spider", "Rat", "Bear"), (-5, -4, -3, -2, -1, 0), float(os.environ.get("HP", 16)); TEAM = "TBHE"
NEXT = os.environ.get("NEXT")    # NEXT=bolt: the team is team.py's Thief, Healer, Enchanter, Druid with that tactic (PERMS=1: with Gamble's permanents); file apart_<real|copy>_team<OUT>.json
if NEXT: import team as nx
LEVELS = [int(x) for x in os.environ["LEVELS"].split(",")] if "LEVELS" in os.environ else list(range(1, 92, 3))
def weapon(cls): return "made" if cls in cf.MADE else "found"
def heroes(port, who, l):
    if who == "team" and NEXT: return nx.heroes(port, l)
    if who == "team": return [cf.hero(port, mx.WHO[c], l, weapon(mx.WHO[c]))[:2] for c in TEAM]
    return [cf.hero(port, who, l, weapon(who))[:2]]
def party(who, l, H, foe):
    if who == "team" and NEXT: return nx.party(l, [i for i, _ in H], NEXT.split("+"))
    if who == "team": return [dict(mx.member(c, i, l), **(dict(plan="rules", rules=['mana > 20 : cast "lightning" $t']) if c == "E" and l >= 8 and os.environ.get("BOLT") else {})) for c, (i, _) in zip(TEAM, H)]
    i, sheet = H[0]; t = cf.tactic(who, l, None, foe) if who in ("Thief", "Bard", "Healer", "Mage") else cf.TACTICS["attack"]
    me = dict(id=i, plan="rules" if t.get("rules") else "rotation" if t.get("rotation") else "attack", rules=t.get("rules", []), opener=t["opener"], rotation=t.get("rotation", []), effects=t.get("fx", []), petTries=min(t.get("tries", 1), 2 if l < 20 else 6))
    if who == "Healer": me["startMana"] = cf.fresh(sheet["mana"], l)
    return [me]
def bout(port, who, l, H, t, foe, trials):
    b = lambda: dict(party=party(who, l, H, foe), pack=[t], foeAI=True, trials=trials, maxRounds=60)
    try: r = cf.call(port, "/api/party", b())
    except RuntimeError: t["race"] = "Human"; r = cf.call(port, "/api/party", b())
    M = r["members"]; lost = max((max(0, m["takenPerRound"] * r["meanRounds"] - m["healedPerFight"]) / s["hp"], s["hp"]) for m, (_, s) in zip(M, H))
    return dict(win=r["winPct"], rounds=round(r["meanRounds"], 2), lost=round(lost[0] * H[0][1]["hp"], 1), mana=round(M[0]["manaPerFight"], 1), share=round(min(1, M[0]["xpPerKill"] / max(1, 100 * (1 + (t["level"] - l) / 6))), 3) if who == "Mage" else 1,
                bad=r["lossPct"] > 0 or r["timeoutPct"] > 0 or any(m.get("deathPct", 0) for m in M) or any("starting state" in w for w in r["warnings"]))
def main(what, who):
    t0 = time.time(); mobs = json.load(open("sim/data/level/creatures.json")); full = int(os.environ.get("TRIALS", 6 if who == "team" else 10))
    def one(port, job):
        l, part = job; H = heroes(port, who, l); out = []
        if what == "real": todo = [(dict(name=m["name"], zone=m["zone"], n=round(n, 1)), dict(kind="observed", level=v["level"], name=m["name"], race=(m["race"] or "Human").replace(" ", "").replace("-", ""), hp=v["hp"], stats=v["stats"], align=m.get("align", "neutral"),
                                   **({"defence": v["armor"]} if v["armor"] is not None else {}), **({"prowess": v["prowess"]} if v["prowess"] is not None else {}), **cf.taught(m, v["level"])), m) for n, m, v in cf.prey(mobs, l)][part::3]
        else: todo = [(dict(name=r, zone="copy", gap=g), dict(kind="generic", level=max(1, l + g), race=r, hp=int(max(1, l + g) * HP)), dict(align="neutral")) for g in GAPS[part::3] for r in RACES]
        for head, t, foe in todo:
            r = bout(port, who, l, H, t, foe, min(3, full - 1) if what == "real" else full)
            if r["win"] < 60:                       # his doing, or something left on him by the last one? once more, fresh
                if r["bad"]: [cf.call(port, "/api/close", dict(id=i)) for i, _ in H]; H = heroes(port, who, l); r = bout(port, who, l, H, t, foe, 3)
            if what == "real" and r["win"] >= 60: r = bout(port, who, l, H, t, foe, full)
            if r.pop("bad"): [cf.call(port, "/api/close", dict(id=i)) for i, _ in H]; H = heroes(port, who, l)
            out.append(dict(head, level=t["level"], **r))
        [cf.call(port, "/api/close", dict(id=i)) for i, _ in H]; return dict(sheet=H[0][1], rows=out)
    R = cf.each([(l, p) for l in reversed(LEVELS) for p in range(3)], one); D = {}
    for (l, _), v in sorted(R.items()): D.setdefault(l, dict(sheet=v["sheet"], rows=[]))["rows"] += v["rows"]
    f = f"sim/data/level/apart_{what}_{who}{os.environ.get('OUT', '')}.json"; old = json.load(open(f)) if os.path.exists(f) and "LEVELS" in os.environ else {}
    old.update({str(k): v for k, v in D.items()}); json.dump({k: old[k] for k in sorted(old, key=int)}, open(f, "w")); print(what, who, "%.0f s" % (time.time() - t0), flush=True)
    for l in sorted(D):
        s, g = D[l]["sheet"], {}
        for r in D[l]["rows"]: g.setdefault(r["level"] - l, []).append(r)
        print(f"{l:3d} hp{s['hp']} dmg{s['damage']} | " + "  ".join(f"{k:+d}: {st.mean(x['win'] for x in v):.0f}% {st.mean(x['rounds'] for x in v):.1f}r -{100 * st.mean(x['lost'] for x in v) / s['hp']:.0f}%" + (f" x{st.mean(x['share'] for x in v):.2f}" if who == "Mage" else "") for k, v in sorted(g.items()) if k in (-5, -3, -1, 0, 2, 4)))
if __name__ == "__main__": main(sys.argv[1], sys.argv[2])
