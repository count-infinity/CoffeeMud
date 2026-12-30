#!/usr/bin/env python3
"""Layer 2 of sim/LEVELING-PLAN.md: a day in the life. Walks a lone character over the real map from level 1 to 91 and times every level.
python3 sim/scripts/day.py Thief|Bard|Healer [found|newbie] [runs] [seconds per step] [noexplore]   needs creatures.json and fights_<class>_<weapon>.json;
writes sim/data/level/day_<class>_<weapon>_<step>.json
In: steps, 30-minute respawns, health back every 20 s (awake, asleep), fights drawn from the engine's results, deaths, a town trip every 3 levels, a meal break every
hour, a Healer's prayers between fights, a Bard's experience for areas seen for the first time (Bard.visitationBonusMessage; the first visit seen live 2026-12-24, 50% and 90% not yet). He looks PLAN kills ahead.
Not in: creatures that wander off, attacks on the way, doors, darkness, movement points, other players. The danger of walking into a high area is a guess (RISK).
A level is given up at 120 minutes (LIMIT) and he moves on, so that one bad level doesn't hide the rest."""
import collections, json, math, multiprocessing, os, random, sqlite3, statistics as st, sys
sys.path.insert(0, os.path.dirname(__file__)); from creatures import need, pays, START, rides
RESPAWN, ROUND, LIMIT, AFTER, FAR, PLAN, WIDE, RISK = 1800, 4.0, 7200, 4.0, 90, 5, 9, .02   # OPEN: a thief hides, waits a round, stabs; AFTER: loot, look round, decide; FAR: how many steps he'd walk to the next one
OPEN = 0
PACKS, PACKMODE, JUMP = None, "careful", .3                 # packs.py's file: who attacks together. careful: rooms he'd lose in are walked round; careless: he judges each creature alone; friends: careful, and
                                                            # one race in one room helps each other. JUMP: how often a room full of them gets to him while he only walks through (they look every 4 s)
FIRST, LAST, MOVES = 1, 91, False                           # start here, stop before this level; count movement points (sim/scripts/sure.py)
def heal(level, con, asleep): return 5 + (level / 2 + min(con / 2, 13)) * (1.7 if asleep else 1)
def world(cls, weapon):
    db = sqlite3.connect("file:data/coffeemud_scrape.db?mode=ro", uri=True); ids = dict(db.execute("select id,num from rooms")); ex = collections.defaultdict(set)
    for a, b in db.execute("select from_room_num,to_room_num from exits"): ex[a].add(b)
    for a, b in rides(db): ex[a].add(b)                      # the wait for the shell isn't counted
    zone = dict(db.execute("select num,zone from rooms")); area = {n: (a, e or 0) for n, a, e in db.execute("select name,avg_level,explored from game_areas where avg_level>0")}
    return ids[START], ex, zone, area, json.load(open("sim/data/level/creatures.json")), {int(k): v for k, v in json.load(open(f"sim/data/level/fights_{cls}_{weapon}.json")).items()}
