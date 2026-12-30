import sqlite3,datetime as D,itertools,math
from collections import defaultdict,Counter
c=sqlite3.connect('file:data/coffeemud_scrape.db?mode=ro',uri=True)
rows=c.execute("""select f.started_at,f.fight_id,m.name,m.level,m.xp from fights f join fight_members m using(fight_id) where f.kills=1 and m.xp>0 and m.name in('Ganymede','Ghast','Gallows','Gamble') order by 1""").fetchall()
F=defaultdict(dict);T={}
for t,i,n,l,x in rows: F[i][n]=(l,x);T[i]=t
H=defaultdict(list)
for i,m in F.items():
    if len(m)>=2 and 'Gallows' in m or len(m)>=3: H[T[i]//3600].append(m)
def err(ms,b):
    # ms fights; b dict bonus ; each fight solve m and scale
    e=0
    for m in ms:
        n=len(m);best=1e9;L=max(v[0] for v in m.values())
        for mob in range(L-8,L+7):
            ps=[]
            for k,(l,x) in m.items():
                f=1+(mob-l)/6
                if f<=0: ps=None;break
                w=l*l*f*b.get(k,1)*(1+.2*(n-1) if k=='Ghast' else 1.1 if 'Ghast' in m else 1)*(.765 if k=='Gallows' else 1)
                ps.append((x,w))
            if not ps: continue
            s=sum(x*w for x,w in ps)/sum(w*w for x,w in ps)
            q=sum(((x-s*w)/max(x,3))**2 for x,w in ps)/len(ps)
            best=min(best,q)
        e+=min(best,.05)
    return e/len(ms)
for h in sorted(H):
    ms=H[h]
    if len(ms)<8: continue
    ms=ms[:40]
    names=sorted({k for m in ms for k in m})
    R=sorted((err(ms,dict(zip(names,b))),b) for b in itertools.product((1,1.5),repeat=len(names)) if min(b)==1)
    e,b=R[0]
    print(D.datetime.fromtimestamp(h*3600).strftime('%m-%d %H'),len(ms),'+50%:',[k for k,v in zip(names,b) if v>1],round(e,4),'none:',round([r for r in R if max(r[1])==1][0][0],4),'next',round(R[1][0],4))
