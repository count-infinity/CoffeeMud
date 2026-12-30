#!/usr/bin/env python3
"""Turns thief_sweep.py's output into the small tables the stats page reads: python3 sim/scripts/thief_data.py IN OUTDIR"""
import json, os, sys
src, out = sys.argv[1], sys.argv[2]
d = json.load(open(src)); os.makedirs(out, exist_ok=True)
CODE = [{"label": n, "value": open(os.path.join(os.path.dirname(os.path.abspath(__file__)), n)).read(), "type": "code", "lang": "python"} for n in ("thief_sweep.py", "thief_data.py")]
def save(name, rows):
    json.dump({"rows": rows, "meta": CODE + [{"label": "Fights per run", "value": str(d["trials"])}]}, open(os.path.join(out, name), "w"), separators=(",", ":"))
    print(name, len(rows), "rows", os.path.getsize(os.path.join(out, name)), "bytes")
def foe(t, r): return dict(level=t["level"], hp=t["hp"], armor=r["foeSheet"]["defence"], prowess=r["foeSheet"]["prowess"], str=r["foeStats"]["STRENGTH"], dex=r["foeStats"]["DEXTERITY"])
T, seen = d["targets"], {}
sweep, checks, mobs = [], [], {}
for x in d["runs"]:
    c, r = x["cfg"], x["r"]
    if "error" in r: continue
    t = d["mobs"][x["target"]] if x["kind"] == "mob" else T[x["target"]]
    f = foe(t, r)
    if x["kind"] != "mob": seen[x["target"]] = dict(name=t["name"], zone=t["zone"], race=t["race"], **f)
    if c["speed"] == 1 and x["kind"] != "mob":        # the page uses the formulas for the three creatures only
        checks.append(dict(what=x["kind"], creature=t["name"], attack=c["attack"], damage=c["damage"], armor=c["armor"] - 10, str=c["STR"], dex=c["DEX"] + 1, hp=c["hp"], sneak=c["sneak"], bs=c["bs"], opener=c["opener"],
                           win=r["winPct"], fights=r["fights"], **{"foe" + k.capitalize(): v for k, v in f.items()}))
    if (x["kind"] == "sweep" and x["sweep"] in ("attack", "damage", "armor", "STR", "DEX", "hp")) or (x["kind"] == "prof" and x["sweep"] in ("sneak", "bs")):
        s = x["sweep"]; v = c[s] - 10 if s == "armor" else c[s] + 1 if s == "DEX" else c[s]
        o = c["opener"] if x["kind"] == "prof" else "skills" if c["opener"] == "backstab" else "kill"
        sweep.append(dict(stat=s, value=v, level=t["level"], open=o, win=r["winPct"], cost=round(100 * r["takenPerFight"] / c["hp"], 2) if r["winPct"] >= 99.5 else None, fights=r["fights"], heHits=r["heroHitPct"], itHits=r["foeHitPct"], takenPerRound=r["takenPerRound"]))
    if x["kind"] == "mob":
        m = mobs.setdefault(x["target"], dict(key="%s/%s" % (t["zone"], t["name"]), name=t["name"], zone=t["zone"], level=t["level"], hp=t["hp"], armor=t["defence"], prowess=t["prowess"]))
        k = "Skills" if c["opener"] == "backstab" else "Plain"
        m["win" + k] = r["winPct"]; m["lost" + k] = r["takenPerFight"]
save("foes.json", [seen[k] for k in ("L6", "L10", "L14")]); save("sweep.json", sweep); save("checks.json", checks); save("mobs.json", list(mobs.values()))
