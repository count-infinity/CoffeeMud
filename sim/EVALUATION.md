# The universal evaluation

The same set of real situations for every class, so that a new idea ("mage with a summoned monster in front") can be compared with an old one, and with the other
classes, in one table. Real creatures and real rooms: what the user's characters analysed on coffeemud.net, with the skills each creature's class teaches.

```
SIMARENA=Plains sh sim.sh 8771          (and 8772, 8773 in other windows)
python3 sim/scripts/evaluate.py Thief             his own tactics
python3 sim/scripts/evaluate.py Mage found missile      one tactic by name (TACTICS in class_fights.py)
LEVELS=1,4,8 KINDS=5 TRIALS=20 python3 sim/scripts/evaluate.py Mage       a closer look at a few levels
```

A cell like `92 -53` means: won 92 of 100, and it cost 53% of his health. `!!` loses more than one fight in five: never pick it. `!` loses more than one in 33, or
costs more than half his health: only when nothing else is left.

## The checklist

**Run by the script**

| | Situation | What it finds out | Passes when |
|---|---|---|---|
| even | one plain creature of his level, he starts it | the daily bread | 97 of 100, under a third of his health |
| above | the same, 3-4 levels above him | how far up he can hunt (more experience a kill) | 97 of 100, otherwise the script must not go there |
| fighter | a Fighter of his level: trips, disarms, kicks, bashes | does he still win on the floor or without a weapon | as even |
| caster | a Mage, Cleric, Druid or Bard of his level | spells, which armour doesn't stop | as even |
| jumped | an aggressive one gets to him first | what the opening move is worth; thieves lose the stab, mages the first missile | wins; half his health is all right |
| pair | two that attack together, from a real room | can he walk into such a room | wins, or the script walks round it |
| crowd | three to five that attack together, from a real room | orcs and kobolds in Moria, soldiers in Gnome Village | nobody passes at low level: walk round it |
| hurt | the even fight, starting at half his health | how early he must rest | 97 of 100, else rest sooner |
| evil | a creature of evil alignment, his level | what holy prayers are worth | as even |
| drained | the even fight, starting with a tenth of his mana | what's left when the spells are gone | he survives; if not, mana decides when he rests |
| fights before a rest | from the even fights: health down to 40%, mana to 20% | mana classes sit around more than they fight | |
| minutes a level | even fights only, 30 s from one to the next, rest awake | quick comparison of tactics, not a promise; the real answer is the day model (below) | under 20 |

**The whole day** (a few minutes, for a tactic that passed): `class_fights.py`, then `packs.py`, then `packs_day.py`: a lone character walks the real map from level 1,
with 30-minute respawns, rooms that attack on sight and deaths. Passes when no level takes more than 20 minutes and nobody dies.

**To check by hand, not in the sim**

- Caught at the wrong moment: asleep or resting when something wanders in. While resting for mana this is a mage's most likely death.
- Darkness: can he see what he's fighting, does he carry a light.
- Lost weapon, lost pet: what does the script do next? (Pet: stop hunting, summon, rest, go on.)
- Hunger, thirst, tiredness (3 h 20 min awake), foot fungus, poison, disease, blindness.
- Places where spells or songs fail: silence, no-magic rooms, water. Dirt needs open ground.
- Running away: does `flee` work before he's down to a third?
- Gear his class may use: metal armour spoils a Bard's songs, a Mage may only wear cloth.
- Leaving the pet behind: doors, water, climbing, recall.

## Rules for a new class

1. Add it to `CLS` in `sim/scripts/class_fights.py`: starting stats, what to train, which skills to buy and when.
2. Give it the plainest thing that could work as its first tactic. Run the evaluation. That table is the one to beat.
3. Change one thing at a time, and read one lost fight's log before believing a bad number: half of the surprises so far were mistakes in the script, not the game.
4. When it passes at a level, let the script use it from there; where nothing passes, the answer is "don't fight those", not a cleverer tactic.
5. A class with too many options (Mage: over 200 spells) starts from what players say works, not from a search through everything.

## Results (2026-12-24, an ordinary found weapon, 24 fights a cell; the summoner 12)

The even fight and the fighter-type one, and minutes a level on even fights only:

