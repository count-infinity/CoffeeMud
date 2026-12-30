# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

CoffeeMud is a Java MUD server (telnet game engine plus embedded web server, web client, and flat-file database). This repo is a fork of `bozimmerman/CoffeeMud`; upstream is developed in SVN and mirrored to git, which is why commits are titled `git-svn-id: ...`.

There is no Maven/Gradle, no JUnit, and no linter. Source is written to Java 1.8 level (CI builds with JDK 8 via Ant); the only dependencies are `lib/js.jar` (Rhino) and `lib/jzlib.jar`.

## Commands

Everything runs from the repo root — the server resolves `coffeemud.ini`, `resources/`, `web/`, and `guides/database/` relative to the working directory.

**Classpath** (used by every command): `.:./lib/js.jar:./lib/jzlib.jar`

```sh
# Full build (one javac invocation, ~75s; .class files land next to their .java files)
find com -name '*.java' > /tmp/cm-sources.txt
javac -nowarn -Xlint:none -g -encoding UTF-8 -classpath ".:./lib/js.jar:./lib/jzlib.jar" @/tmp/cm-sources.txt

# Rebuild one class after editing it
javac -nowarn -Xlint:none -g -encoding UTF-8 -classpath ".:./lib/js.jar:./lib/jzlib.jar" com/planet_ink/coffee_mud/Commands/Who.java

# Run the server (telnet on 5555, public web on 27744, admin/MUDGrinder web on 27777; logs to mud.log)
sh mud.sh "My Mud Name"
# equivalent to:
java -classpath ".:./lib/js.jar:./lib/jzlib.jar" -Djava.awt.headless=true com.planet_ink.coffee_mud.application.MUD "My Mud Name"
```

- `make` and `ant compile` also build, but `make` runs javac once per source file (slow) and Ant is what CI uses (`.github/workflows/build-coffeemud.yaml`, manual dispatch only — it compiles, zips, and cuts a release tagged from `HOST_VERSION` in `application/MUD.java` with notes from the top block of `CHANGES`).
- `make clean` / `ant clean` delete every `.class` under the tree.
- Extra `MUD` args: `BOOT=other.ini` selects the ini file; any other `KEY=VALUE` overrides that ini setting.
- Compiled `.class` files sit beside sources. This fork's `.gitignore` excludes them (upstream has none), so `git add -A` is safe here, but still never commit them.

### Tests

Tests are not run from the command line. They are `CMTest` classes in `com/planet_ink/coffee_mud/Tests/` that execute **inside a running server**, invoked by an Archon (sysop) character with the in-game `TEST` command:

```
TEST LIST                 # categories and test names
TEST LIST all_properties  # tests in a category
TEST Cmparms              # one test, by ID (prefix/suffix/substring matching works)
TEST core                 # a whole category (all, core, all_properties, all_zappers, all_masks, spaceall, info_all)
```

The first character created on a fresh database becomes the Archon. A test extends `StdTest`, returns its groups from `getTestGroups()`, and `doTest(...)` returns `null` for pass or an error string for failure. Like every other game class, a new test is picked up automatically at boot once compiled.

The one exception is fakedb, which has standalone `main()` test drivers:

```sh
java -classpath ".:./lib/js.jar:./lib/jzlib.jar" com.planet_ink.fakedb.tests.TestFakedbDriver
java -classpath ".:./lib/js.jar:./lib/jzlib.jar" com.planet_ink.fakedb.tests.TestFakedbDriver2
```

`application/AutoPlayTester` is a scriptable (JavaScript) telnet client for driving a live server end to end.

### Combat simulator (fork-only)

`sh sim.sh` boots the engine with no map and no network services (the `RebuildRefDocs` trick, `MUD.skipMapLoads`) and serves a local page at `http://127.0.0.1:8765/` for loading a character and sampling one combat action thousands of times against a frozen context. It keeps its own database and log in `sim/data/` and saved characters in `sim/characters/` (engine `.cmare` player format).

