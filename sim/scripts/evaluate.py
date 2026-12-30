#!/usr/bin/env python3
"""The universal evaluation (sim/EVALUATION.md): one class, one set of tactics, the same real situations at every level band.
[PORTS=8771,8772,8773] [LEVELS=1,4,8] [KINDS=3] [TRIALS=8] python3 sim/scripts/evaluate.py Thief|Bard|Healer|Mage [found|newbie|crafted] [tactic]
Start the sims with SIMARENA=Plains (or nobody can kick dirt). Creatures and rooms are the analysed ones (creatures.json, packs.py), with the skills their class teaches.
Writes sim/data/level/eval_<class>_<weapon>[_<tactic>].json and prints one row a level.
Each cell: wins in %, and the health it cost in % of full. !! loses more than one in five, ! more than one in 33 or half his health."""
import json, os, statistics as st, sys, time
os.environ.setdefault("SKILLS", "class")
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf, packs as pk; from creatures import need, pays
LEVELS = [int(x) for x in os.environ.get("LEVELS", "1,4,8,12,16,20,25,30,35,40").split(",")]; KINDS, TRIALS = int(os.environ.get("KINDS", 3)), int(os.environ.get("TRIALS", 8))
BETWEEN = 30     # seconds from one fight to the next: walk, look, loot
ROWS = ["even", "above", "evil", "fighter", "caster", "jumped", "pair", "crowd", "hurt", "drained"]
HEAL = lambda l, con: 5 + l / 2 + min(con / 2, 13); MANA = lambda l, s: 25 + l / 12 + min((s["INTELLIGENCE"] + s["WISDOM"]) / 6, 5)    # every 20 s awake (coffeemud.ini FORMULA_*RECOVER)
PERMANA = lambda l: 2 * (4 * (l + 1) / 2 + 6 if l >= 14 else 3 * (l + 1) / 2 + 6 if l >= 6 else 2 * (l + 1) / 2 + 4) * min(1, .5 + l / 100) / max(10, (64 - 2 * (l - 14)) if l >= 14 else 56 - (l - 6) if l >= 6 else 51 - (l - 1))   # health a Healer gets for a point of mana from his best cure
def back(cls, l, hp, mana, sheet):
    """seconds until health and mana are back; a Healer prays his wounds away, which costs mana but no waiting for health"""
    h, r = HEAL(l, sheet["con"]), MANA(l, sheet["stats"]); alone = max(hp / h, mana / r)
    if cls != "Healer" or hp / h <= mana / r: return alone * 20
    k = PERMANA(l); return (hp + k * mana) / (h + k * r) * 20
def pick(mobs, level, lo, hi, test):
    """the commonest creatures of that kind between lo and hi levels from his own"""
    c = [(m["share"] * sum(s["n"] for s in m["spawns"] if s["steps"] is not None), m) for m in mobs if not m["law"] and lo <= pk.mid(m)["level"] - level <= hi and pk.mid(m)["hp"] and test(m)]
    return [[m] for n, m in sorted(c, key=lambda x: (-x[0], x[1]["name"])) if n > 0][:KINDS]
def scenes(mobs, P, by, level):
    plain = lambda m: m["cls"] == "mob" and not m["skills"]
    def gang(lo, hi):
        out = {}
        for k, r, share in P:
            who = [by[(n, k[1])] for n, c in k[0] for _ in range(c)]
            if k[2] and lo <= len(who) <= hi and -2 <= pk.mid(who[0])["level"] - level <= 1: out[k] = out.get(k, (0,))[0] + share, who
        return [w for _, w in sorted(out.values(), key=lambda x: -x[0])][:KINDS]
    even = pick(mobs, level, -1, 1, plain)
    return dict(even=even, above=pick(mobs, level, 3, 4, plain), evil=pick(mobs, level, -1, 1, lambda m: m.get("align") == "evil"), fighter=pick(mobs, level, -1, 1, lambda m: m["cls"] == "Fighter"), caster=pick(mobs, level, -1, 1, lambda m: m["cls"] in ("Mage", "Cleric", "Druid", "Bard")),
                jumped=pick(mobs, level, -1, 1, lambda m: m["aggressive"]), pair=gang(2, 2), crowd=gang(3, 5), hurt=even, drained=even)
