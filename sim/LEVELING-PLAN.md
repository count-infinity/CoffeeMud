# Plan: All Support, Universal Thief, Universal Healer, Universal Bard

Status, 2026-12-24: steps 1 to 3 have a first version (creature table, sim checked against live fights, walking model). No script written yet.

## 1. The goal

Four Lua scripts for cmhelper:

| Script | What it is |
|---|---|
| **All Support** | Keeps any character alive, fed, rested, supplied and out of trouble. Same for everybody. |
| **Universal Thief** | Levels a lone thief from 1 to 91: where to hunt, what to attack, how to fight, what to train. |
| **Universal Healer** | The same for a lone healer. |
| **Universal Bard** | The same for a lone bard. |

**Done means:** every level takes 20 minutes or less, each level on its own. No averaging: a 5-minute
level doesn't pay for a 35-minute one. "Takes 20 minutes" means 9 simulated runs out of 10 make it, with
walking, sleeping, eating, shopping and training included.

Thief comes first, all the way to 91. Healer and Bard reuse everything except the fighting.

## 2. What the numbers already say

From the game's code, checked against the live fight log where possible.

**XP needed.** Level 10 takes 1,400, level 30 takes 3,400, and every level from about 46 on takes 5,000.

**XP per kill, solo.** 100 at your own level, plus or minus a sixth of that per level of difference, and 0 for
anything more than 6 levels below you. Live kills at even level paid 94, so the plan uses 94.

**So this is the time you get per kill, with walking and sleeping included:**

| Your level | Mobs at your level | 2 above | 4 above | 6 above |
|---|---|---|---|---|
| 10 | 15 kills, 81 s each | 12, 107 s | 9, 134 s | 8, 161 s |
| 30 | 37 kills, 33 s each | 28, 44 s | 22, 55 s | 19, 66 s |
| 46-91 | 54 kills, 23 s each | 40, 30 s | 32, 38 s | 27, 45 s |

A round is 4 seconds, so at 46+ an even-level kill has to be dead, looted and walked away from in under 6 rounds.

**A first test of a thief.** Ganymede at 26 with his old (good) gear, backstab opener, average mobs:

| Mob | Fight | Health lost | Verdict |
|---|---|---|---|
| Same level | 6 rounds (24 s) | 4% | Fits: he has 38 s per kill at that level |
| 4 above | 15 rounds (60 s) | 26% | Doesn't fit: 63 s per kill leaves nothing for walking or sleep |
| 8 above | | | Loses every time |

So "hunt higher for more XP" isn't automatically faster. Finding mobs with **low health for their level**
probably matters more, and that is what the real creature data is for.

**Two hard limits:**

1. **Mobs run out.** With a 30-minute respawn, one level at 46+ uses up 27 to 54 mobs that can't be reused for the next
   level. The route has to rotate through several areas.
2. **We barely know the creatures above 50.** Spawn points we know, with a known level:

| Levels | 1-10 | 11-20 | 21-30 | 31-40 | 41-50 | 51-60 | 61-70 | 71-80 | 81-91 |
|---|---|---|---|---|---|---|---|---|---|
| Known spawn points | 2,190 | 975 | 974 | 356 | 323 | 76 | 8 | 3 | ~150 |

The game's own area list shows plenty of areas there (section 7). We just have no creature data for them.

## 3. How the scripts are built

**The thinking happens in the sim; the script only looks things up.** The sim works out a table, one row per level.
The Lua script is a small state machine that reads the row and does it. If a level turns out slow, the table changes, not the code.

A row, for example (made-up values):

    [23] = { train = {"DEX"}, gain = true, learn = {}, practice = {"Back Stab"},
             hunt = {from = -1, to = 2}, areas = {"...", "..."},
             opener = "hide; backstab $t", rounds = {...}, sleepBelow = 35, leaveBelow = 30 }

**One list of states, highest first.** Twice a second it takes the first one that applies. The goal (levelling) is always the last
line. Anything above it pauses the goal, and the goal picks up where it was.

### All Support

| # | State | What it does | Today |
|---|---|---|---|
| 1 | Disconnected | Reconnect, then look where I am | works in `cm level` only |
| 2 | Dead | Find out where I woke up, get dressed from what's left, fetch the body if the way is safe, else carry on without | mostly new |
| 3 | Arrested, cuffed, jailed, on parole | Stop everything, don't resist, wait for release, then go on | Midgaard only, in `cm newbie` |
| 4 | Get out | Big hit, low health, a losing fight: reset or flee, then recall | works in `cm level` only |
| 5 | Fight | Hand over to the class script | exists |
| 6 | Weapon gone | Pick it up or draw the spare; don't hunt barehanded | new |
| 7 | Can't act | Blind, poisoned, webbed, asleep, too dark: the known cure, or wait it out | partly |
| 8 | After the kill | Loot, wear it if it's better | exists |
| 9 | Hungry, thirsty | Eat and drink until full, skip dry fountains, refill | exists |
| 10 | Tired or hurt | Sleep until recovered, somewhere quiet | exists |
| 11 | Running low | Food, water, torches, money: one round of the shops | in `cm level`, `cm supplies` |
| 12 | Levelled up | Spend trains and practices as the row says, practices into trains included | only attributes |
| 13 | Stuck | Same place, nothing done for 2 minutes: next area, then recall and start over | in `cm level` only |
| 14 | **The goal** | Hunt | |

Most of this exists, but tied to the team run. The job is to pull it out so that it works for a lone character, whoever it is,
with **one command to start and one to stop**.

## 4. The model

Three layers, because no single one can do it all.

**Layer 1: real fights.** The combat simulator runs the actual game code. For each level, each candidate build and each real creature near that
level, it gives rounds, health lost, chance of winning and chance of dying. It does roughly 200 to 330 fights a second per
copy, and this computer can run three copies. A thousand pairings at 100 fights each takes 2 to 3 minutes, so doing that for all 91 levels is 3 to 4 hours. Simple arithmetic throws out the hopeless pairings first.

