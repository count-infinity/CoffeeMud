#!/usr/bin/env python3
"""Which song the Bard should sing: Ganymede (export), a level 37 Bard and a level 35 Healer against real creatures. SONGS=Armor,Valor,Quickness+R4 (R4: Rejoicing 4, S4: Sharp 4) SC=even,above LV=37 OUTF=out.json python3 sim/scripts/songs.py"""
import json,os,sys,time,statistics as st
sys.path.insert(0,'sim/scripts'); os.environ.setdefault("SKILLS","class")
import class_fights as cf, packs as pk, evaluate as ev
SONGS=[x for x in os.environ.get("SONGS","none,Armor,Quickness,Valor,Blasting,Health,Protection,Strength,Death,Clumsiness,Lethargy").split(",")]
SC=os.environ.get("SC","even,above,fighter,caster,pair,crowd").split(","); LV=int(os.environ.get("LV","37")); TR=int(os.environ.get("TRIALS","24")); K=int(os.environ.get("KINDS","4")); ev.KINDS=K
mobs=json.load(open("sim/data/level/creatures.json")); by={(m["name"],m["zone"]):m for m in mobs}; P=pk.packs(mobs); S=ev.scenes(mobs,P,by,LV)
S["much"]=ev.pick(mobs,LV,5,8,lambda m:True)
BAD=("malicious",); ENEMY={"Death","Clumsiness","Lethargy","Distraction","Inebriation"}
RULES=['lowest < 70 : pray "cure critical wounds" $lowest','lowest < 85 & mana > 40 : pray "cure light wounds" $lowest']
def team(port,x=0):
    g=cf.call(port,'/api/load',{"path":"data/Ganymede_lvl_33.cmare"})["ids"][0]; cf.call(port,'/api/op',dict(id=g,ops=[dict(op="wear",i=10,slot="wield")]))
    b,_,_=cf.hero(port,"Bard",37); h,_,_=cf.hero(port,"Healer",35)
    if x: cf.call(port,'/api/op',dict(id=b,ops=[dict(op="addExpertise",id=f"{x[0]}{n}") for n in range(1,x[1]+1)]))
    return g,b,h
def one(port,j):
    song,sc=j; name,_,x=song.partition("+"); g,b,h=team(port,(dict(R="REJOICESING",S="SHARPSING")[x[0]],int(x[1:])) if x else 0); rows=[]
    hide=sc not in("pair","crowd")
    for who in S[sc]:
        t=[pk.spec(m) for m in who]
        bard=dict(id=b,plan="attack",opener=["kill $t"])
        if name in ENEMY: bard["opener"]=["kill $t","sing "+name.lower()]
        elif name!="none": bard["effects"]=["Song_"+name]
        body=dict(party=[dict(id=g,plan="attack",opener=["backstab $t"] if hide else ["kill $t"],effects=["Thief_Hide"] if hide else []),bard,dict(id=h,plan="rules",rules=RULES,opener=["kill $t"])],pack=t,foeAI=True,trials=TR,maxRounds=90,lossWhen="any")
        try:r=cf.call(port,'/api/party',body)
        except RuntimeError:
            for y in t:y["race"]="Human"
            r=cf.call(port,'/api/party',body)
        rows.append(dict(who=[f'{y["name"]} {pk.mid(y)["level"]}' for y in who],r=r))
        if r["anyDeathPct"]>0:
            [cf.call(port,'/api/close',dict(id=i)) for i in(g,b,h)]; g,b,h=team(port,(dict(R="REJOICESING",S="SHARPSING")[x[0]],int(x[1:])) if x else 0)
    [cf.call(port,'/api/close',dict(id=i)) for i in(g,b,h)]; return rows
INFO=dict(G=(34,14,286),B=(37,18,212),H=(35,18,245)); ST=dict(H=dict(INTELLIGENCE=6,WISDOM=22),B=dict(INTELLIGENCE=8,WISDOM=6),G=dict(INTELLIGENCE=10,WISDOM=12))
def summ(rows):
    o=[]
    for x in rows:
        r=x["r"]; n=r["meanRounds"]; net=[max(0,m["takenPerRound"]*n-m["healedPerFight"]) for m in r["members"]]; mana=[m["manaPerFight"] for m in r["members"]]
        rest=max(max(net[i]/ev.HEAL(INFO[k][0],INFO[k][1]),mana[i]/ev.MANA(INFO[k][0],ST[k]))*20 for i,k in enumerate("GBH"))
        tk=sum(m["takenPerRound"] for m in r["members"])*n
        o.append(dict(win=r["winPct"],down=r["anyDeathPct"],n=n,taken=tk,mana=mana[2],sec=max(n*4+20,n*4+rest),sw=[m["dealtPerRound"] for m in r["members"]]))
    return {k:st.mean(y[k] for y in o) for k in("win","down","n","taken","mana","sec")}|{"dealt":[round(st.mean(y["sw"][i] for y in o)) for i in range(3)]}
if __name__=="__main__":
    t0=time.time(); jobs=[(s,c) for c in SC for s in SONGS if S[c]]; done=cf.each(jobs,one); json.dump({"|".join(k):v for k,v in done.items()},open(os.environ.get("OUTF",os.path.dirname(os.path.abspath(__file__))+"/songs.json"),"w")); print("%.0f s"%(time.time()-t0))
    for c in SC:
        if not S[c]: continue
        print("==",c,"; ".join("+".join(f'{pk.mid(m)["name"] if "name" in pk.mid(m) else m["name"]} {pk.mid(m)["level"]}' for m in w) for w in S[c]))
        for s in SONGS:
            if (s,c) not in done: continue
            v=summ(done[(s,c)]); print(f'  {s:14s} no one down {100-v["down"]:4.0f}%  rounds {v["n"]:5.1f}  taken {v["taken"]:5.0f}  heal mana {v["mana"]:4.0f}  sec/fight {v["sec"]:4.0f}  dealt/round G,B,H {v["dealt"]}')
