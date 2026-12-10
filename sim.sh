#!/bin/bash
# Combat simulator: boots the CoffeeMud engine with no map and no network
# services, then serves a local page for loading characters and sampling
# single combat actions.  Run from the CoffeeMud directory:
#
#   sh sim.sh            # page on http://127.0.0.1:8765/
#   sh sim.sh 9000       # page on another port
#
# The sim keeps its own database and log under sim/data, so it never touches
# a real MUD's data.  Any extra KEY=VALUE arguments override coffeemud.ini
# for this run only, the same as with mud.sh.
SIMPORT=8765
if [ $# -gt 0 ] && [ "$1" -eq "$1" ] 2>/dev/null; then
	SIMPORT="$1"
	shift
fi
mkdir -p sim/data/fakedb sim/characters
if [ ! -f sim/data/fakedb/fakedb.schema ]; then
	cp guides/database/fakedb.schema sim/data/fakedb/fakedb.schema
fi
exec java -classpath ".:./lib/js.jar:./lib/jzlib.jar" -Djava.awt.headless=true \
	com.planet_ink.coffee_mud.application.SimServer "CombatSim" \
	"SIMPORT=$SIMPORT" PORT=0 \
	RUNWEBSERVERS=false RUNSMTPSERVER=false RUNI3SERVER=false RUNCM1SERVER=false RUNIMC2CLIENT=false \
	"DBSERVICE=jdbc:fakedb:sim/data/fakedb" "LOGNAME=sim/data/sim" \
	SYSMSGS=FILE ERRMSGS=FILE WRNMSGS=FILE DBGMSGS=FILE \
	"$@"