- `application/SimServer` — entry point. `application/sim/SimWorld` — the two private rooms, character load/describe/edit/save, target building. `application/sim/SimSampler` — single-action sampling and the reset between samples. `application/sim/SimFight` — whole fights, one `tick(TICKID_MOB)` per side per round. `application/sim/SimForge` — weapon comparison: builds each weapon through the weaponsmithing skill's own `craftItem(MOB,…)` (by reflection; not on the `ItemCraftor` interface), applies crafting enhancements with `EnhancedCraftingSkill.enhanceItem`'s arithmetic (those only run in a live crafting session), optionally holds an identical off-hand weapon and coats blades with an Apothecary poison the way `Thief_UsePoison` does, swaps them into the character's hands and runs the sampler and fights. `application/sim/SimHttp` — JSON endpoints and the static page in `sim/ui/index.html`.
- These classes are loaded by the JVM's loader, not `CMClass`'s, so they may only touch game objects through the `interfaces` packages; casting to a concrete class from a scanned folder throws `ClassCastException`. Subclassing one (`StdBehavior`, `FakeSession`) is fine.
- Anything that calls `CMLib`/`CMClass` must run on a thread in the host's thread group (name starting with `0`); `SimHttp` handles every request on one such thread.
- The thread engine is suspended; the sim calls `tick()` itself. Before every sample or fight both mobs are rewound (state, effects, hygiene, item condition and order, each skill's private fields by reflection); destroyed items are replaced from a spare copy, and death messages are vetoed rather than allowed. Time is simulated by a Java agent (`sim/agent/simclock`, built and loaded by `sim.sh`, needs Java 9+): as classes load it rewrites every `System.currentTimeMillis()`/`nanoTime()`/`Thread.sleep(long)` call under `com/planet_ink/` except `application/` to `simclock.SimClock`, which returns simulated time only on the thread that started it and real time everywhere else. `SimTime` reaches it by reflection, since the agent is outside the CoffeeMud build; without it, `SimFight` falls back to shifting each ability's `getTimeOfNextCast`/`lastCastHelp` back 4 s per round. A sleep on the simulating thread moves that clock on instead of waiting (Monster Summoning sleeps 1 ms per mob class). Start one sim alone after editing the agent: several at once race to rebuild its jar. Simulated time jumps 4 s between rounds and runs at real speed within one, like a live server, so engine code that waits on the clock behaves as it would in the game.
- Engine behaviors that bite a character with no session (it counts as a monster): first-tick "variable equipment" deletes gear carrying a mob drop chance (`SimWorld.settleEquipment`), and the mob caches what it wields and holds, including "nothing" after a disarm, so placing a weapon directly needs `SimWorld.forgetWielded` (without it Two Weapon Fighting never sees an off-hand weapon). A class's armor and weapon restrictions (`StdCharClass.okMessage` → `armorCheck`/`weaponCheck`, the "fumble(s) … due to … armor" roll) only run for characters with a session, so the sim's probes call those methods itself through `SimWorld.classAllows`. The class-based AIs (`Thiefness`, `Fighterness`, …) rewrite a mob's class and stats on start, so only plain `CombatAbilities` is put on characters. Runs are not reproducible from a seed: skills draw randomness from sources outside the dice library.
- A built target knows no skills unless its spec gives it some: `abilities` (IDs), `charClass` (what that class teaches by itself up to its level) and `armed` (a blade that adds nothing, plus a shield if it knows Bash; Disarm needs one). It uses them only when the fight is run with `foeAI`. The arena is a stone room, where nobody can kick dirt; `SIMARENA=Plains sh sim.sh` makes it open ground.
- Factory MOBs (`CMClass.getFactoryMOB()`) keep their experience when recycled, so the sim builds characters on `CMClass.getMOB("StdMOB")`. `sim.sh` disables `COMBATSTATS` so simulated fights never reach a character's lifetime combat counters.
- `application/sim/SimCensus` (page: `sim/ui/synergy.html`, endpoints `/api/census`, `/api/census/start|step|status`) uses every combat ability once on a throwaway player-like caster and mob target, passing the census level as `asLevel`, and saves what it saw to `sim/data/census.json`: damage by element, the saves the target got, stat and flag changes on both mobs, effects and their durations, and results under six starting situations. The page derives pairings from that. Damage from an ability is scaled in `MUDFight.checkDamageSaves` by the sum of the element save, the magic save and the spell/prayer/chant/song save; weapon damage by the blunt/pierce/slash save. An effect that works only through `okMessage` (counting uses, rewriting damage) is invisible to the census apart from the `dmgHook` source hint, so read the ability before quoting a pairing (Curse Luck, for one, ends after four different typed abilities hit its target).
- `application/sim/SimParty` (`/api/party`, the page's "Group fight" mode) fights a group of loaded characters against one to five copies of a target. Members are made followers of the first, so songs and group prayers find them; each has its own tactics: auto-attack, rotation, engine AI, or rules (`condition : command` lines such as `lowest < 50 : pray "cure serious wounds" $lowest`, tried top-down each round the character's command queue is empty). A fighter at zero hit points is moved to the lobby for the rest of that fight. It reports each member's kill XP from the engine's own formulas and `adjustedExperience`. Sampler, fight and party setups take `effectLevel`, which casts starting effects as that level (a buff from a higher-level friend). `/api/remort` lists the Past Life rewards parsed from `resources/achievements.ini`. `pack` (a list of up to five target specs instead of `target`) fights different creatures at once; a disarmed member picks his weapon up again unless `rearm` is false; members take `startHp`/`startMana` in percent. What a member summons (in `effects` or an opener) fights along as a pet for that one fight: `$pet` in openers, `petTries` summons again while the pet is below the caster's level, and a pet's owner may stand out of the fight.
- A character without a session is a "monster" to class code too: `Healer.executeMsg` doubles healing prayers only for players, so the sim's probes do it through `SimWorld.classHeals`. Characters and targets take `align` (good/neutral/evil), which holy prayers depend on.
- `sim/EVALUATION.md` is the checklist every class or tactic goes through, run by `python3 sim/scripts/evaluate.py <class> [weapon] [tactic]` with sims up on 8771-8773 (`SIMARENA=Plains`); classes and tactics are `CLS` and `TACTICS` in `sim/scripts/class_fights.py`. `sim/LEVELING-PLAN.md` holds the solo-levelling plan and findings.
- The Gear tab's "Paste from game" turns in-game identify text back into base values, because identify doesn't show them: `StdArmor.secretIdentity` reports "Base Protection" as twice the base armor plus the enchantment bonus, and `StdWeapon` shows attack and damage with the enchantment added (+10 attack, +1 damage per point) and damage scaled by condition. Check an import by comparing the item's `identity` (and its Power level) with the pasted text. Identify never shows an item's clothing layer (a shop's VIEW does), and the sim's `wear` edit follows the game's layer rule (`StdMOB.fetchWornItems`): it takes off only what blocks the item, so properly layered pieces stay on together.

## Architecture

### Top-level packages (`com/planet_ink/`)

- `coffee_mud` — the game engine and all game content.
- `coffee_web` — standalone HTTP server embedded by the MUD; serves `web/pub` and `web/admin` (configured by `web/*.ini`). `.cmvp` pages contain `@Macro?args@` tags resolved by classes in `coffee_mud/WebMacros`.
- `fakedb` — a flat-file JDBC driver, the default database (`DBCLASS`/`DBSERVICE` in `coffeemud.ini`). Data lives in `resources/fakedb/`, which is not in git. The server does not create it: the directory must hold a `fakedb.schema` (copy `guides/database/fakedb.schema`) before first boot, after which the tables are built from `changelist.json`.
- `siplet` — the bundled browser MUD client.

`coffee_mud/application` holds the `main()` entry points: `MUD` (server), `MUDProxy`, `Shutdown`, `OffLine`, `UpgradeTool`, `VFShell`, `I3Router`, `AutoPlayTester`.

### Dynamic class loading — why there is no registry to update

At boot, `core/CMClass` scans directories for `.class` (and `.js`) files and instantiates one prototype of each, sorted into types by `CMClass.CMObjectType` (RACE, CHARCLASS, MOB, ABILITY, LOCALE, EXIT, BEHAVIOR, ITEM, WEAPON, ARMOR, COMMAND, WEBMACRO, COMMON, LIBRARY, TEST, …). The directories come from the object-path entries at the bottom of `coffeemud.ini` (`ABILITIES=%DEFAULT%`, etc.), where `%DEFAULT%` means the matching `com/planet_ink/coffee_mud/<Type>/` folder.

Consequences:

- Adding a new spell, command, item, behavior, test, etc. means dropping a class in the right package folder. Nothing else needs registering.
- `ID()` must return exactly the simple class name. Objects are looked up, saved to the database, and referenced from area files by this string, so renaming a class breaks saved data.
- Never `new` a game object. Get instances from `CMClass` (`CMClass.getAbility("Spell_Grease")`, `CMClass.getMOB(...)`, `CMClass.getMsg(...)`, `CMClass.getCommon("DefaultPhyStats")`), which copy the prototype via `newInstance()`/`copyOf()`.
- Each content package has an `interfaces/` subpackage. Code imports the `*.interfaces.*` packages and `core.*` rather than concrete classes from sibling packages; every source file carries the same standard import block for this reason.
- `Std*` classes are hard-coded base implementations; `Gen*` classes are the generic, builder-editable versions whose state serializes to XML (`Libraries/CoffeeMaker`) and is stored in the database. Most world content is `Gen*` data, not Java.

### `CMLib` — the service locator

All engine services are singletons implementing an interface in `Libraries/interfaces/` and are reached only through static accessors on `core/CMLib`: `CMLib.map()`, `CMLib.combat()`, `CMLib.flags()`, `CMLib.database()`, `CMLib.threads()`, `CMLib.dice()`, `CMLib.lang()`, and so on (the `CMLib.Library` enum is the full list). The implementation class names are whimsical and do not match the interface (`BeanCounter` → `MoneyLibrary`, `CoffeeMaker` → `GenericBuilder`, `MUDFight` → `CombatLibrary`, `Sense` → `CMFlagLibrary`, `MUDZapper` → `MaskingLibrary`); find the implementation by searching for `implements <Interface>`.

`CMLib`, `CMClass`, `CMProps`, `Log`, and friends are keyed by the **first character of the current thread group's name**, which lets several MUD hosts share one JVM with separate or shared libraries. Code running on a thread outside a host's thread group will see null or wrong singletons — create threads/timers through `CMLib.threads()`.

`core/` also has the static utility classes used everywhere: `CMath`, `CMParms` (parameter parsing), `CMStrings`, `CMProps` (ini settings, as `CMProps.Str/Int/Bool` enums), `CMSecurity` (security, `DISABLE=`/`DEBUG=` flags), `CMFile` (virtual file system layered over disk and database — use it instead of `java.io.File`), `Resources` (cache), `Log`.

### Message passing — how anything happens

Every game event is a `CMMsg` (`Common/interfaces/CMMsg`, implemented by `Common/DefaultMessage`) with a source MOB, optional target and tool, and three codes-plus-strings (what the source, target, and others perceive). The universal pattern:

```java
final CMMsg msg=CMClass.getMsg(mob,target,this,CMMsg.MSG_...,L("<S-NAME> do(es) something to <T-NAMESELF>."));
if(mob.location().okMessage(mob,msg))
	mob.location().send(mob,msg);
```

- `okMessage(host,msg)` is the preview pass: the room offers the message to everything in it (area, mobs, items, exits, plus their effects and behaviors); any listener may modify it or return `false` to veto (and should tell the source why).
- `executeMsg(host,msg)` is the commit pass, where listeners actually change state (take damage, move the item, show the text).

Both come from `core/interfaces/MsgListener`. New behavior is almost always implemented by overriding these two methods on an Ability/Property/Behavior/Item/MOB — calling `super` — rather than by editing the code that originates the event. State changes made outside a message bypass every property, spell effect, and script in the game.

Message strings use perspective tags (`<S-NAME>`, `<T-NAMESELF>`, `<S-HIS-HER>`, verb forms like `reach(es)`) and `^`-prefixed color codes (`^H`, `^N`, `^?`); the full tables are in `guides/Programming.html`.

### State layers

Physical objects have `basePhyStats()` (permanent) and `phyStats()` (current). `recoverPhyStats()` rebuilds current from base by letting every affecting object (effects, worn items, room, race, class) apply `affectPhyStats(...)`. MOBs have the same base/current split for `CharStats` (attributes, saves) and `CharState` (hp/mana/move), with `recoverCharStats()` / `recoverMaxState()`. Modify the base and call recover, or modify via an effect's `affect*` method — writing directly to the current stats is lost on the next recover.

Dispositions and senses are bitmasks in `PhyStats` (`IS_*`, `CAN_*`); query them through `CMLib.flags()` rather than testing bits.

### Ticking and threads

Timed behavior goes through `boolean tick(Tickable ticking, int tickID)` (`core/interfaces/Tickable`), scheduled by the thread engine (`core/threads/ServiceEngine`, via `CMLib.threads().startTickDown(...)`). The base tick is `CMProps.getTickMillis()` (4 seconds by default). MOBs tick themselves and forward to their effects and behaviors; returning `false` from `tick` unregisters the object. Ticks and player commands run on shared pool threads, so don't block them — in particular prefer `session.prompt(new InputCallback(...))` over the blocking `session.prompt/confirm/choose` calls.

### Abilities

`Abilities/` covers everything that can be invoked or can sit on an object as an effect: spells, prayers, chants, songs, skills, common (crafting/gathering) skills, diseases, poisons, traps, languages, and `Properties/` (`Prop_*` — builder-attached modifiers that work purely through `okMessage`/`executeMsg`/`affect*`). Class names are prefixed by kind (`Spell_`, `Prayer_`, `Chant_`, `Skill_`, `Thief_`, `Fighter_`, `Prop_`, …). `StdAbility.invoke(...)` does the common work (targeting, mana, proficiency); subclasses call `super.invoke`, build and send a `CMMsg`, then attach themselves with `beneficialAffect`/`maliciousAffect`. Which classes get which abilities at which level is declared in each `CharClasses/*` class through `CMLib.ableMapper()`.

### Commands

A player command is a class in `Commands/` extending `StdCommand`, declaring its words in `getAccessWords()` and implementing `execute(MOB mob, List<String> commands, int metaFlags)`; `securityCheck(mob)` gates admin commands.

### Database

`CMLib.database()` (`DatabaseEngine`, implemented by `core/database/DBInterface` delegating to the `*Loader` classes) is the only persistence path; SQL lives in those loaders and must stay portable across fakedb and real JDBC databases. Table and column names are deliberately cryptic (`CMCHAR`, `CMROOM`, `CMROIT`…; described in Core Topic 6 of `guides/Programming.html`).

The schema is versioned in `guides/database/changelist.json`; at boot `core/database/DDLValidator` creates or upgrades the database from it. A schema change means adding a new numbered entry there **and** updating the hand-maintained per-vendor files in the same directory (`fakedb.schema`, `fakedb2.schema`, `coffeemuddb*.sql`, `coffeemudibmdb2.sql`, `dropalltables.sql`).

### Data and docs that travel with code

- `coffeemud.ini` — all server settings, heavily commented; the reference for any `CMProps` value.
- `resources/` — runtime data: `help/*.ini` (help entries; a new command or ability needs one keyed by name), `skills/` (crafting recipes), `quests/`, `progs/` (MOBPROG scripts), `lists.ini`, `socials.txt`, `translation_en_TX.properties` / `parser_en_TX.properties` (localization).
- `guides/` — HTML manuals. `Programming.html` is the developer guide (message codes, stat fields, library map, per-object-type how-tos); `Scriptable.html` documents MOBPROG scripting.
- `CHANGES` — numbered, user-facing change list per build; new features get a line in the top block, and a `* Database Changed!` note when the schema changes.

## Conventions

- Tabs for indentation, braces on their own line (Allman), no space after `if`/`for`/`while`, `final` on every parameter and on locals where possible. Match the surrounding file exactly.
- Every file starts with the package, the standard import block, then the Apache 2.0 license comment with the author's copyright line.
- All player-visible strings go through `L("text @x1",arg)` (defined on the `Std*` base classes; `CMLib.lang().L(...)` in static contexts) so they can be translated; command words go through `I(...)`.
- Java 8 only: no `var`, records, switch expressions, text blocks, or post-8 library APIs, even though a newer JDK will compile them.
