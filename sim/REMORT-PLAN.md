# Remort plan

Goal: two level-91 lives of every class. Four characters at a time, always a plain group. Rewards count for the whole account, so it doesn't matter which character takes which class, except where this says so.

## Who becomes what

| Round | Gamble | Ganymede | Ghast | Gallows | Classes finished |
|---|---|---|---|---|---|
| 1 (now, 81-83) | Enchanter | Thief | Bard | Healer | |
| **2 (next)** | **Thief** | **Enchanter** | **Druid** | **Healer** | Thief, Healer, Enchanter, Druid |
| 3 | Fighter | Evoker | Bard | Fighter | Fighter, Evoker, Bard |
| 4 | Trapper | Abjurer | druid type | Abjurer | Trapper, Abjurer |
| later | Assassin, Burglar or Pirate in front, or a bard type with a fighter type, and a pair of one weak class | | | | one or two a round |

- Gamble is always the one in front, never a mage: learning Combat Precognition or Frenzy again spoils his permanent ones.
- Ganymede takes the mage seats, so he gets no Frenzy: its extra health goes at the first reboot once a mage learns it (level 13).
- The other three can swap freely, as long as whoever is the next mage gets no Frenzy.
- "Finished" counts on the lives the account already has: one each of Druid, Trapper and Evoker, and Gus, Grubbles and the Abjurer at 91. Check with `achievements` before each round.

## Before anybody remorts

Practices, trains and expertises are wiped, so whatever Gamble still has is best spent now.

1. Gamble learns **Lightning Bolt** (Mage level 8) and practises it to 75% or more. He uses it from now to 91.
2. Gamble has no trains left (spent on health) and won't have Combat Precognition, Stoneskin or Frenzy, unless he turns practices into trains (`train gain`, 7 for 1, stock costs). He practises Hungerless, Thirstless, Water Breathing, Haste and Permanency.
3. **All four reach 91 first.** A character is given the account's rewards only at the moment it remorts.
4. Gamble casts, at full mana, by hand (never from a wand or scroll), Permanency straight after each spell, and checks `affects`: a permanent one shows no time.

| Spell | Gamble | Ganymede | Ghast | Gallows |
|---|---|---|---|---|
| Hungerless, Thirstless, Water Breathing | yes | yes | yes | yes |
| Haste | third | no | first | second |

That is 15 casts. Each costs 100 mana for good. Haste is numbered by how much it speeds up the climb: about 36% for the druid, 20% for the healer, 6% for the thief (simulated). First make one cheap spell permanent on Ganymede, remort him and check `affects`: the change list says a remort removes permanent spells, the code of today doesn't.

5. Remort in this order: Ganymede, Ghast, Gallows, Gamble last.

**What Gamble can't cast now, the next Enchanter does (Ganymede, at 91, before round 3):** Stoneskin and Frenzy on the others, Combat Precognition on himself only (nobody can cast it on somebody else). He keeps trains for learning Stoneskin 11, Frenzy 13, Combat Precognition 23 and for mana (20 a train), and spends none on health. Permanent Combat Precognition is only worth it if his next life isn't a mage, so somebody else would take the Evoker seat in round 3.

## After the remort

1. `cm reload`, then `cm role auto`, in each tab.
2. **Alone, level 1 to about 7:** `cm newbie on` in each tab. It trains, fights the cages to level 6, gets Uurdin's box, collects the ten obligations and takes them to the mayor. Alone, because a kill there pays about 190 to one character and far less each to a group.
   - It only knows **Mud School**. Ganymede and Gulliver started there, Gallows in Magthere Wa`q, which has an adept of Uurdin too. Whoever lands there does the school and gets the box by hand, takes Mrs. Pippet to Midgaard, and types `cm newbie on` there: it does the ten bags and the mayor.
   - Get the box before level 6: the school shuts its door to you after level 5.
   - Everybody shares the same eight monsters (about 18 kills each to level 6), so start one or two at a time.
3. **Together from there:** `cm level gamble ganymede gallows ghast`, in one tab. The first one named leads. It wants all four within 5 levels of each other. After that just `cm level`. It hunts on the map, one area after another; `cm level copies` is the instance, `cm level map` goes back, `cm level areas 40` shows where it would go at level 40.

The Midgaard half of `cm newbie` has run live once; the school half never has. Copies below level 30 haven't been tried live either. Watch both the first time.

Skills to buy as soon as they open:

| | |
|---|---|
| Gamble, Thief | Hide 2, Back Stab 10, second attack 17. Dexterity first, then strength 18 |
| Gallows, Healer | the cures, at 1, 6 and 14. Wisdom first |
| Ganymede, Enchanter | Burning Hands 4, **Lightning Bolt 8**, practised high. Intelligence first |
| Ghast, Druid | nothing needed to fight. Constitution first. Wooden or leather weapon only |

Weapons: the biggest two-hander `cm craft` makes for the class.

## What each one does in a fight

| | |
|---|---|
| Thief | hides, stabs, then swings |
| Healer | cures whoever is under 70%, otherwise swings |
| Enchanter | Lightning every round while mana is over 30%, never rests for more |
| Druid | swings |

Tried in the simulator and left out, because they didn't reliably shorten the fight or cost more experience than they saved: Slow, Giant Strength, Barkskin, Summon Insects, Earthquake, shapeshift, Bless with Holy Aura and Holy Word, and summoned monsters, animals and elementals. Summon Lightning needs a thunderstorm.

## How long it takes

Average minutes a level, all four gaining it. Simulated; the copies are scaled to the present team's real times at 45-80.

| Levels | On the map | In copies | Where on the map |
|---|---|---|---|
| 1-5 | 8 | 9 | Sehaire, Miden`nir, Hatchling Cove |
| 6-10 | 13 | 17 | Gangland, Coliseum of Midgaard |
| 11-20 | 17 | 27 | Elemental Canyon, UnderDark, Catacombs |
| 21-30 | 27 | 42 | UnderDark, Valley of the Titans, Dying Forest |
| 31-40 | 45 | 54 | Shallow Grave, UnderDark, King`s Castle |
| 41-55 | 60 | 69 | King`s Castle, Scarred Highlands |
| 56-60 | 85 | 73 | copies |
| 61-70 | 77 | 79 | either |
| 71-90 | 107 | 85 | copies |

| 1 to 91 | Copies only (`cm level copies`) | Map to about 55, then copies |
|---|---|---|
| This team, everybody only swings | 99 h | 91 h |
| With Lightning | 92 h | 83 h |
| **With Lightning and the permanents** | **87 h** | **76 h** |
| Today's team (with a Bard), everybody only swings | 83 h | 73 h |

## Not proven yet

- Hunting on the map from `cm level` (built 2026-12-29) has passed offline tests only, never run live. On the current map it finds nothing at about 66-70.
- Everything about this team is simulated. The group on the map, and copies below about level 10, have not been tried live.
- Darkness, supply trips, movement and other players are not in the hours.
- Real teams below 40 were slower than the simulator (level 28: 80 minutes instead of about 45), with a small sword and dexterity trained late.
