import sqlite3,datetime as D,statistics as S,json,random
from collections import defaultdict,Counter
c=sqlite3.connect('file:data/coffeemud_scrape.db?mode=ro',uri=True)
f=lambda t:D.datetime.fromtimestamp(t).strftime('%m-%d %H')
R=c.execute("select f.started_at,f.rounds,f.seconds,f.party_size,f.fight_id,m.commands from fights f join fight_members m on m.fight_id=f.fight_id and m.name='Ganymede' where f.zone like '%Instance%' and f.started_at>strftime('%s','2026-12-25 12:00') order by 1").fetchall()
H=defaultdict(list)
for r in R:H[(f(r[0]),r[3])].append(r)
print('hour party n rounds one-round%'); 
for k,v in H.items():
    if len(v)>8: print(k,len(v),round(S.mean(x[1] or 0 for x in v),1),round(100*sum((x[1] or 0)<=1 for x in v)/len(v)),end=' | ')
print()
print('swords/loot 12-25 20h-12-26',c.execute("select item_name,item_level,datetime(looted_at,'unixepoch','localtime') from loot where looted_at>strftime('%s','2026-12-25 12:00') and item_level>=40 order by looted_at limit 12").fetchall())
print('loot per kill last 2 days',c.execute("select count(*),count(distinct kill_id) from loot where looted_at>strftime('%s','2026-12-25 05:00')").fetchall(),'butcher',c.execute("select count(*) from butcher_yields b join kills k using(kill_id) where killed_at>strftime('%s','2026-12-25 05:00')").fetchall())
# gap by whether loot
cop=c.execute("select f.started_at,f.seconds,f.room_id from fights f where f.leader='Ganymede' and f.zone like '%Instance%' and started_at>strftime('%s','2026-12-26 12:00') order by 1").fetchall()
same=[];one=[];oth=[]
for a,b in zip(cop,cop[1:]):
    g=b[0]-a[0]-(a[1] or 0)
    if (a[2] or '').split('#')[0]!=(b[2] or '').split('#')[0]: oth.append(g)
    elif a[2]==b[2]: same.append(g)
    else: one.append(g)
for n,v in(('same room',same),('other room',one),('next copy',oth)): print(n,len(v),'median',round(S.median(v)),'mean',round(S.mean(min(x,300) for x in v)))
need={r[0]:r[1] for r in c.execute("select level,xp from level_times where name='Ganymede' and whole=1")}
Dd=json.load(open('sim/data/level/solo_Thief.json'))
def at(l,g,k):
    G={int(a):b[k] for a,b in Dd[str(l)]['gaps'].items()}; ks=sorted(G)
    if g<=ks[0]: return G[ks[0]]
    for a,b in zip(ks,ks[1:]):
        if a<=g<=b: return G[a]+(G[b]-G[a])*(g-a)/(b-a)
    return G[ks[-1]]
print('minutes a level, lone thief: maker of the copy is E levels above him; seconds between kills')
for over in (16.4,12):
  for l in (37,46,55,61,70,80,90):
    xp=4000 if l<40 else 5000; o=[]
    for E in (0,1,2,3,4):
        ds=[E-4+i for i in range(5)]
        t=x=0
        for d in ds:
            r=at(l,d,'rounds')
            if at(l,d,'win')<97: t+=8; continue     # walks past it
            lost=at(l,d,'lost'); t+=over+4*r+3*lost; x+=94*(1+d/6)
        o.append(f"+{E}: {xp/x*t/60:.0f} ({xp/x/1.5*t/60:.0f})")
    print(over,l,'  '.join(o),' (in brackets: thieves\' day)')
