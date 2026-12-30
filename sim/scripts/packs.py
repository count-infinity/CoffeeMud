#!/usr/bin/env python3
"""Who attacks together: every room we know with creatures that attack on sight, fought whole, by a lone character.
[JOIN=1] SKILLS=class OUT=_packs python3 sim/scripts/packs.py Thief found   -> sim/data/level/packs_<class>_<weapon><OUT>.json, for day.py (PACKS=that file)
Start the sims with SIMARENA=Plains. A pack is what stood there together: the kinds seen in at least half the looks at the room, as many as were there at once (5 at most, the
strongest first), and of those the ones seen attacking first. JOIN=1 also counts friends that nobody has seen doing it: two or more of one race in a room, not aggressive,
help each other once he strikes. Each is fought twice over: he still gets to hide and stab the strongest, and they get to him first; a mean of the two."""
import collections, json, os, sqlite3, sys
sys.path.insert(0, os.path.dirname(__file__)); import class_fights as cf
JOIN = os.environ.get("JOIN") == "1"; TRIALS = 12
def mid(m): return sorted(m["seen"], key=lambda x: x["level"])[len(m["seen"]) // 2]
def packs(mobs):
    """[(key, room, chance that it's there)]; key: ((name, how many), ...) and the area; strongest first"""
    db = sqlite3.connect("file:data/coffeemud_scrape.db?mode=ro", uri=True); by = {(m["name"], m["zone"]): m for m in mobs if not m["law"]}
    looks = collections.defaultdict(list); out = []
    for n, z, r, t, k in db.execute("select name,zone,room_num,times_seen,max_seen from mob_sightings"): looks[r].append((n, z, t or 1, k or 1))
    steps = {s["room"]: s["steps"] for m in by.values() for s in m["spawns"]}
    for r, v in looks.items():
        if steps.get(r) is None: continue
        most = max(x[2] for x in v); there = [(by[x[:2]], x[3]) for x in v if x[2] * 2 >= most and x[:2] in by]
        gang = [x for x in there if x[0]["aggressive"]]
        if JOIN and not gang:
            race = collections.Counter()
            for m, k in there: race[m["race"]] += k
            best = race.most_common(1)
            if best and best[0][1] > 1: gang = [x for x in there if x[0]["race"] == best[0][0]]
        if not gang: continue
        gang.sort(key=lambda x: (-mid(x[0])["level"], x[0]["name"])); left, key = 5, []
        for m, k in gang:
            k = min(k, left); left -= k
            if k: key.append((m["name"], k))
        out.append(((tuple(key), gang[0][0]["zone"], any(m["aggressive"] for m, _ in gang)), r, min(m["share"] for m, _ in gang)))
    return out
def spec(m):
    v = mid(m); t = dict(kind="observed", level=v["level"], name=m["name"], race=(m["race"] or "Human").replace(" ", "").replace("-", ""), hp=v["hp"], stats=v["stats"], align=m.get("align", "neutral"))
    if v["armor"] is not None: t["defence"] = v["armor"]
    if v["prowess"] is not None: t["prowess"] = v["prowess"]
    t.update(cf.taught(m, v["level"])); return t
def main(cls, weapon):
    mobs = json.load(open("sim/data/level/creatures.json")); by = {(m["name"], m["zone"]): m for m in mobs}; P = packs(mobs); kinds = sorted({k for k, _, _ in P}, key=str)
    print(len(P), "rooms,", len(kinds), "different packs; rooms by size:", sorted(collections.Counter(sum(n for _, n in k[0]) for k, _, _ in P).items()))
    lv = {k: [mid(by[(n, k[1])])["level"] for n, c in k[0] for _ in range(c)] for k in kinds}
    if "count" in sys.argv: return
    jobs = []
    for l in cf.LEVELS:
        todo = [k for k in kinds if l - 6 <= lv[k][0] <= l + 5]; jobs += [(l, tuple(todo[j::3])) for j in range(3) if todo[j::3]]
    def one(port, job):
        l, todo = job; fresh = lambda: cf.hero(port, cls, l, weapon)[0]; i, sheet, _ = cf.hero(port, cls, l, weapon); rows = []; tac = cf.tactic(cls, l, None, dict(align="evil"))["opener"][-1]
        for k in todo:
            t = [spec(by[(n, k[1])]) for n, c in k[0] for _ in range(c)]; got = []
            for op in (["wait", tac] if not k[2] else [tac], []) if k[2] else (["wait", tac],):
                b = dict(party=[dict(id=i, plan="attack", opener=(["hide"] + op) if op else [])], pack=t, foeAI=True, trials=TRIALS, maxRounds=60)
                if cls == "Healer":                             # nothing to gain from hiding; his rules, against what most of them are
                    if not op and k[2]: continue
                    w = cf.tactic(cls, l, None, by[(k[0][0][0], k[1])]); b["party"] = [dict(id=i, plan="rules", rules=w["rules"], opener=w["opener"] if not k[2] else [], effects=w["fx"], startMana=cf.fresh(sheet["mana"], l))]
                try: r = cf.call(port, "/api/party", b)
                except RuntimeError:
                    for x in t: x["race"] = "Human"
                    r = cf.call(port, "/api/party", b)
                if r["winPct"] < 100: cf.call(port, "/api/close", dict(id=i)); i = fresh()
                got.append(r)
            m = lambda f: sum(f(r) for r in got) / len(got); healed = m(lambda r: r["members"][0]["healedPerFight"]) if cls == "Healer" else 0
            rows.append(dict(key=str(k), size=len(t), levels=lv[k], win=round(m(lambda r: r["winPct"]), 1), rounds=round(m(lambda r: r["meanRounds"]), 1), lost=round(max(0, m(lambda r: r["takenPerRound"] * r["meanRounds"]) - healed), 1)))
        cf.call(port, "/api/close", dict(id=i)); return dict(hp=sheet["hp"], rows=rows)
    done = cf.each(jobs, one); F = collections.defaultdict(list); hp = {}
    for (l, _), v in done.items(): F[l] += v["rows"]; hp[l] = v["hp"]
    name = f"sim/data/level/packs_{cls}_{weapon}{os.environ.get('OUT', '')}.json"
    json.dump(dict(rooms=[[str(k), r, s] for k, r, s in P], kinds={str(k): dict(levels=lv[k], area=k[1], who=[list(x) for x in k[0]]) for k in kinds}, fights={str(l): F[l] for l in sorted(F)}), open(name, "w"))
    for l in sorted(F):
        g = collections.defaultdict(list)
        for r in F[l]: g[min(r["size"], 5)].append(r)
        print(f"{l:3d} hp{hp[l]} | " + "  ".join(f"{k}: {len(v)} packs, safe {sum(x['win'] >= 97 for x in v)}, lost {100 * sum(x['win'] < 50 for x in v) / len(v):.0f}%" for k, v in sorted(g.items())))
if __name__ == "__main__": main(sys.argv[1], sys.argv[2])
