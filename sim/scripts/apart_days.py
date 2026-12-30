#!/usr/bin/env python3
"""Together or apart, step 2: the days themselves, on the real map (needs apart.py's files and creatures.json).
python3 sim/scripts/apart_days.py [runs] [case] who...     who: Thief Bard Healer Mage Fighter Druid team, or a list with + (Thief+Bard+Healer+Mage: four lone characters at once in ONE world,
taking each other's creatures away). case: good (the sim's fight lengths), live (fights last twice as long and hurt twice as much, as the team's did against the sim's) or rough (live, and 2 s a step: Gulliver, the only
lone character in the logs, spent twice as long between fights as 1 s a step gives).
-> sim/data/level/apart_days_<case>.json (minutes a level, for every walker) and a table.
In: 1 s a step (seen live), 30-minute respawns, closed and unpicked doors (only the thief and the team pick), no flying and no swimming, rooms where a gang attacks on sight walked round when he'd lose, sleep (health back every 20 s),
a Healer's prayers, town every 3 levels, a meal an hour, deaths, a mage's new pet, a bard's experience for a new area (first visit only, that much is seen live).
Left out: Zoo of Death, Zoo of Midgaard (cages), Descent to Hell, Maelstrom, towns with law, instances; darkness, movement points, other players, creatures wandering off."""
import collections, heapq, json, math, multiprocessing, os, random, sqlite3, statistics as st, sys
sys.path.insert(0, os.path.dirname(__file__)); from creatures import need, pays, START, rides
AVOID = ("Zoo of Death", "Zoo of Midgaard", "The Descent to Hell", "Descent to Hell", "The Maelstrom", "Maelstrom")
DEADLY = ("Father Russe",)    # wins one fight in ten outright (Aris, 75)
STEP, RESPAWN, AFTER, OPEN, FAR, WIDE, PLAN, LIMIT = float(os.environ.get("STEP", 1.0)), 1800, 4, 6, 120, 7, 4, 3 * 3600
TEAMPAY = 129 / 4 * (1.1 if os.environ.get("BARD", "1") == "1" else 1) / 94    # what one of four gets of a lone kill: live, a bard along (BARD=0: none)
OUT = os.environ.get("OUT", "")    # OUT=_THED: the team of that file (apart.py, NEXT)
LAST = int(os.environ.get("LAST", 90))
STEP0 = STEP
def heal(l, con, asleep): return (5 + (l / 2 + min(con / 2, 13)) * (1.7 if asleep else 1)) / 20
class World:
    def __init__(w, rnd):
        db = sqlite3.connect("file:data/coffeemud_scrape.db?mode=ro", uri=True); w.home = db.execute("select num from rooms where id=?", (START,)).fetchone()[0]; w.rnd = rnd
        shut = {tuple(x) for x in db.execute("select from_room_num,direction from blocked_exits")}; locked = {tuple(x) for x in db.execute("select from_room_num,direction from exit_notes where kind in ('locked','blocked')")}; picked = {tuple(x) for x in db.execute("select from_room_num,direction from exit_notes where kind='picked'")}
        w.zone = dict(db.execute("select num,zone from rooms")); w.area = dict(db.execute("select name,avg_level from game_areas where avg_level>0")); w.ex = {True: collections.defaultdict(set), False: collections.defaultdict(set)}
        wet = {n for n, t, z in db.execute("select num,terrain,zone from rooms") if z != "Lily Pad Pond" and any(q in (t or "").lower() for q in ("water", "air"))}    # nobody here flies or swims; the pond has its turtle
        for a, d, b in db.execute("select from_room_num,direction,to_room_num from exits"):
            if b in wet or (a, d) in shut or ((a, d) in locked and (a, d) not in picked) or "nstance of" in (w.zone.get(b) or ""): continue
            w.ex[True][a].add(b)
            if (a, d) not in picked: w.ex[False][a].add(b)
        for a, b in rides(db): [w.ex[k][a].add(b) for k in (True, False)]
        w.there, w.at, gang = [], collections.defaultdict(list), collections.defaultdict(list)
        for m in json.load(open("sim/data/level/creatures.json")):
            if m["law"] or m["zone"] in AVOID or m["name"] in DEADLY: continue
            lv = sorted(x["level"] for x in m["seen"])[len(m["seen"]) // 2]; pts = [s["room"] for s in m["spawns"] for _ in range(s["n"])]; x = m["share"] * len(pts); n = int(x) + (rnd.random() < x % 1)
            for r in rnd.sample(pts, min(n, len(pts))):
                w.at[r].append(len(w.there)); w.there.append([(m["name"], m["zone"]), r, 0.0])
                if m["aggressive"]: gang[r].append((m["name"], m["zone"], lv))
        w.gang = {r: v for r, v in gang.items()}
        w.law = {m["zone"] for m in json.load(open("sim/data/level/creatures.json")) if m["law"]}
class Walker:
    def __init__(k, w, who, case, rnd):
        global STEP; STEP = STEP0 * (2 if case == "rough" else 1); k.w, k.who, k.rnd = w, who, rnd; k.slow = 1 if case == "good" else 2; k.F = {int(a): b for a, b in json.load(open(f"sim/data/level/apart_real_{who}{OUT if who == 'team' else ''}.json")).items()}
        k.now, k.room, k.level, k.xp, k.t0, k.deaths, k.meal, k.pet, k.out = 0.0, w.home, 1, 0.0, 0.0, 0, 3600, 0, []; k.ex = w.ex[who in ("Thief", "team")]; k.new = set(w.area) if who == "Bard" else set(); k.up(); k.hp = k.top; k.mana = k.pool
    def up(k):
        L = k.level; b = min(k.F, key=lambda q: (abs(q - L), q)); s = k.F[b]["sheet"]; k.top, k.pool = s["hp"] * (1 + .02 * (L - b)), s["mana"]; k.aw, k.asl = heal(L, s["con"], False), heal(L, s["con"], True); k.near_ = {}; k.quiet = (25 + (L / 12 + 5) * 1.7) / 20
        k.pray = 0
        if k.who == "Healer": q, n, f = max(x for x in ((1, 2, 4), (6, 3, 6), (14, 4, 6), (21, 5, 10)) if x[0] <= L); k.pray = 2 * (n * (L + 1) / 2 + f) * min(1, .5 + L / 100); k.cost = max(10, 50 + q - (50 + q) // 30 * (L - q))
        k.T = {}; every = {}
        for r in k.F[b]["rows"]:
            hurt, t = r["lost"] * k.slow, r["rounds"] * 4 * k.slow + 2.7; every[r["name"], r["zone"]] = (r["win"], hurt)
            xp = pays(r["level"] - L) * r["share"] * (TEAMPAY if k.who == "team" else 1)
            if xp > 0 and r["win"] >= 97 and hurt < .6 * k.top:
                if k.who == "team": hurt = 0             # the healer sees to it
                o = (OPEN if k.who in ("Thief", "team") else 0) + AFTER; k.T[r["name"], r["zone"]] = (xp, t + o, hurt, r["mana"], t + o + hurt / k.asl * (.35 if k.pray else .6))
        k.wall = set()                                      # rooms where something attacks on sight and all of them together would beat him
        for r, v in k.w.gang.items():
            n, sum_, bad = len(v), 0, False
            for a, z, lv in v:
                if lv <= L - 7: continue
                e = every.get((a, z)); bad = bad or lv > L + 6 or (e is not None and e[0] < 90); sum_ += e[1] if e else .1 * k.top
            if bad or sum_ * (n + 1) / 2 > .7 * k.top: k.wall.add(r)
    def ring(k, room, n):
        """the n-th ring of rooms round this one that has something in it for him: (steps, [creatures and new areas]); None: that's all. Looked up only as far out as anybody asks."""
        c = k.near_.get(room)
        if c is None: seen = set(k.wall); seen.add(room); c = k.near_[room] = [[], [room], seen, 0]
        rings, front, seen, d = c; at, there, T, ex, zone = k.w.at, k.w.there, k.T, k.ex, k.w.zone
        while len(rings) <= n and front:
            out, nxt = [], []
            for x in front:
                if x in at: out += [i for i in at[x] if there[i][0] in T]
                if k.new and zone.get(x) in k.new: out.append((zone[x], x))
                for y in ex.get(x, ()):
                    if y not in seen: seen.add(y); nxt.append(y)
            if out: rings.append((d, out))
            d += 1; front = nxt if d <= FAR else []
        c[1], c[3] = front, d
        return rings[n] if n < len(rings) else None
    def best(k, room, t, used, many):
        got, n = [], 0
        while True:
            q = k.ring(room, n); n += 1
            if q is None: return got
            d, all_ = q; go = d * STEP
            if len(got) >= many and go > got[-1][3]: return got
            for i in all_:
                if isinstance(i, tuple):
                    if i[0] not in k.new or i[0] in used: continue
                    lv = k.w.area[i[0]]; v = min(250, 100 * lv / k.level) * (1 if lv < k.level + 10 else .3); s = go + 1
                else:
                    m = k.w.there[i]
                    if m[2] > t + go or i in used: continue
                    p = k.T[m[0]]; v = p[0]; s = go + p[4]
                if len(got) < many or v / s > got[-1][0]: got.append((v / s, i, d, s)); got.sort(key=lambda q: -q[0]); del got[many:]
    def act(k):
        """one decision and what comes of it"""
        L, now, w = k.level, k.now, k.w
        if now - k.t0 > LIMIT: return k.level_up(False)
        if now > k.meal: k.now += 60; k.meal = now + 3600
        best = None
        for start, extra in ((k.room, 0),) + (((w.home, 10),) if k.room != w.home else ()):
            for v, i, d, s in k.best(start, now + extra, (), WIDE if not extra else 4):
                val = lambda i: min(250, 100 * w.area[i[0]] / L) if isinstance(i, tuple) else k.T[w.there[i][0]][0]; at = lambda i: i[1] if isinstance(i, tuple) else w.there[i][1]; tag = lambda i: i[0] if isinstance(i, tuple) else i
                t, g, r, used = extra + s, val(i), at(i), {tag(i)}
                for _ in range(PLAN):
                    c = k.best(r, now + t, used, 1)
                    if not c: t += 60; break
                    t += c[0][3]; g += val(c[0][1]); r = at(c[0][1]); used.add(tag(c[0][1]))
                if not best or g / t > best[0]: best = (g / t, i, d, extra)
        if not best: k.now += 60; k.hp, k.mana, k.room = k.top, k.pool, w.home; return
        _, i, d, extra = best; go = d * STEP + extra; k.now += go; k.hp = min(k.top, k.hp + go * k.aw); k.mana = min(k.pool, k.mana + go * 1.6)
        if isinstance(i, tuple):
            z, k.room = i; k.new.discard(z); k.now += 1; lv = w.area[z]; k.got(min(250, 100 * lv / L), z)
            if lv > L + 8 and k.rnd.random() < .02: k.die()
            return
        m = w.there[i]; k.room = m[1]; p = k.T[m[0]]
        if m[2] > k.now: return                             # somebody else was here first
        while k.pray and k.hp < k.top * .9 and k.mana >= k.cost: k.hp = min(k.top, k.hp + k.pray); k.mana -= k.cost; k.now += 2
        if k.hp < min(k.top * .95, 2.2 * p[2] + .15 * k.top): s = 20 * math.ceil((k.top * .9 - k.hp) / (k.asl * 20)) + 6; k.now += s; k.hp = min(k.top, k.hp + s * k.asl); k.mana = min(k.pool, k.mana + s * k.quiet)
        if k.who == "Healer":
            if k.mana < .5 * k.pool: s = 20 * math.ceil((.55 * k.pool - k.mana) / (k.quiet * 20)) + 6; k.now += s; k.mana += s * k.quiet; k.hp = min(k.top, k.hp + s * k.asl)
            k.mana = max(0, k.mana - p[3])
        if k.who == "Mage" and L >= 7 and k.now > k.pet: k.now += 45; k.pet = k.now + (4 * L + 40) * 4 - 60     # two or three casts until it's above him
        f = (p[1] - AFTER) * k.rnd.lognormvariate(-.03, .25); k.now += f; k.hp += f * k.aw - p[2] * k.rnd.lognormvariate(-.08, .4)
        if k.hp <= 0: return k.die()
        k.hp = min(k.hp, k.top); m[2] = k.now + RESPAWN; k.now += AFTER; k.kills += 1; k.got(p[0], m[0][1])
    kills = 0
    def die(k): k.deaths += 1; k.xp = max(0, k.xp - min(2000, 50 * k.level)); k.room = k.w.home; k.hp = k.top / 2; k.now += 300
    def got(k, x, z):
        k.xp += x; k.zones[z] += 1
        if k.xp >= need(k.level): k.level_up(True)
    zones = None
    def level_up(k, ok):
        k.out.append(dict(level=k.level, minutes=round((k.now - k.t0) / 60, 1), ok=ok, kills=k.kills, zones=k.zones.most_common(4), deaths=k.deaths)); k.xp = max(0, k.xp - need(k.level)) if ok else 0; k.kills = 0; k.zones = collections.Counter(); k.level += 1; k.t0 = k.now
        if k.level > LAST: return
        if k.level % 3 == 1: k.now += 120; k.room = k.w.home
        k.up()
def run(a):
    seed, case, group = a; rnd = random.Random(seed); w = World(rnd); K = [Walker(w, x, case, rnd) for x in group.split("+")]
    for k in K: k.zones = collections.Counter()
    H = [(0.0, n) for n in range(len(K))]
    while H:
        _, n = heapq.heappop(H); k = K[n]; k.act()
        if k.level <= LAST: heapq.heappush(H, (k.now, n))
    return group, seed, {f"{k.who}": k.out for k in K}
if __name__ == "__main__":
    runs, case, groups = int(sys.argv[1]), sys.argv[2], sys.argv[3:]; f = f"sim/data/level/apart_days_{case}{OUT}.json"; got = json.load(open(f)) if os.path.exists(f) else {}
    with multiprocessing.Pool(int(os.environ.get("CPU", 4))) as p:
        for g, s, o in p.imap_unordered(run, [(s, case, g) for s in range(runs) for g in groups]): got.setdefault("new " + g, []).append(o)
    for g in groups: got[g] = got.pop("new " + g)
    json.dump(got, open(f, "w"))
    for g in groups:
        for who in got[g][0]:
            m = [st.median(o[who][j]["minutes"] for o in got[g]) for j in range(LAST)]; print(f"== {g}: {who}: 1-{LAST + 1} {sum(m) / 60:.0f} h, deaths a run {st.mean(o[who][-1]['deaths'] for o in got[g]):.1f}")
            print("   " + " ".join(f"{j + 1}:{x:.0f}" for j, x in enumerate(m)))
