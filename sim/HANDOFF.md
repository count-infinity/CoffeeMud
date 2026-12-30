# Handoff: game-mechanics manuals and simulations

For an LLM starting a new session on this. Read `CLAUDE.md` first: it covers the
CoffeeMud codebase, the build, and the combat simulator's design in detail. This
file adds what CLAUDE.md doesn't: the user, their characters, their data, and how
the sim has been used so far.

## The user and what they want

- They play on **coffeemud.net** (the live server). This repo, `/home/evennia/fork-cm/CoffeeMud`,
  is their fork of the engine, used as the source of truth for game rules.
- Main character **Gargos**: Elf, Thief 30 / Assassin 61 (level 91). Current levelling
  party, levels 9-11: **Ganymede** (Elf Thief 9, the leader), **Ghast** (Half-Elf Bard 11),
  **Gallows** (Githyanki Cleric 1 / Healer 9, alignment +9941, must stay good).
- This window's work: **"The Missing Manual"**, pages explaining a skill with the real
  numbers from the code (cost, formulas, what modifies it, how it scales with level and
  against higher-level mobs), plus **simulations and graphs** that answer "which is
  better" questions.
- The existing manual page: "The Missing Manual: Hide",
  https://claude.ai/artifact/HrramWFfKdZncDb7XM9kak (a Claude Doc). Match its depth:
  basics and cost first, then mechanics with formulas, expertises, edge cases, each
  claim tied to a file and method.
- Style they like: plain words, hard numbers, the file/method behind each claim,
  recommendations stated outright.

## Rules for working here

- Answer mechanics from the code (`com/planet_ink/coffee_mud/...`), not from memory.
  Server settings that change formulas are in `coffeemud.ini` (e.g. `FORMULA_PROFGAIN`,
  `EXPRATE=6`). coffeemud.net may have tweaks this fork doesn't; say so when it matters.
- **`data/*.cmare` hold the account password and email.** Never print, quote or commit
  those fields (`<PASS>`, `<EMAL>`). `/data/` and `/sim/characters/` are in
  `.git/info/exclude`.
- Keep upstream files untouched (new files only). Never `git add` `.class` files.
  Commit only when asked; end commit messages with the Co-Authored-By line the session gives.

## Data on disk

- `data/Ganymede.cmare`, `data/Ghast.cmare`, `data/Gallows.cmare`: in-game exports of the party.
- `data/coffeemud_scrape.db`: SQLite from the user's Mudlet helper. **Read-only** (open
  `file:...?mode=ro`). Useful tables: `mob_analyses` (Analyze Mark score sheets: level, race,
  class, max_hp, armor "defended (15)", prowess "Able Novice (13)", stats "Str 12/18, ...";
  damage is empty), `mob_exams`, `mob_sightings` (where mobs live), `rooms`/`exits` (map),
  `area_visits`/`area_totals`, `kills`, `fights` (solo, Gargos), `skill_gains`.
- `data/logs/*.txt`: Mudlet logs, mostly Gargos; good for real message wording.
- The Mudlet helper (`cmhelper`) is a separate repo: `/home/evennia/fork-cm/mudlet/cmhelper`.
  Not this window's job, but its tactics rules use the same `condition : command` grammar as the sim.

## The simulator, in practice

Design and gotchas are in CLAUDE.md ("Combat simulator"). Working notes:

- Start: `sh sim.sh` from the repo root (about 15 s; Java 9+). It serves
  `http://127.0.0.1:8765/` (pages in `sim/ui/`). Run it in the background.