**Layer 2: a day in the life.** A fast simulator walks the thief across the real map:
- every step costs time and movement
- each creature is where it was really seen, and gone for 30 minutes after it's killed
- fights are drawn from Layer 1, bad luck included
- **real sleep**: the game's own recovery formula, which matches the logged sleeps exactly. Health comes back **once every 20 seconds**, not every
  4-second tick. At level 30 with 14 constitution that's about 27 health each time awake and 42 asleep; at level 60, 43 and 70. So health lost
  per kill costs a lot of time. Hungry or thirsty is slower. Falling asleep, waking and standing cost time too
- hunger and thirst, shop trips, trips to the trainer, recall, getting lost, being attacked while asleep
- death costs what it really costs: the XP, the walk back, the gear. Reckless plans are allowed: death is a price, not a ban

**Layer 3: the search.** It goes level by level and keeps the best few builds, not only the single best, because a train spent at level 8 still matters
at 60. At each level it decides:
- the train, about 1 a level plus 1 for every 7 practices. With wisdom 18 a thief gets 4 practices a level, so about 140 trains by level 91
- which skills to learn (a train each) and which to practise
- opener and what to do each round
- how far above or below to hunt, and which areas
- when to sleep, and when to run

**Left out on purpose:** quests (they wait on timers; Mistrock alone runs on a 5-day cycle) and languages (they cost practices and mostly serve quests).
A skill costs 1 train, confirmed by the user.

### When a level takes more than 20 minutes

In this order, stopping at the first that works, and writing down what was tried:

1. Hunt a different level range
2. Other areas, or a different order
3. Other tactics
4. Go back up to 10 levels and train differently
5. **Gear, cheapest first**: what mobs drop, then shops, then crafted. The report says exactly which piece at which level fixed it
6. Still not: say so, with the fastest time found and what is in the way

I expect 5 to happen, probably somewhere in the 30s or 40s, and 6 is likely above 50 (see the supply table in section 5). You'll get the real answer, not a rounded one.

### Keeping it honest

The sim is wrong in known ways, so it gets checked against live before its answers count:

| Known gap | Fix |
|---|---|
| Creatures fight without their skills and spells | Give casters and fighters what their class has; compare with the skills already seen in the logs |
| Creature damage is the default for the level | Right on average in the logged fights, off by up to half for a single kind (section 5): correct each kind from real hits as they come in |
| Creature level and health vary per spawn | Use the spread seen, not one number |
| The live server may differ from this code | Compare XP, sleep and hit rates; correct where they're off |

**The test:** predict fights we already have logged, without looking. Rounds and health lost within 20%, or the model gets fixed before
any search. Then again with every new live level: predicted minutes next to real minutes.

## 5. Order of work

Each step ends with something you can see, and a reason to stop if it's wrong.

| Step | Result | Good enough when |
|---|---|---|
| 1. **Data** | One table of creatures: level, health, class, where, how many, what they hit for. A list of holes | Every level 1-50 has a hunting ground on paper |
| 2. **Check the sim** | Predicted against logged fights | Within 20% |
| 3. **Day-in-the-life model** | One command: level, build, plan in; minutes out | Mud School matches Gulliver's real run |
| 4. **All Support** | Works alone, any character | A character with no goal stays alive and fed; tests for death, arrest, lost weapon |
| 5. **Thief 1-30** | Table, script, a chart of minutes per level | Every level 20 or less, or the reason why not |
| 6. **Live trial** | A real thief runs it; real times against predicted | Within 25% per level |
| 7. **Thief 31-60, then 61-91** | The same | The same. Needs the scouting in section 7 |
| 8. **Healer**, then **Bard** | The same, fighting their own way | The same |

Steps 1 to 4 don't depend on how the thief should fight. Step 4 is useful to all your characters on its own.

### Step 1 result: the creatures (`sim/scripts/creatures.py`)

993 kinds, 966 of them reachable, leaving out towns with law. How many levels' worth of kills respawn every 30 minutes:

| Your level | Up to 37 | 40 | 43-49 | 52 | 55 | 58-61 | 64-75 | 79-85 | 88 | 91 |
|---|---|---|---|---|---|---|---|---|---|---|
| Levels' worth | 2 or more | 1.2 | 0.8-0.9 | 0.6 | 0.2 | 0.4-0.6 | none known | 1.0-1.4, one area | 0.6 | 0.2 |

At 20 minutes a level it takes 0.7 to keep going without a break. So on what we know now, mobs run short from about 50. That may only mean that
nobody has analysed those areas.

### Step 2 result: the sim against live (`sim/scripts/check_live.py`)

28 of Gulliver's lone fights at levels 8 to 10, 9 kinds of creature:

| | Live | Sim | Off by |
|---|---|---|---|
| Rounds per fight | 8.8 | 10.2 | +17% |
| Damage dealt a round | 8.8 | 8.9 | +1% |
| Damage taken a round | 3.3 | 3.2 | -5% |

- The sword was set to 13 at level 8 and 10 at 9-10 to fit two creatures; the other seven are real predictions. The 13 is now explained: the short sword does 5 and
  Gulliver started with 8 past-life rewards of +1 damage. The 10 is probably the same sword worn down (damage drops with condition), not proven.
- Single kinds are off by more: the sludge worm really hits twice as hard as the sim's, the raven about a quarter softer.
- Only a fighter, only levels 8 to 10. A thief and higher levels are unproven until there are logs (section 7).
- Health and prowess of the analysed creatures follow the game's defaults for their level. From about 50 up, armor is lower than the default and some have far more health,
  so analysed creatures use their own numbers.

### Real minutes per level so far

