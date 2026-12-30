#!/usr/bin/env python3
"""Lone fights out of the Mudlet logs, round by round (step 2 of sim/LEVELING-PLAN.md): what each side did to the other.
python3 sim/scripts/livefights.py [folder]  -> sim/data/level/livefights.json. Reads the logs only; never prints other lines."""
import collections, glob, json, re, sys
def lines(f):
    for x in open(f, errors="replace"): yield re.sub(r"\x1b\[[0-9;]*m", "", x.rstrip())
PROMPT = re.compile(r"<(\d+)/(\d+)hp ", re.I)
def fights(folder):
    out = []
    for f in sorted(glob.glob(folder + "/*.txt")):
        level = armor = prowess = None; cur = None; hp = top = None; text = ""
        for x in lines(f):
            m = re.search(r"^You are \w+ the level (\d+) ", x)
            if m: level = int(m[1])
            m = re.search(r"armored defence: .*\((-?\d+)\)", x);  armor = int(m[1]) if m else armor
            m = re.search(r"combat prowess : .*\((-?\d+)\)", x); prowess = int(m[1]) if m else prowess
            if x.startswith("You have L E V E L E D") and level: level += 1
            if x.startswith("You are now in combat"): cur = dict(log=f[-23:-4], level=level, armor=armor, prowess=prowess, hp0=hp, max=top, dealt=[], taken=[], hits=0); text = ""; continue
            p = PROMPT.search(x)
            if cur is not None and not p: text += " " + x
            if p:
                hp, top = int(p[1]), int(p[2])
                if cur is not None:
                    t = re.sub(r"\s+", " ", text); text = ""
                    d = sum(int(n) for n in re.findall(r" to [^.]*? (\d+) points", t)); k = sum(int(n) for n in re.findall(r"damage from [^.]*? (\d+) points", t))
                    if d or k or "is " in t: cur["dealt"].append(d); cur["taken"].append(k)
            m = re.search(r"^(.+) is DEAD!!!", x)
            if m and cur is not None:
                t = re.sub(r"\s+", " ", text); text = ""
                cur["dealt"].append(sum(int(n) for n in re.findall(r" to [^.]*? (\d+) points", t))); cur["taken"].append(sum(int(n) for n in re.findall(r"damage from [^.]*? (\d+) points", t)))
                cur["mob"] = m[1].lower(); cur["hp1"] = hp; out.append(cur); cur = None
            m = re.search(r"^You gain (\d+) experience", x)
            if m and out and "xp" not in out[-1]: out[-1]["xp"] = int(m[1])
    return out
if __name__ == "__main__":
    F = fights(sys.argv[1] if len(sys.argv) > 1 else "data/logs/gulliver")
    json.dump(F, open("sim/data/level/livefights.json", "w"))
    g = collections.defaultdict(list)
    for x in F: g[(x["level"], x["armor"], x["prowess"], x["mob"], x.get("xp"))].append(x)
    print(len(F), "fights: level armor prowess mob xp | n, rounds, dealt a round, taken a round, its health at most")
    for k, v in sorted(g.items(), key=lambda q: str(q[0])):
        r = sum(len(x["dealt"]) for x in v); print(*k, "|", len(v), round(r / len(v), 1), round(sum(sum(x["dealt"]) for x in v) / r, 1), round(sum(sum(x["taken"]) for x in v) / r, 1), round(sum(sum(x["dealt"]) for x in v) / len(v)))
