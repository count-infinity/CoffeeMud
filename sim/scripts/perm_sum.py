#!/usr/bin/env python3
"""What a spell made permanent is worth over a whole life, alone: python3 sim/scripts/perm_sum.py Thief Fighter ...   (needs perm_runs.sh's files)
Same creatures with and without it, fights twice as long and as hurtful as the sim's (the live case). Per level: damage a fight, and minutes a level = the best third (by XP a minute) of the creatures
he can take (wins 97%, under 60% of his health), each: a walk of WALK s, the fight, sleep until the damage is back. Only comparisons mean anything, not the minutes themselves (apart_days.py has those)."""
import json, os, statistics as st, sys
sys.path.insert(0, os.path.dirname(__file__)); from creatures import need, pays; from apart_days import heal
WALK = float(os.environ.get("WALK", 15)); NAMES = dict(S="Stoneskin", H="Haste", F="Frenzy", HF="Haste+Frenzy", HFS="all three")
def load(w, v): return {int(k): x for k, x in json.load(open(f"sim/data/level/apart_real_{w}_p{v}.json")).items()}
def level(w, L, d, slow=2):
    s = d["sheet"]; asl = heal(L, s["con"], True); D = []
    for r in d["rows"]:
        hurt = r["lost"] * slow; x = pays(r["level"] - L)
        if x <= 0 or r["win"] < 97 or hurt > .6 * s["hp"]: continue
        t = WALK + (5 if w == "Thief" else 0) + 2.7 + 4 * slow * r["rounds"] + hurt / asl * (.35 if w == "Healer" else .7); D.append((x / t, x, t, hurt))
    D.sort(reverse=True); best = D[:max(3, len(d["rows"]) // 3)]
    if not best: return None
    return dict(min=need(L) / sum(x for _, x, _, _ in best) * sum(t for _, _, t, _ in best) / 60, can=len(D), hurt=st.mean(h for *_, h in best) / s["hp"])
def taken(a, b):
    """damage a fight against the creatures he beats both ways: how much less"""
    A = {(r["name"], r["zone"]): r for r in a["rows"]}; p = [(A[r["name"], r["zone"]]["lost"], r["lost"]) for r in b["rows"] if (r["name"], r["zone"]) in A and r["win"] >= 90 and A[r["name"], r["zone"]]["win"] >= 90]
    return sum(y for _, y in p) / max(1e-9, sum(x for x, _ in p)) - 1
def whole(m):
    """hours 1-91 from the levels measured, straight lines between them"""
    k = sorted(m); T = 0
    for l in range(1, 91):
        a = max((x for x in k if x <= l), default=k[0]); b = min((x for x in k if x >= l), default=k[-1]); T += m[a] if a == b else m[a] + (m[b] - m[a]) * (l - a) / (b - a)
    return T / 60
if __name__ == "__main__":
  for w in sys.argv[1:]:
      B = load(w, "0"); base = {L: level(w, L, d) for L, d in B.items()}; print(f"== {w}: nothing: " + " ".join(f"{L}:{x['min']:.0f}m/{x['can']}" if x else f"{L}:-" for L, x in base.items()))
      for v, n in NAMES.items():
          try: V = load(w, v)
          except FileNotFoundError: continue
          got = {L: level(w, L, d) for L, d in V.items()}; both = [L for L in base if base[L] and got.get(L)]
          print(f"  {n:13s} time " + " ".join(f"{L}:{100 * (got[L]['min'] / base[L]['min'] - 1):+.0f}%" for L in both) + f"  | 1-91 {100 * (whole({L: got[L]['min'] for L in both}) / whole({L: base[L]['min'] for L in both}) - 1):+.0f}%")
          print(f"  {'':13s} hurt " + " ".join(f"{L}:{100 * taken(B[L], V[L]):+.0f}%" for L in both) + "  | takes on " + " ".join(f"{got[L]['can'] - base[L]['can']:+d}" for L in both))