Ganymede, in a party of 2 to 4, breaks cut out: 32 to 109 minutes a level from 9 to 30, about half of it fighting. That's the thing to beat.

### First look at a level 34 thief (`sim/scripts/ganymede34.py`)

Ganymede's level 34 export against average mobs, hide and backstab first. Minutes are fights plus getting the health back; "spare" is what's left
per kill for walking, looting and everything else if the level is to take 20 minutes. No walking is counted yet.

| Mob level | Hits | Flamberge | Spare | Short sword | Flamberge, dexterity 24 (now 20) | Spare |
|---|---|---|---|---|---|---|
| 32 | 53% | 10 min | 9 s | 43 min | 5 min | 15 s |
| 33 | 47% | 13 min | 8 s | 60 min | 6 min | 18 s |
| 34 | 41% | 19 min | 2 s | 94 min | 7 min | 19 s |
| 35 | 37% | 25 min | none | 132 min | 9 min | 19 s |
| 36 | 32% | 39 min | none | 173 min | 14 min | 12 s |

- Hunting 1 to 3 levels **below** beats hunting above, although each kill pays less.
- Dexterity does more than 20 extra prowess, through critical hits.
- For Ganymede the weapon matters a lot, because his prowess is low (48). A thief who trains dexterity early has about 97 at 34 and gets by with the
  newbie sword: see the first full run below.

### First full run, 1 to 91 (out of date, see the third run) (`sim/scripts/thief_fights.py`, then `sim/scripts/day.py`)

A new Elf thief with the account's past-life rewards. Real creatures, real map, 30-minute respawns, 20-second recovery, 2 runs each. Minutes per level:

| Level | Found swords, 1.2 s a step | Found swords, 2.4 s a step | Newbie sword, 1.2 s a step |
|---|---|---|---|
| 1-24 | under 20 | under 20 | under 20 |
| 25-33 | 20 or less | 10-22 | 11-43 |
| 34-41 | 19-46 | 26-61 | 21-54 |
| 42-50 | 34-84 | 41-82 | 40-85 |
| 51-54 | 55-93 | 62-94 | 73-104 |
| 55-90 | mostly over 120 or nothing to hunt | not checked past 65 | not checked past 65 |

- **Dexterity first, at once.** Each level gives permanent attack points by the dexterity he has then: 0 below 18, 1 at 18-21, 2 at 22-24, 3 from 25 up
  (`CoffeeLevels.getAttackBonusNextLevel`). The build reaches 25 around level 16. For Healer that attribute is wisdom, for Bard charisma.
- **From 34 on it's supply, not fighting.** Fights last 1 to 5 rounds; the time goes into walking and waiting for respawns.
- **Instances, very roughly:** with endless creatures of his own level and 12 s between them, levels 34 to 55 come out at 15 to 22 minutes. Not counted: entering, resetting,
  the creatures really found inside. Above 60 the few creatures we know are hard for him, so that isn't answered.
- Too optimistic in: attacks on the way, darkness, doors, movement points, creatures that wander off, other players. The build and tactics aren't searched yet.
- Check: Gulliver's real levels 1 to 6 took 1 to 6 minutes each, the model says 1 to 7.

### Second run, with the scrape of 2026-12-24 (out of date)

260 more kinds analysed (1,253 now), among them Northern Iceland 28-38, Kjeldoran Outpost 23-31 and Yggdrasil 35-42. Found swords, 1.2 s a step:
levels 1-33 at 20 minutes or less (32 went to 22 in one of two runs), 34-41 at 16-45, 42-54 at 33-92, 55 up still out of creatures.
Some levels came out slower with more creatures, which can't be right: the walker always takes the best next kill and wastes trips. It needs to plan by area.

**Real instance pace** (Ganymede's party of 3, levels 31-33, from the fight log): 21 to 65 s per kill all in, 26-28 in the last two runs. Outside fights and rest
that is 11 to 22 s per kill, resets included, where the estimate above used 12. With that, levels 34-55 alone in instances come out at roughly 15 to 30 minutes.

### Third run, 2026-12-24: armour on, all three classes (`sim/scripts/class_fights.py`, then `sim/scripts/day.py`)

**This replaces the tables above.** Until now the sim's characters wore nothing, which made wounds, rest and deaths look far worse than they are.
Armour now follows the user's own characters: 2.5 points a level in what drops (Gallows 32 at 10, Ganymede 77 at 33), 6 a level crafted (Ganymede
168 at 26). "Crafted" is a two-hander with damage 4 + 2 x (level - 3), like the flamberge. The walker now looks 5 kills ahead, and a thief is charged
6 seconds a kill for hiding and waiting. 1.2 s a step, **one run each**, so a single level can be off by several minutes.

| Level | Thief, drops | Thief, crafted | Bard, drops | Bard, crafted | Healer, drops | Healer, crafted |
|---|---|---|---|---|---|---|
| 1-10 | 2-7 | 1-7 | 0-4 | 0-4 | 1-14 | 1-9 |
| 11-20 | 5-12 | 4-9 | 2-23 | 2-14 | 11-30 | 8-16 |
| 21-30 | 6-16 | 6-14 | 17-38 | 15-27 | 19-57 | 11-37 |
| 31-37 | 12-22 | 10-21 | 27-46 | 20-37 | 37-94 | 24-44 |
| 38-45 | 20-37 | 18-37 | 39-63 | 33-50 | 52-107 | 38-58 |
| 46-54 | 33-99 | 29-63 | 61-114 | 45-101 | 83-123 | 56-118 |
| 1-54 in all | 17.9 h | 15.1 h | 30.1 h | 23.8 h | 44.0 h | 29.0 h |
| Deaths, 1-90 | 0 | 0 | 1 | 2 | 12 | 0 |

