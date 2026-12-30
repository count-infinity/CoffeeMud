#!/usr/bin/env python3
"""Hours for four plain characters to go from one level to another together, by mix: the engine's kill XP (measured pool of 129 for four), the bard bonuses (each bard: +20% of his own per other
player, +10% for each of the others, one on top of the other), everybody's level drifting apart as it does, seconds a kill from the live team (24, of which 10.7 fighting; 28 with stalls) and
the sim's fight lengths (mixes.py). python3 sim/scripts/mix_levels.py [from] [to]"""
import random, sys
NEED = [(1, 1000), (10, 1400), (30, 3400), (46, 5000), (91, 5000)]
def need(l):
    for (a, x), (b, y) in zip(NEED, NEED[1:]):
        if l <= b: return x + (y - x) * (l - a) / (b - a)
    return 5000
FIGHT = {"THED": 1.5, "TBHE": 1, "TBHD": .9, "TABH": .65, "TBBH": 1, "TABB": .55, "TBBB": 1, "TABE": .65, "TABF": .6, "BBBB": 2.7}    # length of the fight after the opening stab against Thief, Bard, Healer, Enchanter
def run(mix, a, b, seed=1, other=17.3):
    rnd = random.Random(seed); n = 4; lv = [a] * n; xp = [0.0] * n; t = 0; B = mix.count("B"); half = {}
    while min(lv) < b:
        lead = lv[0]; m = lead - rnd.choice((0, 1, 2, 3, 4, 5)); s2 = sum(l * l for l in lv); t += other + 2 + 8.7 * FIGHT[mix]
        for k, c in enumerate(mix):
            if lv[k] >= 91: continue
            v = 129 * lv[k] ** 2 / s2 * (1.6 * 1.1 ** (B - 1) if c == "B" else 1.1 ** B); g = m - lv[k]; v = 0 if g < -6 else v * max(0, 1 + g / 6)
            xp[k] += v
            while xp[k] >= need(lv[k]): xp[k] -= need(lv[k]); lv[k] += 1
    return t / 3600, lv
if __name__ == "__main__":
    a, b = (int(x) for x in sys.argv[1:3]) if len(sys.argv) > 2 else (1, 91)
    base = None
    for mix in FIGHT:
        h = [run(mix, a, b, s) for s in range(3)]; t = sum(x[0] for x in h) / 3; base = base or t; print(f"{mix}  {t:5.0f} h   {60 * t / (b - a):4.0f} min a level for all four   {60 * t / (b - a) / 4:3.0f} per character level   ends {h[0][1]}")
