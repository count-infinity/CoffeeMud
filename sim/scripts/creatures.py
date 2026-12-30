#!/usr/bin/env python3
"""Step 1 of sim/LEVELING-PLAN.md: every creature we know, from the scrape database (read only), and what each level could hunt.
Run from the repo root: python3 sim/scripts/creatures.py   -> sim/data/level/creatures.json, and a report on the screen.

One record per name and area: levels and health seen (each analysis is one spawn; they vary), armor, prowess, attributes, race, class,
aggressive or not, what skills it was seen using, and its spawn points: room number -> how many at once, steps from the temple in
Midgaard over the known map. "share" is how many of the creatures in the sighting list are really there at once: one that wanders was
counted in every room it was seen in, so each area is scaled down to the population the game itself gives (AREAS). Left out: instances, Mud School, anything never analysed (counted in the report)."""
import collections, json, os, re, sqlite3
OUT = "sim/data/level/creatures.json"
START = "Midgaard#3005"
# places joined by something that isn't an exit (cmhelper areas/lilypad.lua): the turtle shell, both ways, and the water chute; the Crypts of Castle Azgul lie behind the shell
RIDES = [("Lily Pad Pond", "A large mossy rock", "On a yellow flimsy lily pad"), ("Lily Pad Pond", "On a yellow flimsy lily pad", "A large mossy rock"), ("Lily Pad Pond", "Whisper Island: A sandy beach", "Long Birch Island: A slim beach of smooth stones")]
def rides(db):   # [(from room, to room)]
    num = lambda z, n: next((r[0] for r in db.execute("select num from rooms where zone=? and name=?", (z, n))), None)
    return [(a, b) for a, b in ((num(z, x), num(z, y)) for z, x, y in RIDES) if a and b]
STATS = dict(Str="STRENGTH", Int="INTELLIGENCE", Dex="DEXTERITY", Con="CONSTITUTION", Cha="CHARISMA", Wis="WISDOM")
def num(s):
    m = re.search(r"\((-?\d+)\)", s or ""); return int(m.group(1)) if m else None
def skip(zone): return not zone or "nstance of" in zone or zone.startswith("Mud School") or re.match(r"\d+_", zone)
def load():
    db = sqlite3.connect("file:data/coffeemud_scrape.db?mode=ro", uri=True)
    ids = dict(db.execute("select id,num from rooms"))
    exits = collections.defaultdict(list)
    for a, d, b in db.execute("select from_room_num,direction,to_room_num from exits"): exits[a].append(b)
    for a, b in rides(db): exits[a].append(b)
    steps, todo = {ids[START]: 0}, collections.deque([ids[START]])
    while todo:
        x = todo.popleft()
        for y in exits[x]:
            if y not in steps: steps[y] = steps[x] + 1; todo.append(y)
    mobs = {}
    for name, zone, lvl, cls, race, hp, armor, prow, stats, n, fac in db.execute(
            "select name,zone,level,class,race,max_hp,armor,prowess,stats,times_seen,factions from mob_analyses where level>0 order by level"):
        if skip(zone): continue
        m = mobs.setdefault((name, zone), dict(name=name, zone=zone, seen=[], race=race, cls=cls, spawns=[], skills=[], aggressive=False))
        a = re.search(r"alignment: [\w ]+\((-?\d+)\)", fac or ""); m["align"] = "neutral" if not a or -4500 < int(a.group(1)) < 4500 else "good" if int(a.group(1)) > 0 else "evil"   # good and evil as the engine has them (resources/factions/alignment.ini)
        m["seen"].append(dict(level=lvl, hp=hp, armor=num(armor), prowess=num(prow), times=n,
                              stats={STATS[k]: int(v) for k, v in re.findall(r"(Str|Int|Dex|Con|Cha|Wis) (\d+)/", stats or "")}))
    for name, zone, flag in db.execute("select name,zone,flag from mob_flags"):
        m = mobs.get((name, zone))
        if m:
            if flag == "aggressive": m["aggressive"] = True
            else: m["skills"].append(flag)
    unknown = collections.Counter(); law = set()
    for name, zone, room, most in db.execute("select name,zone,room_num,max_seen from mob_sightings"):
        if skip(zone): continue
        if re.search(r"\b(city ?guard|judge)\b", name.lower()): law.add(zone)
        m = mobs.get((name, zone))
        if m: m["spawns"].append(dict(room=room, n=most or 1, steps=steps.get(room)))
        else: unknown[zone] += most or 1
    areas = {r[0]: dict(population=r[1], lo=r[2], hi=r[3], med=r[4], explored=r[5]) for r in
             db.execute("select name,population,min_level,max_level,med_level,explored from game_areas")}
    listed = collections.Counter(unknown)
    for m in mobs.values(): listed[m["zone"]] += sum(s["n"] for s in m["spawns"])
    for m in mobs.values():
        z = m["zone"]; m["law"] = z in law
        m["share"] = min(1, areas[z]["population"] / listed[z]) if z in areas and areas[z]["population"] and listed[z] else 1
    return list(mobs.values()), unknown, law, areas
def need(level):   # experience for this level (resources/lists.ini EXP_CHART)
    return 500 if level == 1 else min(5000, 500 + 100 * (level - 1))
def pays(gap):     # one lone kill, gap = its level minus yours; 94 where the formula says 100 (measured live)
    return 0 if gap < -6 else 94 * (1 + min(6, gap / 6))
if __name__ == "__main__":
    mobs, unknown, law, areas = load()
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    json.dump(mobs, open(OUT, "w"))
    near = [m for m in mobs if any(s["steps"] is not None for s in m["spawns"])]
    print(f"{len(mobs)} kinds of creature analysed, {len(near)} of them somewhere we can walk to; spawn points never analysed: {sum(unknown.values())}")
    print("areas with the law:", ", ".join(sorted(law)))
    print("most unknown spawn points:", ", ".join(f"{z} {n}" for z, n in unknown.most_common(12)))
    print("\nlevel  spawns in reach (2 below to 4 above) and what they pay, in how many 20-minute levels' worth")
    for L in range(1, 92, 3):
        n = xp = 0; zones = collections.Counter()
        for m in near:
            if m["law"]: continue
            lv = m["seen"][len(m["seen"]) // 2]["level"]
            if -2 <= lv - L <= 4:
                k = m["share"] * sum(s["n"] for s in m["spawns"] if s["steps"] is not None)
                n += k; xp += k * pays(lv - L); zones[m["zone"]] += k
        print(f"{L:3d}  {n:5.0f}  {xp/need(L):6.1f}x   " + ", ".join(f"{z} {k:.0f}" for z, k in zones.most_common(5)))