- **20 minutes holds** for the thief up to 37 (34 takes 21), with a crafted weapon. For the bard to 21 and the healer to 22, crafted too.
- **55 and up is still unanswered**: of levels 61 to 79 only 8 kinds of creature are known. Where there are
  some, the crafted thief takes 14-36 minutes again (78-86).
- **Why the thief is so fast.** Backstab multiplies the whole hit by level / 6 + 2 (10 times at level 49), and it usually kills outright from about level 16. So the biggest two-hander wins,
  and from 38 on only walking is left (level 50: 27 of 40 minutes). Live agrees as far as it goes: Ganymede's one-hit kills went from about 1% of fights at 28-30 to 21% at 31 and 37% at 33.
  Backstab needs a blade: no hammer, mace, flail or staff.
- The best opener is hide, wait a round, stab: Sneak Attack only counts from the next tick.
- **The bard's early levels are exploring**: first visit to an area, then 50% and 90% of it (`Bard.visitationBonusMessage`). Seen live on 2026-12-24: "You have discovered 'Plains', you gain 16 experience." for Ghast, and 86 for Dying Forest (average levels 6 and 32); the formula is 100 x average level / own level, 250 at most. Ghast was in fact level 37, and both are then exactly what the formula gives (16 and 86). The awards for 50% and 90% haven't been seen yet.
  Songs: Armor from 5, Clumsiness from 24.

**Trains: the class's main attribute to its maximum first, then strength 18, then constitution** (`sim/scripts/train_orders.py`, seconds a kill at level 34, sleep included):

| | Everything to 18 (what `cm stats` did) | Main attribute to the top first |
|---|---|---|
| Thief, dexterity 26 | 120 | 7 |
| Bard, charisma 25 | 199 | 93-99 |
| Healer, wisdom 23 | 371 | 203 |

Midgaard's masters may not go that high (not known). The two guildmasters in Elvenhame do: dexterity 50, the rest 25, 35 rooms from the temple.

**Ganymede as he is** (level 34, dexterity 20), a level 34 creature: short sword 114 s a kill, flamberge 13 s, flamberge and dexterity 22 9 s, dexterity 26 3 s.

**Tried and dropped:**
- Followers (befriend, Song of Friendship; `sim/scripts/followers.py`). Experience goes by level squared, so a follower at 60% of your level is free, but too weak to
  speed anything up, and it dies. One at your own level costs a third and doesn't make up for it. Slightly better only at level 10.
- Poisoned blades: the early ones do a few points a tick, the good ones need elf or troll blood.
- Charisma or wisdom to 22 and then dexterity to 22, for bard and healer: no better. Neither is an Elf bard.

### Fourth look, 2026-12-24: how sure, and the wide search (`sure.py`, `floor.py`, `search.py`, `levers.py` in sim/scripts)

**How sure is "20 minutes to 37"?** Not very. Repeated with other dice, 33 is the last level that holds every time; 34 makes it in 71% of runs (crafted) or 33% (found). With closed exits,
2.4 s a step and a third of the kinds never hunted, levels from 34 on nearly always miss.

**Reach is what a build can change** (`floor.py`): a thief who one-stabs everything up to N levels above him first goes over 20 minutes at 37 (N=2), 41 (N=6), 47 (N=12). But melee damage falls with the
square of the gap (`FORMULA_DAMAGEMELEEFUDGE`: -30% at 6, nothing from 11), so in the engine he wins safely to 3-5 above, 6 is a coin flip and 8 hopeless, with any opener tried (stab, sap and stab, trip, dirt).
A lone kill pays 100 x (1 + gap / 6) well beyond 6 levels (capped at 36), not checked live. Strength is added after backstab's multiplier, so it does little for the stab.

**Training** (`search.py found 4 34`, 13 minutes, 5-35 builds a stage, each level walked in a fresh world): dexterity to 21 by 7, a little strength, dexterity 24 by 19, constitution 18 by 25,
then strength and wisdom. Starting with constitution cost 5 minutes by 16, with wisdom 4 by 10, strength 3 by 13, and none caught up. From 25 on the order hardly matters (92-93 minutes in all for the last seven).
Not in it: Dirty Fighting (class level 19 + 5N, wisdom 12 + N, a train a rank), levels above 34.

**Low-level decisions** (`levers.py found 3 25 48`, 3 runs): last level before the first one over 20 minutes

| | As before | With things going wrong |
|---|---|---|
| As it was | 33 | 25 |
| Opener 3 s instead of 6 | 37 | 25 |
| Looting 2 s instead of 4 | 34 | 25 |
| 0.5 s a step instead of 1.2 (0.8 instead of 1.9 with things going wrong) | 39 | 33 |
| All three | 39 | 36 |

Out of a fight a skill takes 0.4 s and a step 0.8 s divided by his actions a round (`DEFABLETIME`, `DEFCMDTIME`); the 1 s a step in the logs is cm waiting for each room. `run` takes a quarter for twice the movement points.
From 40 on none of it is enough: creatures run short.
**A trap in the sim:** a lost limb isn't put back by the reset between fights, and he then loses every fight after it. The scripts build a new character after any loss.

### Fifth look, 2026-12-24 evening: Scarred Highlands and the Crypts, and faster steps

