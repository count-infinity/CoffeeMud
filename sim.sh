#!/bin/bash
# Combat simulator: boots the CoffeeMud engine with no map and no network
# services, then serves a local page for loading characters and sampling
# single combat actions.  Run from the CoffeeMud directory:
#
#   sh sim.sh                 # page on http://127.0.0.1:8765/, this computer only
#   sh sim.sh 9000            # another port
#   sh sim.sh lan             # also reachable from other computers on the network
#   sh sim.sh 9000 lan        # both
#   sh sim.sh 9000 192.168.0.5   # listen on one specific address
#
# There is no password, so only use "lan" on a network you trust.
#
# The sim keeps its own database and log under sim/data, so it never touches
# a real MUD's data.
#
# Full fights run on a simulated clock: a small Java agent (sim/agent) points
# every clock read in CoffeeMud's classes at a clock the sim moves forward
# four seconds per round.  It needs Java 9 or later; on Java 8 the sim still
# runs, moving only the engine's standard cooldown timestamps each round.  Any extra KEY=VALUE arguments override coffeemud.ini
# for this run only, the same as with mud.sh.
SIMPORT=8765
SIMBIND=127.0.0.1
if [ $# -gt 0 ] && [ "$1" -eq "$1" ] 2>/dev/null; then
	SIMPORT="$1"
	shift
fi
if [ $# -gt 0 ] && [ "${1#*=}" = "$1" ]; then
	case "$1" in
		lan|all|any) SIMBIND=0.0.0.0 ;;
		*) SIMBIND="$1" ;;
	esac
	shift
fi
mkdir -p sim/data/fakedb sim/characters
if [ ! -f sim/data/fakedb/fakedb.schema ]; then
	cp guides/database/fakedb.schema sim/data/fakedb/fakedb.schema
fi
# Lifetime combat counters on a player record don't belong to simulated fights,
# and would otherwise end up in any character saved from the sim.
SIMDISABLE="$(grep -m1 '^DISABLE=' coffeemud.ini | cut -d= -f2-)"
SIMDISABLE="${SIMDISABLE:+$SIMDISABLE, }COMBATSTATS"
# Build the clock agent when its source is newer than the jar.  It uses the copy
# of ASM inside the JDK, which has to be exported to it.
AGENTOPTS=""
JAVAMAJOR="$(java -version 2>&1 | sed -n 's/.*version "\([0-9]*\).*/\1/p' | head -1)"
if [ -n "$JAVAMAJOR" ] && [ "$JAVAMAJOR" -ge 9 ] 2>/dev/null; then
	EXPORT="--add-exports=java.base/jdk.internal.org.objectweb.asm=ALL-UNNAMED"
	AGENTJAR=sim/data/agent/simclock.jar
	if [ ! -f "$AGENTJAR" ] || [ -n "$(find sim/agent -name '*.java' -newer "$AGENTJAR")" ]; then
		rm -rf sim/data/agent && mkdir -p sim/data/agent/classes
		printf 'Premain-Class: simclock.SimClockAgent\n' > sim/data/agent/manifest.txt
		if javac -nowarn -encoding UTF-8 "$EXPORT" -d sim/data/agent/classes sim/agent/simclock/*.java \
		&& jar cfm "$AGENTJAR" sim/data/agent/manifest.txt -C sim/data/agent/classes .; then
			:
		else
			echo "Could not build the clock agent; fights will use the simple cooldown shift." >&2
			rm -f "$AGENTJAR"
		fi
	fi
	if [ -f "$AGENTJAR" ]; then
		AGENTOPTS="$EXPORT -javaagent:$AGENTJAR"
	fi
else
	echo "Java $JAVAMAJOR: the simulated clock needs Java 9 or later; fights will use the simple cooldown shift." >&2
fi
exec java $AGENTOPTS -classpath ".:./lib/js.jar:./lib/jzlib.jar" -Djava.awt.headless=true \
	com.planet_ink.coffee_mud.application.SimServer "CombatSim" \
	"SIMPORT=$SIMPORT" "SIMBIND=$SIMBIND" PORT=0 \
	RUNWEBSERVERS=false RUNSMTPSERVER=false RUNI3SERVER=false RUNCM1SERVER=false RUNIMC2CLIENT=false \
	"DBSERVICE=jdbc:fakedb:sim/data/fakedb" "LOGNAME=sim/data/sim" \
	SYSMSGS=FILE ERRMSGS=FILE WRNMSGS=FILE DBGMSGS=FILE "DISABLE=$SIMDISABLE" \
	"$@"
