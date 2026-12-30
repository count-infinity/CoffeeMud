#!/usr/bin/env python3
"""What to train, in what order: the same character built with different orders, against the creatures at its own level and 2 above.
PORTS=8771,8772,8773 python3 sim/scripts/train_orders.py Thief|Bard|Healer [levels]   (needs creatures.json)
RACE=Elf tries another race. Prints win%, rounds and health lost a fight, and the seconds a kill takes with the sleep to mend it."""
import json, os, sys
import class_fights as C
from day import heal
D, W, I, K, S, H = "DEXTERITY", "WISDOM", "INTELLIGENCE", "CONSTITUTION", "STRENGTH", "CHARISMA"
MAIN = dict(Thief=(D, 26), Bard=(H, 25), Healer=(W, 23))
def orders(cls):
    m, top = MAIN[cls]; second = [x for x in (S, K, D) if x != m]
    return {"cm stats' own (18s)": [(m, 18), (W if m != W else I, 18), (I if m != W else K, 18), (K, 18)], f"{m[:3]} to 22, then STR": [(m, 22)] + [(x, 18) for x in second], f"{m[:3]} to {top}, then STR": [(m, top)] + [(x, 18) for x in second],
            f"{m[:3]} to {top}, then CON": [(m, top), (K, 18), (S, 18)], f"{m[:3]} to 22, DEX to 22, STR": [(m, 22), (D, 22), (S, 18)], "DEX to 25 first": [(D, 25), (m, 22), (S, 18)], "DEX to 22 first": [(D, 22), (m, 22), (S, 18)], "STR first": [(S, 18), (m, top), (K, 18)], f"{m[:3]} to {top}, then health": [(m, top)]}
def one(port, job):
    cls, l, name = job; C_ = C.CLS[cls]; old = C_["want"]
    mine = dict(C_, charClass=cls, race=os.environ.get("RACE", C_["race"]), want=tuple((s, n, 0) for s, n in orders(cls)[name])); saved = C.CLS; key = f"{cls}@{name}"; C.CLS[key] = mine
    b = C.build(key, l); i, sheet, _ = hero(port, cls, key, l); t = C.tactic(cls, l); rows = []
    for gap in (0, 2):
        for _ in range(3): rows.append(C.fight(port, i, dict(kind="generic", level=l + gap, race="Human"), t, 40))
    C.call(port, "/api/close", dict(id=i)); m = lambda k: sum(r[k] or 0 for r in rows) / len(rows)
    return m("winPct"), m("meanRounds"), m("takenPerFight"), sheet, b[0]
def hero(port, cls, key, l):
    b = C.build; C_build = lambda c, lv: b(key, lv); return C.hero(port, key, l, build=C_build)
if __name__ == "__main__":
    cls = sys.argv[1]; levels = [int(x) for x in (sys.argv[2] if len(sys.argv) > 2 else "20,34,49").split(",")]
    done = C.each([(cls, l, n) for l in levels for n in orders(cls)], one)
    for l in levels:
        for n in orders(cls):
            if (cls, l, n) not in done: continue
            win, r, lost, s, st = done[(cls, l, n)]; sec = 4 * r + lost / heal(l, st[K], True) * 20
            print(f"{cls} {l} {n:28s} win {win:3.0f}% {r:4.1f} rounds, {100 * lost / s['hp']:3.0f}% health, {sec:4.0f} s a kill | " + " ".join(f"{k[:3]}{v}" for k, v in st.items()) + f" hp{s['hp']} prowess{s['prowess']}")