The user analysed Scarred Highlands (46-58, about 157 creatures in reach), Lich Tower (48-56) and the Crypts of Castle Azgul (61-70, across the turtle shell at Lily Pad Pond: rides are now in `creatures.py`
and `day.py`, their wait isn't counted). Creatures to hunt are now known up to about 72. Found gear, 3 runs, minutes a level (`OUT=_new class_fights.py Thief found`, `levers.py found_new 3 40 72`):

| Level | 40 | 41 | 42 | 43 | 44 | 45 | 46 | 47 | 48 | 49 | 50 | 51 | 52 | 53 | 54 | 55 | 56 | 58 | 60 | 62 | 64 | 65 | 66 | 68 | 70 | 72 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Quick steps, opener and looting | 16 | 27 | 22 | 25 | 32 | 22 | 32 | 34 | 10 | 22 | 17 | 14 | 21 | 24 | 18 | 26 | 34 | 29 | 22 | 33 | 44 | 72 | 15 | 44 | 61 | 89 |
| Same, with things going wrong | 33 | 38 | 35 | 49 | 60 | 67 | 89 | 105 | 34 | 50 | 50 | 27 | 32 | 34 | 33 | 40 | 59 | 52 | 60 | 93 | 120 | 120 | 33 | 34 | 62 | 93 |

Not The Descent to Hell (43-50): behind a story quest, says the user. Before, 48 took 33 minutes, 54 took 99, and from 55 on there was next to nothing to hunt. Thinnest now: 41-47 and 62-75. The orcs (50) and rangers (58) of the Highlands attack first.

**Faster steps are in cm** (`engine/brain.lua` soon, `party/party.lua`): it slept until its next half-second heartbeat after each arrival, and with a tenth of a second of delay missed one every time, so a step took 1 s, as in the logs.
Now 0.4 s on a trip and 0.55 s roaming in the test. The game's own limit is 0.8 s divided by the character's speed. Sending several steps at once would gain nothing over that.

### All Support, first version (cmhelper `features/support.lua`)

Arrest (sits down, waits, jail too), disarmed (picks the weapon up and wields it), dead (gets everything out of the body in the Common Morgue, wears it, recalls,
goes on levelling somewhere else; a second death within the hour stops it). Tested offline only. Cm had never noticed a death live: it waited for "You are DEAD" where the game says
"YOU ARE DEAD". `cm levels` now records the real minutes per level, so the sim can be checked.

## 6. Decided

1. **A new Elf thief**, no remort bonuses of his own. But every new character on this account is handed the account's past-life rewards at creation
   (Gulliver got +8 damage, +20 health, +35 mana), so the sim's thief gets those too.
2. **Thief all the way**, no class switching: this is for a 91 remort.
3. **Wearing what mobs drop isn't gearing up.** It buys and crafts nothing until a level fails.
4. **No instances.** They don't exist for the sim. Some levels may miss 20 minutes because of that, and that's fine: the result is a best estimate, and it shows
   whether managing instances is worth the trouble.
5. **Deaths are allowed, about one.** The sim may try reckless ideas; the XP loss counts against them.

## 7. What you can give me

Most useful first.

1. **Creatures from 50 to 80.** Walk Gargos through these with Analyze Mark running. Each has 45 or more creatures and we've analysed few or none:

   | Levels | Areas |
   |---|---|
   | 45-60 | The Dungeon, Prairie Groves of Orthindar, The Abyss, Dragons Den |
   | 55-65 | Freeport, Freeport Coast, Nightmist Castle, Tur Tlorrgra |
   | 61-70 | Crypts Of Castle Azgul |
   | 74-86 | The Summoning Tower Apex, Quest for the Holy Grail, Arcadia |

   A few areas per range is enough. Skip any that aren't safe to walk through.
2. **A thief fighting alone**, any level, half an hour with cm running. Almost every logged fight is a party or Gargos killing things in one hit;
   the only lone run is Gulliver's, and that's a fighter.
3. ~~One sleep, start to finish~~: not needed any more, the logs already prove the formula.
4. ~~From a trainer in the game~~: done. The trainer's list in the logs matches the code: attributes 1 train, 2 from 18 up; 10 hit points, 20 mana or 20 movement
   for 1; `train gain` turns 7 practices into 1 train, and 1 train buys 5 practices. A thief gets (wisdom/6)+1 practices and 1 train a level, starting with 5 and 3.
5. ~~A fresh export of Ganymede~~: done, level 34.

6. **Done: a bard walking into an area for the first time** does get experience for discovering it (Plains 16 and Dying Forest 86 at level 37, as the formula says). Still to see: the awards for half and nearly all of an area.
7. **Walks closest to what's missing**, already on the map, no creatures analysed: Sengalion Students (67-75, about 50 steps), Wonderland (34-45), Crypts of Castle Azgul (61-70). Not Zoo of Death (35-55): the user reports everything there is aggressive (2026-12-24), which costs a solo thief hide and backstab (neither works in a fight), so leave it out of the solo routes. Not The Maelstrom (41-50) either: a swimming and boat quest of waiting for the right moment (the user, 2026-12-24).

`cm levels` records how long each level really takes, for every character that runs cm.

## Sixth look: creatures with skills (2026-12-24)

Until now the creatures only swung. Now a target can know skills and use them (`abilities`, `charClass`, `armed` in a target; `foeAI` lets it use them; `SIMARENA=Plains sh sim.sh` because nobody can kick dirt in a stone room). `SKILLS=seen|class|all python3 sim/scripts/class_fights.py Thief found`: what each was seen using; that and what its class teaches by itself; or every creature trips, disarms, kicks dirt, kicks and bashes too. A disarmed fighter picks his weapon up again (`rearm`), as cm does. Checked against the logs: Moria's orcs kick in about half the fights and disarm in 0.4 (seen live 10 and 6 in 27 or so).

- Hardly a difference for the thief (found weapon, 6 runs): hours to 40 7.3 without, 7.3 with class skills, 7.5 with everything; first level over 20 minutes 34, 35, 34. With things going wrong 10.3, 10.4, 10.4, from 25 on. The stab ends most fights in 1-3 rounds, and he already leaves the long ones alone.
- What does matter is casters far up: the huge beholder (50, UnderDark) casts Disintegrate.
- Fixed on the way: the script kept a character that something was still on after a fight (only a loss gave a fresh one), so a whole row of creatures came out as unbeatable.
- Still not in: skills nobody has seen from creatures without a class, packs that join in, being attacked first.

## Seventh look: creatures that attack together (2026-12-24)

`packs.py` fights every room we know whole: 278 rooms where something attacks on sight, 92 of them with two or more, 82 different groups; with friends of one race helping each other, 951 rooms.
`packs_day.py` then puts them on the map of the day model.

- **Deadly at low level, no matter above 20.** Thief against Moria: 3 kobolds and an orc 33-37% at 6, 100% at 8; 3 orcs and 2 kobolds 0% at 6, 10-20% at 8, 100% at 10.
- **Walking round them costs nothing**: 7.2 hours to level 40 and no deaths, as without packs. Judging each creature by itself: 7.3 hours and about one death every other run, in one run
  three (the lanky man, Coliseum of Midgaard, 9-11). If same-race friends always help: 7.9 hours, no deaths. The first level over 20 minutes stays 34-35.
- So the rule for the script: **judge a room, not a creature**, and don't enter one whose whole company he'd lose to.
- Safe one by one, not together: hobgoblin soldiers in Gnome Village and wolves in Haon Dor (1-4), orcs and kobolds in Moria, the stone gargoyles in Wyvern's Tower,
  2 lamia in Thalos and the shadow ravens at Lily Pad Pond (7), the disembodied hands in High Tower (10-12).
- Not in: slow steps, blocked exits and movement points together with packs (`ROUGH=1`, not run); creatures that come running from the next room.

## Eighth look: the Healer (2026-12-25)

Tactic and reasons: `sim/EVALUATION.md`. Days on the real map with creatures' skills on, 4 runs each, to level 43:

| | Hours to 43 | Middle run over 20 minutes at | Deaths in 4 runs |
|---|---|---|---|
| Nothing crafted | 21.8 | 14, 16, 17, 19 and up | 1 |
| Great maul, armour from drops | 14.2 | 22, 23, 25 and up (30: exactly 20) | 2 |
| Great maul, crafted armour, rooms that attack included | 13.9 | 22, 23, 25 and up | 0 |

Minutes with the maul: 21-24 at 22-27, 30-40 at 28-39 (21 at 30), 40-55 at 40-42. He is safe there but slow: his damage stops growing, and few creatures we know pay well.
What's left out: the time to craft, the walk to get the maul, darkness. Nothing of it has been tried live.
`class_fights.py`: weapon `made` = the real numbers of `cm craft` (the old `crafted` was far too weak below 25). `packs.py` and `day.py` know his rules and his mana.
The Thief's own days were not run again with `made`.

## Ninth look: the team's real levels 37-61 in instance copies, and what beats them (2026-12-26)

From the scrape of 2026-12-26 17:53 (`level_times`, 3,946 fights in 200 copies). Scripts: `bonus_days.py` (who had +50% when), `solo_copy.py` (sim), `copy_minutes.py` (minutes a level).

**Real minutes a level**: 51-68 at 37-47 (40 took 278, mostly waiting), 73-118 at 48-52, 63 at 53, 73-119 at 54-60. Per kill: 9-15 s fighting, 11 s to the next creature, 5 s for changing copies (68 s each, about 20 kills a copy).
Fights got long at 47-51 (up to 10 rounds) and dropped to 2 within an hour at 22:00 on Dec 25; the cause isn't in the data (a new sword or the lycanthropy cure, probably).

**What a kill pays, live** (at your own level, all shares together): alone 94 (Gulliver, 8-10 only), two 105, three 112, four 129. So each of four gets about a third of a lone kill. 5,000 a level then
needs about 200 kills for four, 53-80 for one: a team can't make 20 minutes, it would need a kill every 6-8 s.

**Whoever steps in first sets the levels of a copy**: from 5 below to his own level (`StdAutoGenInstance.okMessage`, LEVEL_RANGE), confirmed live: always Ganymede's level, also with Ghast one above.
A follower may do it too (it only has to be grouped with a player): a mage's summoned creature is 65 for a mage of 60-64. That part is from the code only.

**+50% experience for one base class, one mud month at a time** (`resources/awards.txt`), confirmed live: thieves Dec 19 and Dec 25 06:30 to 26 00:30, bards Dec 20 to 21 02:00, clerics Dec 21. Months 1 Fighter, 2 Mage, 3 Thief,
4 Druid, 5 Bard, 6 Cleric, 7 Commoner, 8 months to a year. One lasts 18-20 real hours, so each comes round in 6-7 days. Next thief month: about the evening of Dec 31.

**Alone in a copy** (sim, best crafted two-hander): the thief kills his own level in 1-3 rounds and loses 1-2% from 37 to 90; 3 above still works, 4 above doesn't. Bard and Healer need 16-30 rounds at even level: no good alone.

Lone thief, minutes a level (in brackets: in the thieves' month):

| Level | Makes the copy himself | Copy made by someone 2 above | That, and 12 s between kills instead of 16 |
|---|---|---|---|
| 37 | 19 (13) | 14 (9) | 10 (7) |
| 46 | 24 (16) | 19 (13) | 15 (10) |
| 55 | 27 (18) | 21 (14) | 17 (11) |
| 61 | 29 (20) | 25 (17) | 21 (14) |
| 70 | 32 (22) | 29 (19) | 25 (17) |
| 80 | 38 (25) | 35 (23) | 31 (21) |
| 90 | 39 (26) | 38 (25) | 34 (23) |

Not counted: supply trips, bad copies in a row, dark, deaths. The sim's thief trained dexterity first; Ganymede didn't. Nobody has done it live.

## Tenth look: which four level together (2026-12-26)

- Bard bonuses stack (`CoffeeLevels.adjustedExperience` asks every group member's class; `Bard.bardAdjustExperienceGain`): each Bard/Minstrel/Dancer/Jester/Charlatan gives every other member x1.1 and himself +20% (+17% Jester, Charlatan) per other player in the room. The live logs match for one bard: he gets 1.45x the thief's XP at the same level with four, 1.27x with three. Two bards are code only.
- A second Back Stab from hiding at the same moment shortens what is left of a fight by about a third. The healer is hardly used, even against three creatures at once (sim).
- Minutes a level for all four, from `sim/scripts/mixes.py` (fight lengths) and `mix_levels.py` (XP), scaled so the present team is its live 92: Thief+Healer+Enchanter+Druid 116, Thief+Bard+Healer+Enchanter 92, 2 Thieves+Bard+Healer (or Enchanter, Fighter) 80-82, 2 Thieves+2 Bards 73.
- Past Life rewards count per account and per class: the first life of 90 levels pays the 30, 60 and 90 rewards, the second +1 to a stat and +1 to its maximum. The account has one 90-level life of Druid, Trapper and Evoker.

## Eleventh look: two 91 lives of every class (2026-12-26)

- 47 classes carry the rewards, so 94 lives. Commoner types (Artisan, Scholar, Sailor, Gaoler) level by other means than kills (Scholar gets no combat XP).
- The count is per account (`possiblyBumpAccountAchievement`): two characters of one class remorting fill both steps, no need for one after the other. A character is handed the account's rewards only when he is created or remorts (`Remort.java`, `CharCreation.java`), never later.
- `sim/scripts/rounds.py`: a backstabber in a weak team shortens fights far more than every reward of every family together (level 60, rounds: 4 mages 4.3, with all rewards 2.7, thief + 3 weak 0.9 without any). So the strong classes are spread out as carriers, one a team, and pairs of one weak class fill the rest. Druid types (plain swings) are the slowest and belong next to a backstabber. Everybody only swings in these runs: no spells.

## Twelfth look: together or apart, with and without copies (2026-12-28)

Scrape of 2026-12-28 01:25: 1,657 kinds analysed (Valley of the Titans, Mount Doom, White Lotus, Westland, Animaland new) and Ganymede's team live from 37 to 81. Scripts: `apart.py` (fights), `apart_days.py`
(one to four lone characters, or a team, in one world), `apart_sum.py` (the answer). Everybody has crafted armour and the best two-hander `cm craft` makes; creatures have their class's skills.
No flying, no swimming, no unpicked doors (thief and team pick). Three cases: good (the sim's fights), live (fights twice as long, the default), rough (live, and 2 s a step).

**The model against the live team in copies** (minutes a level, good-live case, then real): 40: 61-64, 62. 46: 70-74, 73. 52: 71-76, 74. 64: 77-89, 72. 70: 82-99, 80. 76: 82-98, 82. 82: 88-111, 96.
Below 40 the real team was slower (28: 44-47, 80): short sword, dexterity trained late. The map has no such check above level 11; Gulliver alone at 6-11 took about twice what the model says (newbie sword).

**Hours from 1 to 91** (good / live / rough):

| | Without copies | Whichever is quicker |
|---|---|---|
| Four together | 76 / 82 / 92 | 69 / 73 / 78 |
| Thief alone | 35 / 40 / 44 | 32 / 38 / 41 |
| Fighter alone | 55 / 76 / - | |
| Mage alone (summoned monster) | 106 / 130 / 142 | 82 / 109 / 113 |
| Bard alone | 86 / 137 / 152 | 81 / 138 / 148 |
| Healer alone | 102 / 143 / 150 | 95 / 144 / 149 |

- Apart is as quick as together for thief, fighter, bard and healer to about 20 (bard thanks to first visits), for the fighter to about 40, for the thief all the way. The mage never. For all four to finish, splitting up saves nothing.
- **The map beats copies to about 54, for the team too** (22: 25 against 65 live, 40: 41 against 62, 52: 56 against 74): a copy holds creatures from 5 below to his own level, which pay 58% of an even kill on average; on the
  map he picks 0-3 above. From 55 it's even; copies win where the map runs thin (61-65, 71-77, 86-90).
- Four lone characters in one world hardly get in each other's way (thief 39 h with or without the others).

**The lone thief's route** (map minutes, live case, average a level; copies in the good-live case):

| Levels | Where | Map | Copies |
|---|---|---|---|
| 1-10 | Sehaire, Gnome Village, Hatchling Cove, Coliseum of Midgaard | 6 | 6 |
| 11-20 | Elemental Canyon, then UnderDark and Catacombs | 7-8 | 9-12 |
| 21-30 | UnderDark, Castle of Giants, Coven | 9-10 | 14-17 |
| 31-40 | Dying Forest, Yggdrasil, King`s Castle, Shallow Grave | 16-18 | 19-23 |
| 41-50 | King`s Castle, UnderDark, Mount Doom | 21-31 | 25-29 |
| 51-60 | Scarred Highlands, then the Crypts | 31-34 | 29-38 |
| 61-65 | Crypts Of Castle Azgul (thin) | 49 | 34-44 |
| 66-75 | Crypts, Aris, Aelian Spire | 31-42 | 39-61 |
| 76-85 | Tower of the Phoenix | 37-40 | 42-61 |
| 86-90 | Tower of the Phoenix, runs out | 77 | 45-66 |

20 minutes holds to 36, median. Never more than 3 above him (4 above loses one fight in five or more); never Father Russe in Aris.
Left out: darkness, movement points, other players, supplies, creatures wandering off. Druid not judged: his only tactic in the sim is plain swings.

## Thirteenth look: spells made permanent, over a whole life (2026-12-28)

**Corrected twice, 2026-12-29.** `MUDFight.tickCombat` (since 2025-07-28) loses swings: swings a round = (speed + leftover) / 2, rounded up, where the leftover is the fraction of an action still there. At exactly speed 2 with no leftover that is one swing. The live server very likely has this too: it has Embellishing (2025-07-31) and Resist Polymorph (2025-10-25), both newer. But typed commands such as `kill` cost 0.2 of an action, and the leftover stays for the whole fight: on a real server a hasted level 1 (speed 2) swung twice every round after `kill` alone, and once every round when four more such commands came first. The sims set actions to 0 before every fight, so they always had the bad case. That is why the live log (2026-12-12) shows two swings at speed 2, not a fixed loop as first written here.

Again with the original combat loop and a random leftover of 0 to 0.8 for the hero (SimParty.freezeAll, in a private copy only: **the repo's sims still start at 0**); 50 kinds, 14 fights each, `sim/scripts/perm_like.py`, runs _s; time 1-91 alone:

| | Haste | Frenzy (+370) | Stoneskin |
|---|---|---|---|
| Druid | -36% | -11% | -3% |
| Healer | -20% | -19% | -1% |
| Fighter | -18% | -18% | -5% |
| Thief | -6% | -9% | -2% |
| Bard | 0% (-23% to 13, then little) | -18% | -4% |

The mage was not run. The old table:

Permanent spells survive a remort (the user, live). Each class alone, 14 levels from 1 to 88, 60 kinds of real creature each, fights twice as long and hurtful as the sim's: `sim/scripts/perm_runs.sh`, `perm_sum.py`, `perm_exact.py`. Time from 1 to 91, against the same character without:

| | Stoneskin (exact*) | Haste | Frenzy, cast at 91 (+370 health) | all three |
|---|---|---|---|---|
| Thief | -2% | +7% (noise) | -17% | -11% |
| Fighter | -6% | +2% (-10 to -17% at 10-58) | -14% | -25% |
| Healer | -1% | -21% | -11% | -41% |
| Bard | -3% | -19% | -11% | -41% |
| Druid | -4% | -1% | -12% | -17% |

*the same fights with every wound a quarter smaller; measured the slow way it drowns in noise (about 5 points on 1-91). Stoneskin takes 18-26% off the damage at every level, for every class; little of the time goes on sleeping wounds off (2-35%), so little time is saved. Live, the four in copies: whoever is hurt most keeps 91-97% of their health on average, under half in fewer than 1% of fights. Frenzy's bonus is a fifth of the maximum health at the moment it was cast and stays that for good, also after a reload; it costs 30 armor. Haste + Frenzy at 88 has a third of the creatures missing (a hung sim). The mage was not run: a summoned monster takes the hits.

Remorted for real in the sim (`cast` and `remort` in SimWorld.applyOp): an Enchanter casts the spell and Permanency by hand on a level 91, who remorts: base health 1993 -> 20, but Frenzy's +399 stays (419 at level 1), and so do Hungerless, Thirstless, Water Breathing, Haste and Stoneskin, also after a save and load. **Cast from a wand (then Permanency) they are all gone after the remort**: the spell is marked automatic and Remort.java deletes those; if he was read back from the database before the remort it stays.

Repeated on a real server (own database, telnet players, the game's own remort, the process stopped and started again for each reboot):

| Cast by hand by an Enchanter 91 | after a reboot | after the remort | after another reboot |
|---|---|---|---|
| on a Healer: Hungerless, Thirstless, Water Breathing, Haste, Stoneskin, Frenzy | all there | all there, Fighter 1 with 423 hp | the same |
| on himself: those and Light | all there, but Frenzy's health bonus gone (1955 -> 1629) | all there, without the bonus (20 hp) | the same |
| on himself: Frenzy, remort with no reboot in between | - | Fighter 1 with 348 hp | the same |

Why: a player's known spell and a permanent effect of the same spell share one CMCHAB row, with the known spell's text (MOBloader), so an effect that keeps a number in its text loses it at the next load. Of these only Frenzy does. It hits anybody who knows Frenzy, or learns it later: every Mage class at 13, an Enchanter by himself. It can't be cast again over the permanent one. A connection lost in the middle of the remort's questions left the character safely at 91. If the buff fizzles, Permanency takes an older spell of the caster's instead.

An earlier note said Stoneskin does "nothing measurable": that was level 85, four together, only.

## Fourteenth look: the next four, Thief + Healer + Enchanter + Druid (2026-12-29)

Scripts: `team.py` (one light tactic at a time), `apart.py` with NEXT=bolt [PERMS=1] OUT=_THED, `apart_days.py` with OUT and BARD=0, `team_plan.py` (the hours). Fights with the original combat loop and a random leftover action (private sim copy).

- From about 60 on hardly any swing hits (at 88: thief 12-25%, healer 4-12%, druid 3-20%; creature defence 561 against prowess 150-260). What can't miss decides: the stab and spells. **Enchanter casting Lightning every round: rounds at 60 4.4 -> 1.8, 75 6.5 -> 2.5, 88 10.9 -> 3.2**, for 16-30 mana a fight. Live, Gamble's mana was 98-100% in every fight from 52 to 81.
- Not worth it on top (30 trials x 6 creatures, levels 30-88): Slow, Giant Strength, Haste cast by the Enchanter, Barkskin, insects, earthquake, shapeshift, Holy Word set. Summoned monster: shorter fights, but 10-20% of the experience; elemental the same without the shorter fights.
- 1-91 in hours, map to 55 then copies: swings 91, Lightning 83, and permanents 76; copies only 99 / 92 / 87. Today's team 73 swinging, 70 with Lightning. Copies scaled by 0.73 to the live times at 45-80.
- cmhelper: role "mage" in `party/roles.lua` (strongest single-target attack spell known), and an automatic role now follows a remort.
- The plan for the user: `sim/REMORT-PLAN.md`.

## The universal evaluation

`sim/EVALUATION.md`: a checklist of situations, one command that runs them for any class, first results for Thief, Healer, Bard and Mage. A new class or tactic goes through that first, then
through the day model.
