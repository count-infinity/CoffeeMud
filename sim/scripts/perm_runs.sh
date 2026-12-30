#!/bin/sh
# each class alone against the real creatures with one spell made permanent: sh sim/scripts/perm_runs.sh "Thief Fighter" "0 S H F"   (sims up on 8771-8773)
for v in $2; do for w in $1; do
case $v in 0) P="";; S) P=Spell_Stoneskin;; H) P=Spell_Haste;; F) P=Spell_Frenzy=370;; HF) P=Spell_Haste,Spell_Frenzy=370;; HFS) P=Spell_Haste,Spell_Frenzy=370,Spell_Stoneskin;; esac
PERM=$P OUT=_p$v LEVELS=${LEVELS:-1,4,7,10,13,19,25,31,40,49,58,67,76,88} KINDS=${KINDS:-60} TRIALS=${TRIALS:-10} timeout 280 python3 sim/scripts/apart.py real $w | grep -E 'real|FAIL' | sed "s/^/$v /"
done; done
