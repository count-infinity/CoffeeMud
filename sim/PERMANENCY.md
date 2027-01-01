# Permanency picks for a remorting character

What each spell gives once Permanency makes it permanent, compared with the strongest normal cast: a level 91 caster with that school's **Power expertise at X**, which needs class level 69 and INT and CHA 19.

Each claim is marked:
- **tested**: measured in the combat simulator, with the game's own save, reload and REMORT code.
- **code**: read from the source and not run.

## The rules behind every row

1. **A permanent spell never gets expertise.** `StdAbility.expertise()` returns 0 for any effect that can't end ([StdAbility.java:400-417](../com/planet_ink/coffee_mud/Abilities/StdAbility.java#L400-L417)). Permanency also removes the caster. So every Power bonus is lost, and the "what you give up" column is exactly that bonus. (code)
2. **Caster level doesn't scale these spells.** None of the spells below gets stronger with the caster's level (Mage Claws and Frenzy's hit points scale with the wearer instead). The wiki is wrong about Haste and Combat Precognition: permanent Haste gave the same +1 speed at level 91 and at level 1 after a remort. (tested)
3. **A permanent copy blocks a stronger cast of the same spell.** Nobody can cast that spell on you again, so a friend's maxed Shield or Haste won't land ("already affected", [StdAbility.java:1100-1107](../com/planet_ink/coffee_mud/Abilities/StdAbility.java#L1100-L1107)). The loss in each row is permanent. (code)
4. **You can't remove it.**
   - Dispel Magic, death and remort all skip permanent effects. (tested for remort)
   - The one way out is **Wish or Limited Wish "to forget <spell>"**, which removes the spell and the effect. You must still know the spell when you wish. (tested)
5. **Remort keeps permanent effects.** Permanent Stoneskin, Haste and Combat Precognition survived a level 91 remort and a reboot. (tested)
6. **Some spells get stronger once you no longer know them.** These spells check `fetchAbility(ID())==null`:
   - Combat Precognition (its elemental dodge)
   - Major and Minor Globe
   - Mind Block
   - Immunity
   - Resist Magic Missiles and Resist Petrification

   While you know the spell, each block is a proficiency roll, capped at 95% and never below 5%. After a remort wipes the spell, they block every time. (tested for Combat Precognition and Mind Block)
7. **Spells that store a number lose it at the first reboot while you still know them.**
   - The save writes your *learned* spell's text in place of the effect's text ([MOBloader.java:3085-3091](../com/planet_ink/coffee_mud/core/database/MOBloader.java#L3085-L3091)).
   - This affects Immunity's element (tested: lost) and Frenzy's hit points (code).
   - **The fix is to remort before the next reboot.** After that you don't know the spell and the number is kept. (tested with Immunity)

## Combat spells

| Spell (school) | Permanent gives | Maxed cast gives | What you give up | |
|---|---|---|---|---|
| **Haste** (Alteration) | +1.0 speed: **2 attacks a round** | +1.0 × (1 + 0.1 × 10) = +2.0: **3 attacks a round** | 1 attack a round, forever | tested |
| **Stoneskin** (Transmutation) | −1 armor, and **25% of weapon hits absorbed with no limit** (measured 23–24% over hundreds of hits) | −11 armor, but only 3 + 101/5 = **23 absorbs**, lasting about 30 minutes | 10 armor | tested |
| **Combat Precognition** (Divination) | Dodges melee swings on a DEX−60 roll, never twice in a row (cut melee damage 39% in test fights). Elemental spells: dodged on a DEX−50 roll while known, **always** once forgotten | Same; it uses no expertise | **Nothing** | tested |
| **Major Globe** (Abjuration) | Blocks every hostile spell or prayer whose lowest level is 15 or under, **with no limit** | Same blocks, but it collapses after absorbing (91 + 20) × 4 = 444 spell levels | Nothing. Permanent is better | code |
| **Shield** (Evocation) | −10 armor | −10 − 2 × 10 = **−30 armor** | 20 armor | code |
| **Giant Strength** (Transmutation) | STR by current base class: Fighter +4, Mage +3, Thief/Bard +2, Cleric/Druid +1 | that **+4** ((10 + 2) / 3) | 4 STR | code |
| **Grace of the Cat** (Transmutation) | DEX: Fighter +3, Mage/Thief/Bard +2, Cleric/Druid +1. The amount is fixed by your class at first use until a reboot | that **+4** | 4 DEX. Each DEX point is also +1% on Combat Precognition's melee dodge | code |
| **Frenzy** (Enchantment) | **+1/6 damage and +1/6 attack** (about +17%). **Armor 30 points worse.** **+20% of max HP at the moment of casting**, frozen as a number (858 HP gives +171) | +1/5 damage and attack (+20%), armor **60** worse (30 + 3 × 10) | About 3% damage and attack. You *gain* 30 armor over a maxed cast. **The HP bonus goes at the first reboot while you know Frenzy**; remort before rebooting to keep it (rule 7). **It gives no speed**: that's Haste | code |
| **Mage Claws** (Transmutation) | Unarmed claws with both hands empty (holding a torch or wand stops it). Mage family: damage = level, attack = level + 5, plus level again on each hit. Other classes: 2 + level/2 | +10 level and +10 damage a hit | About 10% of claw damage. The claws are built at your level on your first unarmed swing and stay at that level until a reboot. After a remort, without the spell, they work at level − 41 (minimum 16) | code |
| **Kinetic Bubble** (Abjuration, Abjurer) | Melee hits on you deal 1 to damage/3 back to the attacker | 1 to (damage + 10)/3 | About 2 points a reflect | code |
| **Deflection** (Abjuration, Abjurer) | **Every ranged weapon attack on you misses, forever** | A cast normally ends after one deflection (or survives it on a 5%-per-rank roll) | Nothing. Permanent is far better | code |
| **Mana Shield** (Abjuration, Abjurer) | Half of all damage taken comes out of mana while you have mana | Same | Nothing, but it empties your mana in a fight. Bad for a caster | code |
| **Mage Armor** (Abjuration) | A glowing breastplate on your torso, re-created whenever it's gone | Breastplate +10 armor | 10 armor. It takes your torso slot | code |

## Protection that loses nothing

All of these are flat. A permanent copy equals a maxed cast. (code)

| Spell | Permanent gives |
|---|---|
| **Resist Fire, Cold, Electricity, Acid, Gas, Poison, Disease, Paralysis, Polymorph, Indignities** | +100 to that save. Damage from that element drops to about zero, and the effect itself fails 95% of the time |
| **Resist Piercing, Slashing, Bludgeoning** (Abjurer), **Resist Arrows** | 35% of that kind of weapon attack deflected |
| **Resist Petrification, Resist Magic Missiles** | Blocked on a proficiency roll while known, always once forgotten |
| **Immunity** | Full immunity to one element, picked at random. **Remort before the next reboot**, or the element is lost and it does nothing (tested) |
| **Free Movement** | Blocks hostile paralyze and pin abilities |
| **Charm Ward** | Blocks charm spells, chants, prayers and songs from others |
| **Enlightenment** | INT by base class: Mage +8, Druid +7, Cleric +6, Thief/Bard +5, Fighter +4 |
| **Friends** | +6 CHA |
| **Siphon** | When a weapon hits you, 50% chance to take up to 3 mana from the attacker |

## Utility that loses nothing

All flat. (code; Hungerless, Thirstless and Water Breathing checked in detail)

| Spell | Permanent gives |
|---|---|
| **Hungerless, Thirstless** | Never eat or drink. It also locks in any Chubby/Obesity, because fat then only drops through low movement |
| **Water Breathing** | Breathe fresh and salt water |
| **Fly** | Always flying: no falls, and up and down exits work |
| **Feather Fall, Spider Climb** | No falling damage; climbing |
| **Light** | You glow; you never need a torch |
| **Detect Invisible, Detect Magic, Detect Metal, Detect Traps** | Those senses, always on |
| **Detect Hidden** | See hidden. Loses 20 points on a save it already gets +100 for, which makes no practical difference |
| **Comprehend Languages** | Understand every language |

## Avoid

| Spell | Why |
|---|---|
| **Iron Grip** | You can't be disarmed, but you can **never change weapons again**. It refuses to let you remove, drop, give away, sheathe or throw the weapon in your main hand, and wielding another fails because the old one has to come off first. You're only free if the weapon is destroyed, or you die and it goes to your corpse. The off hand isn't affected. Cast it normally instead, for a fight against something that disarms (code) |
| **Mind Block** | It blocks every Illusion and Enchantment spell aimed at you, **your own included**: Invisibility, Mirror Image, Blur, Frenzy, Siphon, and Permanency itself. While you know it, it blocks at its proficiency (never below 5%). **After a remort, 100%** (tested). If you already have it, Wish to forget it while you still know it (tested) |
| **Advancement** | +1 level counts against you in the kill-XP formula |
| **Invisibility, Improved/Greater Invisibility** | Shopkeepers and other players can't see you |
| **Anchor** | Blocks your own teleports |
| **Teleportation Ward, Summoning Ward** | Block friends' teleports and summons on you too |
| **Mirror Image** | The images are counted at cast, so 0 after a reboot |
| **Blur** | Its dodge needs a caster, leaving −1 armor |
| **Infravision** | Stops working after a reboot but stays on you |
| **Minor Globe** | Major Globe covers everything it blocks |
| **Prayer, Chant and Song Shield, Counterspell, Detect Weaknesses** | Scale to caster level 1 or do nothing without a caster |
| **Flameshield, Shockshield** | Adopt the attacker as their caster |
| **(Improved) Repairing Aura** | Item effects stop ticking after a reboot |
| **Harden, Improved Harden** | Item spells. The armor bonus only counts on siege items (ships, catapults). The real effect, a 25% (Improved: 40%) chance a tick to restore 1 lost condition point, runs from the tick, so it goes dead after a reboot like Repairing Aura (code) |

## Suggested order for a character who will remort

1. **Combat Precognition, Major Globe, Stoneskin.** They stop different attacks, lose nothing that matters, and two of them get stronger after the remort.
2. **Resist Paralysis, Free Movement, Resist Poison.** These cover what the first three don't.
3. **Haste.** You give up the third attack a round, but you keep the second for every life.
4. **Hungerless, Thirstless, Water Breathing.** No resupply.
5. **Elemental Resists or Immunity** for your hunting grounds. Do Immunity, and Frenzy if you want its HP, **right before you remort** (rule 7).
6. **Enlightenment, Giant Strength, Grace of the Cat, Frenzy, Shield** with the mana that's left.

Each Permanency costs 100 base and max mana. Remort resets base mana anyway, so spend it all at 91 before remorting.
