import sys; sys.path.insert(0,"sim/scripts")
import check_live as C, statistics as st
def go(name,ops,flam=True):
    i=C.call("/api/load",{"path":"data/Ganymede_lvl_33.cmare"})["ids"][0]
    C.call("/api/op",{"id":i,"ops":[{"op":"wear","i":10 if flam else 1,"slot":"wield"}]+ops}); s=C.call("/api/char?id="+i)["sheet"]; out=[]
    for l in (31,32,33,34,35,36):
        b={"attacker":i,"target":{"kind":"generic","level":l,"race":"Human"},"tactics":{"plan":"attack","opener":["hide","backstab $t"]},"trials":25,"maxRounds":150}
        R=[C.call("/api/fight",b) for _ in range(12)]; m=lambda q: st.mean(x[q] or 0 for x in R)
        # seconds per kill before any walking: the fight, plus getting the health back awake (32 every 20 s: 5+17+9 at level 34, constitution 17)
        lost=m("takenPerFight"); kills=3800/(94*(1+(l-34)/6)); fight=4*m("meanRounds"); rest=lost/30*20
        out.append(f"L{l} {m('winPct'):.0f}% {m('meanRounds'):.1f}r hit{m('heroHitPct'):.0f} lost{lost:.0f} -> {kills:.0f} kills x {fight+rest:.0f}s = {kills*(fight+rest)/60:.0f}m, {1200/kills-fight-rest:.0f}s spare")
    print("==",name,{k:s[k] for k in("prowess","damage","defence")}); print("\n".join(out))
go("flamberge",[]); go("short sword",[],False); go("flamberge, +20 prowess",[{"op":"base","id":"attack","value":53}]); go("flamberge, DEX 24",[{"op":"stat","id":"DEXTERITY","value":24}])
