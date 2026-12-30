#!/usr/bin/env python3
"""Load Ganymede/Ghast/Gallows from data/*.cmare into the running sim (http://127.0.0.1:8765) and equip them.
Run from the repo root: python3 sim/scripts/simparty.py setup  -> prints the sim ids. call(path, body) is the API helper."""
import json, sys, urllib.request
S = "http://127.0.0.1:8765"
def call(path, body=None):
    req = urllib.request.Request(S + path, data=None if body is None else json.dumps(body).encode(),
                                 headers={"X-Sim": "1", "Content-Type": "application/json"}, method="GET" if body is None else "POST")
    d = json.load(urllib.request.urlopen(req, timeout=600))
    if d.get("error"): raise SystemExit(path + ": " + d["error"])
    return d
def setup():
    ids = {}
    for c in ("Ganymede", "Ghast", "Gallows"):
        ids[c] = call("/api/load", {"path": "data/%s.cmare" % c})["ids"][0]
    call("/api/op", {"id": ids["Ganymede"], "ops": [{"op": "wear", "i": 28, "slot": "wield"}]})
    call("/api/op", {"id": ids["Ghast"], "ops": [
        {"op": "addItem", "kind": "weapon", "name": "a short sword", "level": 1}, {"op": "wear", "last": True, "slot": "wield"},
        {"op": "addItem", "kind": "armor", "name": "a nice tunic", "level": 1, "slot": "TORSO"}, {"op": "wear", "last": True, "slot": "torso"},
        {"op": "addItem", "kind": "armor", "name": "a pair of pants", "level": 1, "slot": "LEGS"}, {"op": "wear", "last": True, "slot": "legs"},
        {"op": "addItem", "kind": "armor", "name": "a pair of shoes", "level": 1, "slot": "FEET"}, {"op": "wear", "last": True, "slot": "feet"}]})
    # stand-in armor defaults to metal, and Bards fumble songs in metal: make it cloth like his real clothes
    d = call("/api/char?id=" + ids["Ghast"])
    call("/api/op", {"id": ids["Ghast"], "ops": [{"op": "item", "i": i, "material": "COTTON"}
                                                for i, it in enumerate(d["items"]) if it["kind"] == "armor"]})
    # the export has him amputated (both legs, a foot, right hand: always sitting); plan for him restored
    call("/api/op", {"id": ids["Ghast"], "ops": [{"op": "delEffect", "id": "Amputation"}]})
    return ids
if __name__ == "__main__":
    if sys.argv[1] == "setup":
        print(json.dumps(setup()))
