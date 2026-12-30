// A lone thief's fight, worked out exactly from the engine's formulas: no dice, so no noise.
// Sources: MUDFight.rollToHit, adjustedAttackBonus, adjustedArmor, adjustedDamage; FORMULA_* in coffeemud.ini;
// Thief_SneakAttack, Thief_BackStab; StdAbility.proficiencyCheck.  Checked against the engine by sim/scripts/thief_check.js.
// c: {attack,damage,armor: points added by gear; STR,DEX: base stats; hp; sneak,bs: proficiency 0-100; opener: kill|hiddenkill|backstab}
// foe: {level,hp,defence,prowess,STR,DEX}
(function (root) {
  const ME = { level: 10, attack: 9, damage: 13, armor: 5, raceDex: 1, maxStr: 18, maxDex: 26 };
  // needs a 1-100 roll under the score; the score is held between 5 and 95 (Dice.normalizeAndRollLess)
  function toHit(att, arm, gap) {
    const m = arm === 0 ? 1 : arm < 0 ? -1 / arm : arm, score = Math.round(50 * (att || 1) / m) + (gap > 0 ? gap * gap : -gap * gap);
    return { score, p: (Math.max(5, Math.min(95, score)) - 1) / 100 };
  }
  function critPct(now, base, gap) {
    const g = Math.min(10, gap), a = Math.max(0, (now - 10 + g) / 2.5), b = (base - 10 + g) / 2.5;
    return Math.max(0, a * b) * b;
  }
  // one hit's damage as [amounts, chances]: evenly 1 to D, plus strength and level gap, plus any critical, less the cut for hitting upward
  function hitDamage(D, str, crit, over, gap) {
    const m = new Map(), N = 240, pc = Math.max(0, Math.min(100, Math.round(crit) - 1)) / 100;
    const up = gap < 0 ? 1 - Math.min(12, -gap) ** 2 / 120 : 1;
    const add = (v, p) => { v = Math.max(0, Math.round(v)); m.set(v, (m.get(v) || 0) + p); };
    for (let i = 0; i < N; i++) {
      const d = Math.max(1, 1 + (D - 0.5) * (i + 0.5) / N + (str - 10 + gap) / 5);
      if (pc < 1) add(d * up, (1 - pc) / N);
      if (pc > 0) add((d + Math.round(d * crit / 50 + over / 2)) * up, pc / N);
    }
    return [[...m.keys()], [...m.values()]];
  }
  const mean = d => d[0].reduce((s, v, i) => s + v * d[1][i], 0);
  // the chance hp runs out on each swing in turn; hits(r) gives swing r's [chance to hit, damage]
  function downOn(hp, hits, max) {
    let left = new Float64Array(hp + 1), sum = 1; left[hp] = 1;
    const out = [];
    for (let r = 0; r < max && sum > 1e-7; r++) {
      const [p, d] = hits(r), next = new Float64Array(hp + 1), n = d[0].length;
      let dead = 0;
      for (let h = 1; h <= hp; h++) {
        const q = left[h]; if (q < 1e-12) continue;
        next[h] += q * (1 - p);
        for (let i = 0; i < n; i++) { const v = d[0][i], w = q * p * d[1][i]; if (v >= h) dead += w; else next[h - v] += w; }
      }
      left = next; sum -= dead; out.push(dead);
    }
    return out;
  }
  const memo = new Map();
  function once(key, fn) { let v = memo.get(key); if (v === undefined) { if (memo.size > 6000) memo.clear(); memo.set(key, v = fn()); } return v; }

  function thiefModel(c, foe) {
    const str = Math.min(c.STR, ME.maxStr), dexB = Math.min(c.DEX, ME.maxDex), shown = c.DEX + ME.raceDex + (c.gearDex || 0);
    const dexN = Math.min(shown, ME.maxDex), over = Math.max(0, shown - ME.maxDex), gap = ME.level - foe.level;
    const att = Math.round(50 + ME.attack + c.attack + ((str - 9) / 5) ** 3);
    const arm = Math.round(ME.armor + c.armor + (dexN - 9) / 5 * ((dexB - 9) / 5) ** 2 + over);
    const crit = critPct(dexN, dexB, gap), D = ME.damage + c.damage;
    const sp = c.opener === 'kill' ? 0 : (c.sneak || 0) / 100, snD = D + Math.round(D / 4 * sp), snA = Math.round(50 * sp);
    const swing = (a, dmg) => once(['s', a, dmg, str, dexN, dexB, over, foe.level, foe.defence].join(), () => [toHit(a, foe.defence, gap).p, hitDamage(dmg, str, crit, over, gap)]);
    const norm = swing(att, D), first = swing(att + snA, snD), factor = Math.round(ME.level / 6) + 2;
    let open = first, stab = null;
    if (c.opener === 'backstab') {
      // a back stab that is spotted still swings, without the bonus; the skill roll is held to 5-95 as well
      stab = swing(att + snA + 100, snD * factor);
      const ok = (Math.max(5, Math.min(95, c.bs || 0)) - 1) / 100, P = ok * stab[0] + (1 - ok) * first[0];
      open = [P, [stab[1][0].concat(first[1][0]), stab[1][1].map(x => x * ok * stab[0] / P).concat(first[1][1].map(x => x * (1 - ok) * first[0] / P))]];
    }
    const foeHit = toHit(50 + foe.prowess, arm, -gap), fCrit = critPct(foe.DEX, foe.DEX, -gap);
    const foeDmg = once(['f', foe.level, foe.STR, foe.DEX].join(), () => hitDamage(foe.level, foe.STR, fCrit, 0, -gap));
    const K = once(['k', foe.hp, att, snA, D, str, dexN, dexB, over, foe.level, foe.defence, c.opener, c.bs].join(), () => downOn(foe.hp, r => r === 0 ? open : r === 1 ? first : norm, 400));
    const X = once(['x', c.hp, foeHit.p, foe.level, foe.STR, foe.DEX].join(), () => downOn(c.hp, () => [foeHit.p, foeDmg], 400));
    // K[0] is the opening strike; after it both swing once a round, in random order
    let win = K[0], alive = 1, acts = 0, rounds = 0;
    for (let r = 1; r < Math.max(K.length, 1); r++) { const x = X[r - 1] || 0, next = alive - x; win += K[r] * (next + x / 2); alive = next; acts += K[r] * (r - 0.5); rounds += K[r] * r; }
    const dealt = norm[0] * mean(norm[1]), taken = foeHit.p * mean(foeDmg);
    return {
      win: 100 * Math.max(0, Math.min(1, win)), cost: 100 * taken * acts / c.hp, lost: taken * acts, rounds,
      hit: 100 * norm[0], hitScore: toHit(att, foe.defence, gap).score, avgHit: mean(norm[1]), crit: Math.max(0, Math.min(100, Math.round(crit) - 1)), critAdd: 2 * crit,
      dealt, taken, foeHit: 100 * foeHit.p, foeScore: foeHit.score, opener: open[0] * mean(open[1]), attackShown: att - 50, armorShown: arm
    };
  }
  thiefModel.me = ME;
  if (typeof module !== 'undefined') module.exports = thiefModel; else root.thiefModel = thiefModel;
})(typeof window !== 'undefined' ? window : globalThis);