| Level | Thief (hide, stab) | Healer (just hits) | Bard (sings, hits) | Mage, Magic Missile only | Mage, summoned monster in front |
|---|---|---|---|---|---|
| 4 | 100 / 100, 6 min | 100 / 100, 7 | 100 / 100, 7 | 100 / 100, 12 | spell comes at 7 |
| 8 | 100 / 100, 9 | 100 / 92, 20 | 100 / 100, 18 | 100 / **58**, 29 | 100 / 100, 19 |
| 12 | 100 / 100, 10 | 100 / **17**, 24 | 100 / **54**, 27 | 92 / **0**, 53 | 100 / 92, 22 |
| 16 | 100 / 100, 13 | 100 / **0**, 29 | 100 / **38**, 35 | 100 / **0**, 78 | 100 / **25**, 35 |
| 20 | 100 / 100, 14 | 100 / **21**, 57 | 100 / **75**, 42 | 100 / **0**, 92 | 92 / 100, 49 |
| 25 | 100 / 100, 19 | 100 / **21**, 84 | 100 / **25**, 66 | 100 / **25**, 122 | 100 / 83, 39 |
| 30 | 100 / 88, 20 | **67** / **8**, 283 | 96 / **33**, 97 | **67** / **8**, 286 | 100 / 100, 40 |
| 40 | 100 / 94, 25 | 100 / **0**, 180 | 100 / **31**, 85 | 100 / **0**, 151 | 100 / 100, 47 |

- **Fighter types** (trip, disarm, bash) are what everyone but the thief loses to. A script must know a creature's class before it picks a fight.
- **Crowds** beat every class at 4-12, the thief too. Walk round those rooms.
- **3-4 levels above** is only for the thief from 16 on, and for the mage from 20 on with a good summon.
- Healer and Bard have only the plainest tactics here; these are the tables to beat.

### The Healer: a maul first, prayers second (2026-12-25)

The Healer column above is out of date twice over: the sim gave a Healer only half his healing (the class doubles it for players; fixed in `SimWorld.classHeals`), and he "just hit".
`evaluate.py Healer made` now, even / fighter type / minutes a level on even fights: 8: 100 / 100, 8 min; 12: 100 / 100, 12; 16: 100 / 100, 16; 20: 100 / 96, 27; 25: 100 / 100, 27;
30: 100 / 54 (timeouts against Kjeldoran guards), 40; 40: 100 / 94, 56.

1. **From level 8 a crafted great maul**: lead at 8, again at 12, iron at 22, nothing newer needed to the mid-40s. This is most of the gain. Armour from drops is enough.
2. Every round: `self < 45 : pray cure (best he has)`. Nothing else before 19.
3. From 19, against evil only (half the creatures at 11-25, few after 50): `mana > 50 : pray godstrike $t`. The walk to the next one gives that mana back, the other half is for cures.
4. From 24 keep Bless, Holy Aura and Holy Word up (10-20% faster). Before 24 blessings change nothing, so he doesn't buy them.
5. Trains: wisdom, dexterity to 18, strength, constitution, the four prayers, then health. A critical hit depends on dexterity alone, to the third power, and the level difference is added to it:
   he hits far harder on creatures 2-4 levels below him than on those above.
6. Skip Fighter types from about 25 (Kjeldoran guards: 600 health, nobody wins) and, below 8, every group.

### The mage: summon, look at its level, summon again (the user's way of playing it, confirmed)

`Monster Summoning`, level 7. What comes moves in steps: 6 (level 7), 12, 15, then dragons of 25, 35, 45, 55, 65, 75, 85. Between two steps it's a toss-up: at level 30 either a 25 or a 35.
Against a level 31 troll the 35 won 13 of 13, mostly in one to five rounds; the 25 lost all 5, and then the mage died.

1. `cast "monster summoning"`; look at what came. Below his level: cast again (it sends the old one away). One or two casts are usually enough, 3-7 at 20.
   Costs 56 mana at 8, 44 at 20, 29 at 35. **Not worth repeating at 13-19**: a 15 (12 at 13) is the best there is.
2. `formation <pet> front`, `formation <me> 2`, `automelee off`, `autoassist off`.
3. One Magic Missile to start it, then hands off. The creature turns on the pet. Every further spell pulls it back to the mage (42 health lost a fight at level 8 without a pet, 11 with one
   and spells every round, 4 with one missile only).
4. It leaves after 4 x level + 40 ticks: 8 minutes at 20, 12 at 35. Stop hunting a minute before, summon the next one.
5. The pet takes its share of the experience: he gets 53-72% of a lone kill, less the higher the pet. That's why it's 40-50 minutes a level although he hardly gets hurt.
   He should hunt higher to make up for it: not tried yet beyond 4 levels above.

Weak spots: 1-6 (Magic Missile runs out after a fight or two; needs small prey and long rests) and 13-19 (the monster is too weak for fighter types).
`summons.py` lists what comes at each level.
