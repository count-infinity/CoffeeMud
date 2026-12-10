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

- `application/SimServer` — entry point. `application/sim/SimWorld` — the two private rooms, character load/describe/edit/save, target building. `application/sim/SimSampler` — the sampling loop and the reset between samples. `application/sim/SimHttp` — JSON endpoints and the static page in `sim/ui/index.html`.
- These classes are loaded by the JVM's loader, not `CMClass`'s, so they may only touch game objects through the `interfaces` packages; casting to a concrete class from a scanned folder throws `ClassCastException`. Subclassing one (`StdBehavior`, `FakeSession`) is fine.
- Anything that calls `CMLib`/`CMClass` must run on a thread in the host's thread group (name starting with `0`); `SimHttp` handles every request on one such thread.
- No ticks happen in the sim. `SimSampler` rewinds both mobs before every sample (state, effects, item condition, and each skill's private fields by reflection) and vetoes death messages rather than letting anything die. Factory MOBs (`CMClass.getFactoryMOB()`) keep their experience when recycled, so the sim builds characters on `CMClass.getMOB("StdMOB")`.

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
