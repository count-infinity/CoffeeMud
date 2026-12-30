import json,sys,os,random,statistics as st
sys.path.insert(0,'sim/scripts'); from creatures import need,pays; from apart_days import heal
def load(w,v): return {int(k):x for k,x in json.load(open(f"sim/data/level/apart_real_{w}_s{v}.json")).items()}
def rows(w,L,d,slow=2,cut=1.0,pick=None):
    s=d["sheet"]; asl=heal(L,s["con"],True); D={}
    for r in d["rows"]:
        hurt=r["lost"]*slow*cut; x=pays(r["level"]-L)
        if x<=0 or r["win"]<97 or hurt>.6*s["hp"]: continue
        t=15+(5 if w=="Thief" else 0)+2.7+4*slow*r["rounds"]+hurt/asl*(.35 if w=="Healer" else .7); D[r["name"],r["zone"]]=(x/t,x,t)
    return sorted(D.values(),reverse=True)
def mins(L,D,n): b=D[:n]; return need(L)/sum(x for _,x,_ in b)*sum(t for *_,t in b)/60
def whole(m):
    k=sorted(m); T=0
    for l in range(1,91):
        a=max((x for x in k if x<=l),default=k[0]); b=min((x for x in k if x>=l),default=k[-1]); T+=m[a] if a==b else m[a]+(m[b]-m[a])*(l-a)/(b-a)
    return T/60
for slow in (1,2):
  print("fights as in the sim" if slow==1 else "fights twice as long and hurtful")
  for w in "Healer Bard Thief Fighter Druid".split():
    B=load(w,"0"); o=[]
    for n,(v,cut) in dict(Haste=("H",1),Frenzy=("F",1),Stoneskin=("0",.76)).items():
        V=load(w,v); a,b={},{}
        for L in B:
            x,y=rows(w,L,B[L],slow),rows(w,L,V[L],slow,cut)
            k=max(3,len(B[L]["rows"])//3); k=min(k,len(x),len(y))
            if k<2: continue
            a[L],b[L]=mins(L,x,k),mins(L,y,k)
        o.append(f"{n} {100*(whole(b)/whole(a)-1):+.0f}% ("+" ".join(f"{L}:{100*(b[L]/a[L]-1):+.0f}" for L in a)+")")
    print(f"  {w:8s}","\n           ".join(o))