- API: JSON over HTTP; **every request needs header `X-Sim: 1`** (POST also
  `Content-Type: application/json`). Errors come back as `{"error": ...}`.
  - `POST /api/load {"path":"data/Ghast.cmare"}` → `ids` (`c1`, `c2`, ...)
  - `GET /api/char?id=c1` → sheet, items (by index), abilities, effects, stats
  - `POST /api/op {"id":..., "ops":[...]}`, ops by name: `wear {i, slot}` (slot "" removes),
    `addItem {kind weapon|armor, name, level, slot}` then `wear {last:true, slot}`,
    `item {i, material, level, armor, damage, ...}`, `addAbility {id}`, `prof {id, value}`,
    `delAbility`, `addEffect {id, text, prof}` (permanent and casterless, like Permanency's result)/`delEffect {id}`, `stat`, `classLevel`, ...
  - `POST /api/party {party:[{id, plan, rules|rotation|opener}], target:{...}, foes, trials, maxRounds, lossWhen:"any"}`.
    `plan`: `attack` | `rules` | `rotation` | `ai`. `rules` may be a list of lines or one
    string with newlines: `lowest < 45 : pray "cure serious wounds" $lowest`,
    `self missing Armor : sing armor`, `foe missing X : ...`, `once : ...`, conditions joined with `&`.
    Results: `winPct`, `anyDeathPct`, `meanWinRounds`, `takenPerRound`, and per member
    `manaPerFight`, `xpPerFight`, `uses`, `rules` (how often each fired), plus `sampleLog`.
  - Targets: `{"kind":"generic", level, race}` or `{"kind":"observed", level, race, hp,
    defence, prowess, stats:{STRENGTH:..}}`. Observed matches an Analyze Mark score sheet's
    numbers (the number in brackets after armor/prowess). Race IDs have no spaces (`GiantRat`).
  - `/api/fight` is one-on-one; `/api/sample` samples one action thousands of times.
  - `POST /api/script {chars:[ids], steps:[...]}` (`SimScript`) runs real in-game commands in the arena with each character on a
    non-fake session (so Permanency, which refuses monsters, works): `{who, cmd}` (`$word` = magic word of a carried wand),
    `{who, give:"GenWand", name, level}`, `{who, xp}` (-1 = just short of the next level: a level-91 sim character has 0 XP,
    and Enchant Wand's XP cost then drops him dozens of levels), `{who, rest:true}`, `{spawn:targetSpec}` (a foe), `{tick:n}` (everyone in the arena, pets too); `$pet` = first follower;
    `{who, craft:"ScrimShaw", recipe:"reinforced body armor", material:"bone", enchant}` (any crafting skill's own
    `craftItem`, recipe name without the %). After each step: what each
    character heard, and their spell effects (caster, permanent), memorized spells, wands, carried armor/weapons (stats as base and
    current, props), armor, mana, XP, plus a `room` list (hp, whom each fights, range,
    leader, autoassist). Pets and spawned foes are destroyed at the end; nothing else is rewound.
- Scripts (run from the repo root):
  - `sim/scripts/simparty.py setup` loads and equips the party. It wields Ganymede's long slim dagger
    and gives Ghast cloth stand-ins (his real gear is on a corpse), with his Amputation removed.
  - `sim/scripts/mob_sweep.py` fights every analyzed mob of levels 5-14 from the scrape DB with
    the recommended tactics. Env `LIMIT=n` for a quick run, `OUT=` for the JSON (default
    `sim/data/mobs_party.json`).
  - `sim/scripts/thief_sweep.py` runs a lone level 10 thief (Ganymede one level on) through one-stat-at-a-time sweeps, skill
    proficiencies, random builds and every analyzed mob of levels 6-14. `PORTS=8771,8772` spreads it over several sims
    (start extras with `sh sim.sh 8771 "DBSERVICE=jdbc:fakedb:<own dir>" "LOGNAME=<own log>"`, with `fakedb.schema` copied into the dir).
  - `sim/scripts/thief_model.js` is the engine's melee arithmetic with no dice (win chance, cost of a kill); `thief_check.js`
    compares it with the sweep. Use the model for grids, the sim to check it. `thief_data.py` makes the stats page's files.
- `/api/fight` openers take a `wait` line: one tick before the fight. Sneak Attack only switches on at a tick while hidden, so
  use `["wait", "backstab $t"]` with `setup.attackerEffects: ["Thief_Hide"]`.
- Before drawing conclusions, read the `sampleLog` once: the earlier runs were wrong twice. Once a
  rules list was sent as an object, and once a Bard was in metal armor.

## Findings so far (with the reasons)

- Ghast's export: **Amputation** of both legs, a foot and the right hand. He is always sitting
  (`Amputation.affectPhyStats`), movement /8, fights sitting. Limbs return via the Cleric's
  Restoration (level 30); no class in the fork gets Regrowth.
- **Bards fumble songs in metal armor** (`Bard`: ARMOR_NONMETAL). Healers inherit Cleric's ARMOR_ANY.
- **Songs have no timer**: sung once, they last until another song, speech, or a sound spell.
- **Dirt** fails in cities, wet weather, water, air, sand/dust and indoor stone, cave, wood or
  metal rooms (`Skill_Dirt.hereOK`). The sim arena is a stone room, so Dirt never works there.
- **Dodge** procs at most once a round, only when the dodger is the attacker's victim, with chance
  ≈ (DEX+7)% × proficiency (`Skill_Dodge` + `StdAbility.proficiencyCheck`, negative adjustment).
  Worth it for the tank, not the bard.
- **Freedom** removes anything binding or immobilizing: webs (including the racial Shoot Web), holds,
  paralysis. Casters' spells only if the caster is ≤ 1 level above the priest (`Prayer_Freedom`).
- **Brightening Aura**: +50% to the Healer's own healing prayers. **Protection Evil** damages an
  evil wearer each tick (Ganymede is −9793).
- Proficiency gain per use (after 5 min since the last gain): `round(sqrt(INT)*34*rand) >= prof`,
  then `FORMULA_PROFGAIN`; healing prayers restart the 5 minutes on every successful cast.
- Party sims (Armor song + heal rules + auto-attack): Armor beat Valor (35-40% less damage
  taken); Dodge+Parry on the thief cut damage ~30%; healing rules took 2×L10 from 27% "someone
  goes down" to 0%. Versus the real analyzed mobs: Miden`nir and Gnome Village give the best
  XP per HP lost. Avoid the Innkeeper (Miden`nir), the dignitary's wife (Coliseum), Gangland's
  Troll gang leader, bruiser, thug and patrolman, the sea hag, and the Dungeonkeeper.
- Lone thief stats (page: https://claude.ai/artifact/AneSSYBVpRVsAHgvSLhKX1): to-hit is 50 x (50+attack)/armor +/- gap squared,
  capped at 94%, so attack is wasted at or below his level and armor does nothing until past a threshold (41 on the sheet vs a
  level 14). DEX criticals grow with (DEX-10+level gap) cubed: train DEX for mobs at or below his level; armor, then hit points and STR,
  for mobs above. Back Stab far outweighs Sneak Attack. Edged Weapon Specialization doesn't cover a short sword (class SWORD).
- Attack speed steps oddly: measured swings a round at speed 1 / 1.5 / 2 are all 1; 2.5, 3 and 4 give 2; 5 gives 3. The loop in
  `MUDFight.tickCombat` counts `s` up while each swing also takes 1 off `actions()`, so it stops about halfway. Not changed.
- Permanent buffs (Permanency; Gamble the Enchanter, spells under learn level 25), Ganymede L10 vs gnome man L6 / fighter L10 /
  sea hag L14, damage taken per round: none 2.0/5.2/8.1, Stoneskin 1.4/4.0/6.1 (25% of weapon hits absorbed, never runs out once
  permanent), Combat Precognition 1.2/3.3/5.2 (dodge (40+DEX)%x95%, never twice running), both 0.9/2.5/4.0, Shield adds nothing
  (foes already at the hit cap). Precognition can't be had: it's self-only and its fixed 100 mana makes it "too powerful" for
  wands and scrolls (`StdAbility.mayBeEnchanted`: over 45 mana, over level 24, or over 74 cost).
- Wand chain, run in the engine with `/api/script` (scratchpad lifecycle2.py): Grin casts Resist Fire, Grifty (Arcanist) memorizes
  it on sight, Enchant Wand (all his mana, 10 XP per spell level, 5 charges, wand level raised to the spell's), gives it to
  Gamble, `hold wand` + `sayto ganymede <word>` lands it with Gamble as caster, Permanency makes it casterless and permanent
  (Gamble base mana 624 -> 524); still there after 600 ticks. Wand-able: Resist Fire/Poison/Paralysis, Stoneskin, Greater
  Globe, Free Movement, Grace of the Cat, Shield, Improved Invisibility. Greater Globe and Free Movement are Abjuration: Gamble
  fizzles them, so they come by wand too. A Permanency with nothing eligible on the target still costs all current mana.
- Summoned pet as meat shield (Mage 30, Monster Summoning gives young/sub-adult dragons, orc L28, 20 fights each, scratchpad
  pet_trials.py): ORDER is refused with autoassist off (`Order.java:67`); `autoassist on; order pet kill x; autoassist off` pulls
  the mage in about 60% of the time (the pet's queued kill runs at once if it has actions). Best: pet `formation ... front`, mage
  row 2, `automelee off`, mage opens with a spell, autoassist left off (the pet assists by default): orc went for the mage 20/20
  but switched to the pet at melee range, mage lost 0 HP in 20 fights (vs 15 avg, 130 max, when both stood in front); mage XP
  ~37/kill either way. The formation redirect in `handleBeingAssaulted` needs the leader to have 2+ followers. Monster
  Summoning dismisses the current pet before its success roll.
- Bone gear (code + engine, scratchpad bone.py, 2026-12-19). Bone is `MATERIAL_ROCK`, made only by Scrimshawing (Artisan 1;
  recipes to L91 in `resources/skills/scrimshaw.txt`). Rock armor is allowed for ANY, NONMETAL (Druid, Bard, Barbarian, Jester,
  Minstrel, Beastmaster...), OREONLY; refused for LEATHER (Thief family, Arcanist) and CLOTH (mages, Artisan, Monk), but only on
  torso/arms/legs/waist/head (`CoffeeUtensils.armorCheck`, ARMOR_WEARMASK). Druid WEAPONS_NATURAL excludes rock: bone weapons
  "feel strange" (fumble roll). Scrimshaw weapons get attack ~0 (`ScrimShaw` sets baseYield+abilityCode-1); damage matches the
  iron balancer. "Reinforced" recipes (L62+) carry `Prop_Doppleganger ASMATERIAL=IRON MIN=MAX=recipe level`, which re-runs
  `balanceItemByLevel` as iron when owned: reinforced body armor L78 74 -> 102 armor (metal points table), spiked full armor
  L87 80 -> 108; reinforced skewer L66 attack 0 -> 96, dmg 24 (legendary steel dagger L72: 14/95). Enchanting one backfires:
  each + counts as 5 levels off the rebalance (+3 skewer: 21 dmg/106 att vs 24/96). Reinforced bracers (`S0:WRISTS`) come out
  unwearable with 0 armor. Items above the wearer's level are refused.
- Enchanting vs its +3 item levels (scratchpad enchant.py, 400 fights each, 2026-12-19). Each Enchant/Greater Enchant
  is +1 ability and +3 item level; ability = +1 dmg +10 attack on weapons, armor +5 torso / +2 head or held / +1 elsewhere
  (x slots for multi-slot pieces). Item level matters only for "too advanced" (and wear-and-tear). Fighter at L30/60/90 with
  a balanced sword + torso piece, both at item level L, one of them built at L-3k with +k: damage dealt per round vs +0 was
  +9/+12/+10/+19% (+1/+2/+3/+5) at L30, +5/+11/+11/+23/+29% (+8) at L60, +6/+12/+12/+24/+25% at L90. Torso +k: damage
  taken per round 12.4 -> 12.3/11.0/10.4/9.1/8.0 at L30, 49.7 -> 50.9/49.3/47.7/42.6/36.0 at L60, 75.2 -> ~75/70.1/59.1 at L90
  (small at +1/+2 because the foe sat near its ~93% hit cap). Enchanting always beats waiting 3 levels; the balancer itself
  prices +1 at 5 levels (`levelsFromAbility`). Exception: Prop_Doppleganger items (reinforced bone).
- 5 levelling vs 4 levelling + L91 supporter (scratchpad party5.py, 150 fights each, Fighter/Thief/Cleric/Mage(/Druid), all
  auto-attack, foes 2 below, 2026-12-20). XP/h model: fight + 48 s walk + rest (no support: tank sleeps off HP at engine regen;
  support: 4 s of heals). Kill XP per member: 23 in a five, 27 in a four (pool 115 vs 108). Total party XP/h, 1 foe / 3 foes:
  L15 7,115 vs 6,271-6,353 / 14,849 vs 14,019-14,954 (walking dominates, a wash); L45 3,744 vs 3,627-3,935 / 4,713 vs
  6,231-6,642 (rest 86 s without heals); L75 2,235 vs 2,606-2,972 / 3 foes kill the tank (5: 19% win; 4+Haste+Giant Strength+
  Stoneskin+Bless 29%). The foe hits only the front member. Haste alone: no consistent gain (speed quirk). Support's value is the
  healing, not the Haste.
- Sim limits: generic and observed mobs have no class skills or spells, mob damage is the level
  default, XP is the engine formula (good for comparing, not absolute).
