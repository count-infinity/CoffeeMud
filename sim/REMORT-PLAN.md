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
2. Gamble learns Combat Precognition (Mage 23) and Stoneskin (Mage 11), and practises them, Hungerless, Thirstless, Water Breathing, Haste, Frenzy and Permanency. His export of Dec 25 had neither of the first two, and Permanency at 0%.
3. **All four reach 91 first.** A character is given the account's rewards only at the moment it remorts.
4. Gamble casts, at full mana, by hand (never from a wand or scroll), Permanency straight after each spell, and checks `affects`: a permanent one shows no time.

| Spell | Gamble | Ganymede | Ghast | Gallows |
|---|---|---|---|---|
| Hungerless, Thirstless, Water Breathing | yes | yes | yes | yes |
| Haste | yes | no | yes | yes |
| Combat Precognition | yes | can't | can't | can't |
| Stoneskin | yes | no | no | no |
| Frenzy, the very last, in the best health gear | yes | **never** | yes | yes |

That is 20 casts. Each costs 100 mana for good. If they run short, leave out Ghast's Haste first: he is a Bard in round 3, where it hardly helps.

5. Remort in this order: Ganymede, Ghast, Gallows, Gamble last. Whoever got Frenzy remorts before the next reboot, or its health bonus may go (it certainly does for Gamble).

## After the remort

1. `cm reload` in all four tabs.
2. `cm role auto` in all four (or `cm team leveling roles` in one). From then on each follows its own skills.
3. `cm level`, once all four are ready. Name the team again if the leader changes: Gamble first, because the first one named leads.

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

| 1 to 91 | Copies only (`cm level` as it is) | Map to about 55, then copies |
|---|---|---|
| This team, everybody only swings | 99 h | 91 h |
| With Lightning | 92 h | 83 h |
| **With Lightning and the permanents** | **87 h** | **76 h** |
| Today's team (with a Bard), everybody only swings | 83 h | 73 h |

## Not proven yet

- Everything about this team is simulated. The group on the map, and copies below about level 10, have not been tried live.
- Darkness, supply trips, movement and other players are not in the hours.
- Real teams below 40 were slower than the simulator (level 28: 80 minutes instead of about 45), with a small sword and dexterity trained late.
