#!/usr/bin/env python3
"""How sure are the times of day.py? The same days again with other dice and with what they leave out, up to one level.
python3 sim/scripts/sure.py [class] [weapon] [runs] [last level]   (ONLY=slow,all: just those)   prints, for each variant, how often each level took 20 minutes or less
blocked: exits known not to go are closed. slow: 2.4 s a step. moves: movement points. picky: creatures seen attacking first, and three in ten
of the other kinds (nobody has seen all of them attack), are never hunted: a thief can't hide or stab once it has begun. all: everything."""
import multiprocessing, os, random, sqlite3, statistics as st, sys
sys.path.insert(0, os.path.dirname(__file__)); import day
VARIANTS = {"as before": (), "blocked": ("blocked",), "slow": ("slow",), "moves": ("moves",), "picky": ("picky",), "all": ("blocked", "slow", "moves", "picky")}
real = day.world
def world_of(v, seed):
    def world(c, w):
        home, ex, zone, area, mobs, F = real(c, w)
        if "blocked" in v:
            db = sqlite3.connect("file:data/coffeemud_scrape.db?mode=ro", uri=True); bad = {(x, y) for x, y in db.execute("select e.from_room_num,e.to_room_num from exits e join blocked_exits b on b.from_room_num=e.from_room_num and b.direction=e.direction")}
            for x, y in bad: ex[x].discard(y)
        if "picky" in v: r = random.Random(seed * 7 + 1); mobs = [m for m in mobs if not m["aggressive"] and r.random() > .3]
        return home, ex, zone, area, mobs, F
    return world
def job(a):
    name, seed, cls, weapon, last = a; v = VARIANTS[name]; day.LAST = last + 1; day.MOVES = "moves" in v
    day.world = world_of(v, seed); out, deaths = day.run((cls, weapon, seed + 100, 2.4 if "slow" in v else 1.2, False)); return name, [r["minutes"] for r in out], deaths
if __name__ == "__main__":
    A = sys.argv[1:] + ["Thief", "crafted", "10", "42"][len(sys.argv) - 1:]; cls, weapon, runs, last = A[0], A[1], int(A[2]), int(A[3])
    names = os.environ["ONLY"].split(",") if os.environ.get("ONLY") else list(VARIANTS); jobs = [(n, s, cls, weapon, last) for s in range(runs) for n in names]; got = {n: [] for n in names}
    with multiprocessing.Pool(2) as p:
        for n, m, d in p.imap_unordered(job, jobs): got[n].append((m, d))
    for n, rs in got.items():
        mid = [st.median(r[0][j] for r in rs) for j in range(last)]; ok = [sum(r[0][j] <= 20 for r in rs) / len(rs) for j in range(last)]
        print(f"== {cls} {weapon}, {n}: {len(rs)} runs, {sum(r[1] for r in rs)} deaths, median hours to {last}: {sum(mid) / 60:.1f}; first level over 20 min in the middle run: {next((j + 1 for j in range(last) if mid[j] > 20), 'none')}")
        print("   " + "  ".join(f"{j + 1}:{mid[j]:.0f}({max(r[0][j] for r in rs):.0f}) {ok[j] * 100:.0f}%" for j in range(last) if j + 1 >= 25 or ok[j] < 1))