def run(a):
    global OPEN; cls, weapon, seed, step, explore = a; OPEN = 6 if cls == "Thief" else 0; rnd = random.Random(seed); home, ex, zone, area, mobs, F = world(cls, weapon); sims = sorted(F)
    there, at = [], collections.defaultdict(list)           # there[i] = [kind, room, dead until]; at[room] = those indexes
    def put(kind, room): at[room].append(len(there)); there.append([kind, room, 0])
    PK = json.load(open(PACKS)) if PACKS else None; gang = {}; inpack = set()          # gang[room] = index of the pack living there
    if PK:
        for key, r, share in PK["rooms"]:
            k = PK["kinds"][key]
            if not key.endswith("True)") and PACKMODE != "friends": continue
            for n, c in k["who"]: inpack.add((n, k["area"], r))
            if rnd.random() < share: gang[r] = len(there); put((key, "pack"), r)
    for m in mobs:
        if m["law"]: continue
        pts = [s["room"] for s in m["spawns"] if s["steps"] is not None and (m["name"], m["zone"], s["room"]) not in inpack for _ in range(s["n"])]; x = m["share"] * len(pts); n = int(x) + (rnd.random() < x % 1)
        for r in rnd.sample(pts, min(n, len(pts))): put((m["name"], m["zone"]), r)
    if explore:                                             # every area we have a map of: its nearest room, half of it, nearly all of it
        seen, todo, size = {home: 0}, collections.deque([home]), collections.Counter(zone.values()); done = set()
        while todo:
            x = todo.popleft(); z = zone.get(x)
            if z in area and z not in done and "nstance" not in z:
                done.add(z); put(("enter", z), x)
                if area[z][1] >= 55: put(("half", z), x)
                if area[z][1] >= 95: put(("all", z), x)
            for y in ex[x]:
                if y not in seen: seen[y] = 1; todo.append(y)
        been = collections.defaultdict(int)
    near_ = {}; wall = set()
    def near(room):                                         # [(steps, index)] of everything within FAR steps, nearest first
        if room not in near_:
            d, todo, out, par = {room: 0}, collections.deque([room]), [], {}
            while todo:
                x = todo.popleft(); out += [(d[x], i) for i in at.get(x, ())]
                if d[x] < FAR:
                    for y in ex[x]:
                        if y not in d and y not in wall: d[y] = d[x] + 1; par[y] = x; todo.append(y)
            near_[room] = out, par
        return near_[room][0]
    def way(a, b):                                          # the rooms between a and b
        near(a); par = near_[a][1]; out = []; x = par.get(b)
        while x is not None and x != a: out.append(x); x = par.get(x)
        return out[::-1]
    jumped = 0; fell = []
    now, room, out, deaths, meal, mana = 0.0, home, [], 0, 3600, 100
    mv = 100
    for L in range(FIRST, min(LAST, max(sims) + 3)):
        b = min(sims, key=lambda q: (abs(q - L), q)); sheet = F[b]["sheet"]; top, con, pool = sheet["hp"] * (1 + .02 * (L - b)), sheet["con"], sheet["mana"]; T = {}; M = {}
        aw, asl = heal(L, con, False) / 20, heal(L, con, True) / 20; pray = 0
        if cls == "Healer":                                 # best cure he has, doubled for a Healer; what a cast costs falls a point a level to 10
            q, k, flat = max(x for x in ((1, 2, 4), (6, 3, 6), (14, 4, 6), (21, 5, 10)) if x[0] <= L); pray = 2 * (k * (L + 1) / 2 + flat) * min(1, .5 + L / 100); cost = max(10, 50 + q - (50 + q) // 30 * (L - q)); quiet = (25 + (L / 12 + 5) * 1.7) / 20
        for r in F[b]["rows"]:
            xp = pays(r["level"] - L)
            if xp > 0 and r["win"] >= 97 and r["lost"] < .6 * top: o = r.get("open", OPEN) + AFTER; T[(r["name"], r["zone"])] = (xp, r["rounds"] * ROUND + o, r["lost"], r["win"], (r["rounds"] * ROUND + o) + (r["lost"] / asl * (.35 if pray else .6)) + (max(0, r["mana"] - 25) / quiet if pray else 0)); M[(r["name"], r["zone"])] = r["mana"]
        R = {}                                              # what really happens, where it isn't what he expects
        if PK:
            lv_ = min(PK["fights"], key=lambda q: (abs(int(q) - L), int(q))); rows_ = {r["key"]: r for r in PK["fights"][lv_]}; wall = set(); near_.clear()
            alone = {k[0]: v for k, v in T.items()}
            for key, k in PK["kinds"].items():
                r = rows_.get(key); xp = sum(pays(q - L) for q in k["levels"]); hot = key.endswith("True)")
                if r: R[(key, "pack")] = (xp, r["rounds"] * ROUND + OPEN + AFTER * r["size"], r["lost"], r["win"])
                elif k["levels"][0] < L: R[(key, "pack")] = (0, 4 * r["size"] if r else 6, 0, 100)   # far below him
                else: R[(key, "pack")] = (xp, 60, top, 50)   # far above him: half the time he gets away
                z = R[(key, "pack")]
                if PACKMODE == "careless":
                    if k["who"][0][0] in alone and xp > 0: a = alone[k["who"][0][0]]; T[(key, "pack")] = (a[0], a[1], a[2], a[3], a[4])
                elif r and xp > 0 and z[3] >= 97 and z[2] < .6 * top: T[(key, "pack")] = z + (z[1] + z[2] / asl * (.35 if pray else .6),)
            if PACKMODE != "careless": wall = {there[i][1] for i in gang.values() if there[i][0][0].endswith("True)") and (R[there[i][0]][3] < 97 or R[there[i][0]][2] >= .6 * top)}
        if explore:
            for z, (lv, e) in area.items():
                rooms = size[z]; risk = 100 * RISK if lv > L + 8 else 0
                if rooms: T[("enter", z)] = (min(250, 100 * lv / L), 1, 0, 100 - risk, 1); T[("half", z)] = (min(125, 50 * lv / L), rooms * .6 * step, 0, 100 - 2 * risk, rooms * .6 * step); T[("all", z)] = (min(250, 100 * lv / L), rooms * .6 * step, 0, 100 - 2 * risk, rooms * .6 * step)
        hp, xp, t0, kills, saw, walk, fight, rest, zones = top, 0, now, 0, 0, 0, 0, 0, collections.Counter()
        def open_(i, t, used): k = there[i]; return k[0] in T and k[2] <= t and i not in used and (k[0][0] not in ("half", "all") or been[k[0][1]] >= (1 if k[0][0] == "half" else 2))
        def choices(room, t, used, many):
            got = []
            for d, i in near(room):
                if got and len(got) >= many and d * step > got[-1][3]: break
                if open_(i, t + d * step, used): k = T[there[i][0]]; s = d * step + k[4]; got.append((k[0] / s, i, d, s)); got.sort(reverse=True); del got[many:]
            return got
        if L % 3 == 1 and L > 1: now += 120; walk += 120; room = home     # recall, train and practise, buy food
        while xp < need(L) and now - t0 < LIMIT:
            if now > meal: now += 60; rest += 60; meal = now + 3600
            best = None
            for start, extra in ((room, 0),) + (((home, 10),) if room != home else ()):
                for v, i, d, s in choices(start, now + extra, (), WIDE if not extra else 4):
                    t, g, r, used = extra + s, T[there[i][0]][0], there[i][1], {i}          # follow the best next kill from there, PLAN deep
                    for _ in range(PLAN):
                        c = choices(r, now + t, used, 1)
                        if not c: t += 60; break
                        t += c[0][3]; g += T[there[c[0][1]][0]][0]; r = there[c[0][1]][1]; used.add(c[0][1])
                    if not best or g / t > best[0]: best = (g / t, i, d, extra)
            if not best:                                    # nothing in reach, not even from the temple: wait for something to come back
                if not any(k[0] in T for k in there): now = t0 + LIMIT; break
                back = min((k[2] for k in there if k[0] in T and k[2] > now), default=now + 60); s = min(max(20, back - now), t0 + LIMIT - now + 1)
                now += s; rest += s; hp, mana = top, pool; room = home; continue
            _, i, d, extra = best; k = T[there[i][0]]
            if PK:                                          # does anybody get to him on the way?
                for n, x in enumerate(way(home if extra else room, there[i][1])):
                    j = gang.get(x)
                    if j is not None and j != i and there[j][2] <= now and there[j][0][0].endswith("True)") and R[there[j][0]][2] > 0 and rnd.random() < JUMP: i, d = j, n + 1; k = R[there[j][0]]; jumped += 1; break
            w = d * step + extra; hp = min(top, hp + w * aw); mana = min(pool, mana + w * 1.6); now += w; walk += w; room = there[i][1]
            if MOVES:                                       # a step costs 2 (seen live), hide and stab 15; back every 20 s: 25 + level / 5 + 12, and more lying down
                most = 100 + 5 * L; gain = (37 + L / 5) / 20; mv = min(most, mv + (w + k[1]) * gain) - 2 * d - 15
                if mv < .25 * most: s = (.9 * most - mv) / (gain + .7 * L / 20); mv = .9 * most; now += s; rest += s; hp = min(top, hp + s * asl)
            if there[i][0][0] in ("enter", "half", "all"):
                there[i][2] = 1e18; now += k[1]; walk += k[1]
                if rnd.random() * 100 > k[3]: deaths += 1; xp = max(0, xp - min(2000, 50 * L)); room = home; hp = top / 2; now += 60; rest += 60
                been[there[i][0][1]] += 1; xp += k[0]; saw += k[0]; continue
            while pray and hp < top * .9 and mana >= cost: hp = min(top, hp + pray); mana -= cost; now += 2; rest += 2
            if (i in gang.values() and k is not T.get(there[i][0])) if PK else False: pass
            elif hp < min(top * .95, 2.2 * k[2] + .15 * top):  # not enough for a bad fight: sleep to 90%
                s = 20 * math.ceil((top * .9 - hp) / (asl * 20)) + 6; s = min(s, 26) if pray else s; hp = min(top, max(hp, hp + asl * s)); mana = min(pool, mana + s * (quiet if pray else 2.5)); now += s; rest += s
                if pray: continue
            if pray and mana < .5 * pool: s = 20 * math.ceil((.55 * pool - mana) / (quiet * 20)) + 6; mana += s * quiet; hp = min(top, hp + asl * s); now += s; rest += s   # half his mana stays for cures in the fight
            if pray: mana = max(0, mana - M.get(there[i][0], 0) * rnd.lognormvariate(-.08, .4))
            if PK and there[i][0] in R: k = R[there[i][0]]
            f = (k[1] - AFTER) * rnd.lognormvariate(-.03, .25); now += f; fight += f; hp = min(top, hp + f * aw) - k[2] * rnd.lognormvariate(-.08, .4)
            if rnd.random() * 100 > k[3] or hp <= 0:         # dead: the experience, and back from the temple with half his health
                fell.append((L, there[i][0], there[i][1]))
                deaths += 1; xp = max(0, xp - min(2000, 50 * L)); room = home; hp = top / 2; now += 60; rest += 60; continue
            there[i][2] = now + RESPAWN; kills += 1; xp += k[0]; now += AFTER; walk += AFTER; zones[there[i][0][1]] += 1
        out.append(dict(level=L, minutes=(now - t0) / 60, done=xp >= need(L), kills=kills, saw=saw, walk=walk / 60, fight=fight / 60, rest=rest / 60, zones=zones.most_common(3), packs=zones['pack'], jumped=jumped, fell=fell))
    return out, deaths
if __name__ == "__main__":
    A = [x for x in sys.argv[1:] if x != "noexplore"]; cls = A[0]; weapon = A[1] if len(A) > 1 else "found"; runs = int(A[2]) if len(A) > 2 else 2; step = float(A[3]) if len(A) > 3 else 1.2
    explore = cls == "Bard" and "noexplore" not in sys.argv
    with multiprocessing.Pool(min(runs, 2)) as p: R = p.map(run, [(cls, weapon, s, step, explore) for s in range(runs)])
    rows = []
    for j in range(len(R[0][0])):
        v = [r[0][j] for r in R]; m = sorted(x["minutes"] for x in v); z = collections.Counter()
        for x in v:
            for q, n in x["zones"]: z[q] += n
        rows.append(dict(level=j + 1, median=st.median(m), worst=m[-1], done=sum(x["done"] for x in v) / runs, **{q: st.mean(x[q] for x in v) for q in ("kills", "saw", "walk", "fight", "rest")}, zones=[q for q, n in z.most_common(3)]))
    json.dump(rows, open(f"sim/data/level/day_{cls}_{weapon}_{step}{'' if explore or cls != 'Bard' else '_noexplore'}.json", "w"))
    print(f"== {cls} {weapon} {step} s a step{' exploring' if explore else ''}: deaths a run {st.mean(r[1] for r in R)}, levels 1-54 {sum(r['median'] for r in rows[:54])/60:.1f} h; inside 20 min (median):", " ".join(str(r["level"]) for r in rows if r["median"] <= 20))
    print("  ".join(f"{r['level']}:{r['median']:.0f}" for r in rows))
    for r in rows:
        if r["level"] in (5, 10, 15, 20, 25, 30, 35, 40, 45, 50, 55): print(f"{r['level']:3d} {r['median']:4.0f}m kills {r['kills']:.0f} explored xp {r['saw']:.0f} walk {r['walk']:.0f} fight {r['fight']:.0f} rest {r['rest']:.0f}  {', '.join(r['zones'])}")