def main(cls, weapon, name):
    mobs = json.load(open("sim/data/level/creatures.json")); by = {(m["name"], m["zone"]): m for m in mobs}; P = pk.packs(mobs); t0 = time.time(); S = {l: scenes(mobs, P, by, l) for l in LEVELS}
    def one(port, j):
        l, scene = j; i, sheet, _ = cf.hero(port, cls, l, weapon); rows = []
        for who in S[l][scene]:
            tac = cf.tactic(cls, l, name, who[0]); op = list(tac["opener"]); fx = list(tac.get("fx", []))
            if scene in ("jumped", "pair", "crowd"):                 # they get to him first: nothing of a stab from hiding, a pet is already there
                op = op[:-1] if any("$pet" in x for x in op) else []; fx = [x for x in fx if x != "Thief_Hide"]
            me = dict(id=i, plan="rules" if tac.get("rules") else "rotation" if tac.get("rotation") else "attack", rules=tac.get("rules", []), opener=op, rotation=tac.get("rotation", []), effects=fx, petTries=tac.get("tries", 1))
            if scene == "hurt": me["startHp"] = 50
            if cls == "Healer": me["startMana"] = cf.fresh(sheet["mana"], l)
            if scene == "drained": me["startMana"] = 10
            t = [pk.spec(m) for m in who]; b = dict(party=[me], pack=t, foeAI=True, trials=TRIALS, maxRounds=90)
            try: r = cf.call(port, "/api/party", b)
            except RuntimeError:
                for x in t: x["race"] = "Human"
                r = cf.call(port, "/api/party", b)
            m = r["members"][0]; rows.append(dict(who=[f'{x["name"]} ({pk.mid(x)["level"]})' for x in who], area=who[0]["zone"], win=r["winPct"], rounds=r["meanRounds"], lost=100 * max(0, m["takenPerRound"] * r["meanRounds"] - m["healedPerFight"]) / sheet["hp"],
                mana=100 * m["manaPerFight"] / max(1, sheet["mana"]), share=m["xpPerKill"] / (100 * (1 + (t[0]["level"] - l) / 6)), pet=r.get("pet"), petlost=r.get("petLostPct", 0), casts=m.get("petCasts", 0)))
            if r["winPct"] < 100: cf.call(port, "/api/close", dict(id=i)); i = cf.hero(port, cls, l, weapon)[0]
        cf.call(port, "/api/close", dict(id=i)); return dict(sheet=sheet, rows=rows)
    done = cf.each([(l, s) for l in reversed(LEVELS) for s in ROWS if S[l][s]], one); out = {}
    print(cls, weapon, name or "(its own tactics)", "%.0f s" % (time.time() - t0)); print("lvl   hp mana | " + " ".join(f"{s:>9}" for s in ROWS) + " | fights before a rest, minutes a level on even fights, pet; the same for evil ones")
    for l in LEVELS:
        row = {s: done[(l, s)] for s in ROWS if (l, s) in done}; cells = []
        if not row: continue
        sheet = next(iter(row.values()))["sheet"]
        for s in ROWS:
            v = row[s]["rows"] if s in row else []
            if not v: cells.append("-"); continue
            w, h = st.mean(x["win"] for x in v), st.mean(x["lost"] for x in v); cells.append(("!!" if w < 80 else "!" if w < 97 or (h > 50 and s != "hurt") else "") + f"{w:.0f} -{h:.0f}")
        end = ""
        for sc in ("even", "evil"):
            if sc not in row: end += "      -"; continue
            v = row[sc]["rows"]; lost, mana, rounds, win, share = (st.mean(x[k] for x in v) for k in ("lost", "mana", "rounds", "win", "share")); s = sheet["stats"]
            n = min(60 / max(lost, .1), 80 / max(mana, .1)); rest = back(cls, l, lost * sheet["hp"] / 100, mana * sheet["mana"] / 100, sheet)
            each = max(rounds * 4 + BETWEEN, rest + rounds * 4); row["sum" if sc == "even" else "sum_evil"] = d = dict(before=round(n, 1), seconds=round(each), minutes=round(need(l) / (pays(0) * share * max(.01, win / 100)) * each / 60, 1))
            end += f"{min(n, 99):4.0f} {d['minutes']:6.0f}   {v[0]['pet'] or ''}"
        print(f"{l:3d} {sheet['hp']:4d} {sheet['mana']:4d} | " + " ".join(f"{c:>9}" for c in cells) + " | " + end); out[l] = row
    json.dump(out, open(f"sim/data/level/eval_{cls}_{weapon}{'_' + name if name else ''}.json", "w"))
    bad = sorted(((x["win"], l, s, x["who"], x["area"]) for l, r in out.items() for s, d in r.items() if not s.startswith("sum") for x in d["rows"] if x["win"] < 80), key=lambda x: (x[1], x[0]))
    print("Worst:"); [print(f"  level {l} {s}: wins {w:.0f}% against {', '.join(who)} in {area}") for w, l, s, who, area in bad[:14]]
if __name__ == "__main__": main(sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "found", sys.argv[3] if len(sys.argv) > 3 else None)
