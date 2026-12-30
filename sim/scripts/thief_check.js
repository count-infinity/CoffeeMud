// Compares thief_model.js with the engine runs in sim/data/thief_sweep.json (or the file named).
const fs = require('fs'), M = require('./thief_model.js');
const d = JSON.parse(fs.readFileSync(process.argv[2] || 'sim/data/thief_sweep.json'));
const rows = [];
for (const x of d.runs) {
  if (x.r.error || x.cfg.speed !== 1) continue;
  const t = x.kind === 'mob' ? d.mobs[x.target] : d.targets[x.target];
  const foe = { level: t.level, hp: t.hp, defence: x.r.foeSheet.defence, prowess: x.r.foeSheet.prowess, damage: x.r.foeSheet.damage, STR: x.r.foeStats.STRENGTH, DEX: x.r.foeStats.DEXTERITY };
  const m = M(Object.assign({}, x.cfg, { armor: x.cfg.armor - 10 }), foe);
  rows.push({ kind: x.kind, t: t.name, c: x.cfg, sw: x.sweep, simWin: x.r.winPct, win: m.win, simTaken: x.r.takenPerRound, tpr: m.taken, simHit: x.r.heroHitPct, hit: m.hit, simFoeHit: x.r.foeHitPct, foeHit: m.foeHit, simDpr: x.r.dealtPerRound, dpr: m.dealt, foe, mr: x.r.meanWinRounds, kr: m.rounds, lost: m.lost, simLost: x.r.takenPerFight, saves: x.r.saves, speed: x.r.foeSheet.speed });
}
for (const k of ['sweep', 'prof', 'random', 'mob']) {
  const r = rows.filter(x => x.kind === k), e = r.map(x => x.win - x.simWin), q = e.map(Math.abs).sort((a, b) => a - b);
  console.log(k, r.length, 'win points off: mean', (e.reduce((a, b) => a + b, 0) / r.length).toFixed(2), 'mean abs', (q.reduce((a, b) => a + b, 0) / r.length).toFixed(2), 'p95', q[Math.floor(.95 * r.length)].toFixed(1), 'max', q[q.length - 1].toFixed(1),
    '| taken/round ratio', (r.reduce((a, x) => a + x.tpr, 0) / r.reduce((a, x) => a + x.simTaken, 0)).toFixed(3));
}
const w = rows.filter(x => x.simWin > 99.8 && x.simLost > 1);
console.log('always-won fights', w.length, 'hit points lost, model/engine', (w.reduce((a, x) => a + x.lost, 0) / w.reduce((a, x) => a + x.simLost, 0)).toFixed(3));
rows.sort((a, b) => Math.abs(b.win - b.simWin) - Math.abs(a.win - a.simWin));
for (const x of rows.slice(0, 14)) console.log(x.kind, x.t, x.sw, x.c.opener, 'sim', x.simWin, 'model', x.win.toFixed(1), 'taken', x.simTaken, x.tpr.toFixed(1), 'dpr', x.simDpr, x.dpr.toFixed(1), JSON.stringify(x.foe), 'spd', x.speed);
