package com.planet_ink.coffee_mud.application.sim;
import com.planet_ink.coffee_mud.core.interfaces.*;
import com.planet_ink.coffee_mud.core.*;
import com.planet_ink.coffee_mud.core.collections.*;
import com.planet_ink.coffee_mud.Abilities.interfaces.*;
import com.planet_ink.coffee_mud.Areas.interfaces.*;
import com.planet_ink.coffee_mud.Behaviors.StdBehavior;
import com.planet_ink.coffee_mud.Behaviors.interfaces.*;
import com.planet_ink.coffee_mud.CharClasses.interfaces.*;
import com.planet_ink.coffee_mud.Commands.interfaces.*;
import com.planet_ink.coffee_mud.Common.interfaces.*;
import com.planet_ink.coffee_mud.Exits.interfaces.*;
import com.planet_ink.coffee_mud.Items.interfaces.*;
import com.planet_ink.coffee_mud.Libraries.interfaces.*;
import com.planet_ink.coffee_mud.Locales.interfaces.*;
import com.planet_ink.coffee_mud.MOBS.interfaces.*;
import com.planet_ink.coffee_mud.Races.interfaces.*;
import com.planet_ink.coffee_mud.application.sim.SimWorld.SimException;

import java.lang.reflect.Field;
import java.util.*;

/*
Copyright 2026 Count Infinity

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

	   http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
*/
/**
 * Runs whole fights, round by round, many times over, and reports who won,
 * how long it took, and where the damage came from.
 *
 * A round is one call to each fighter's own tick, exactly what the game's
 * thread engine does every four seconds: attacks, effects counting down,
 * damage over time, regeneration, queued commands and AI all happen inside
 * it.  The order the two fighters act in is chosen at random each round.
 *
 * The engine keeps cooldowns as wall-clock timestamps, and here a round
 * takes a millisecond rather than four seconds.  So after every round each
 * skill's cooldown and last-used timestamps are moved back by one round's
 * worth of time, which lets them expire on schedule.  Ad-hoc timers that
 * individual skills keep for themselves are not moved.
 *
 * Every fight starts from the same frozen state (see SimSampler), and death
 * is vetoed and recorded rather than allowed to happen.
 *
 * @author Count Infinity
 */
public class SimFight extends SimSampler
{
	protected static final int		MAX_TRIALS			= 20000;
	protected static final int		MAX_ROUNDS			= 1000;
	protected static final long		MAX_FIGHT_MILLIS	= 120000;
	protected static final int		MAX_LOG_LINES		= 600;
	/** The AI modes of the engine's CombatAbilities behavior that may be put on a character. */
	protected static final String[]	AI_MODES			= { "RANDOM", "OFFENSIVE", "DEFENSIVE", "MIXEDOFFENSIVE", "MIXEDDEFENSIVE" };

	protected final Map<Class<?>, Field> clockFields = new HashMap<Class<?>, Field>();
	protected java.lang.reflect.Method	nextCastGet	= null;
	protected java.lang.reflect.Method	nextCastSet	= null;

	public SimFight(final SimWorld world)
	{
		super(world);
	}

	/**
	 * Watches a fight from the arena and keeps the books for one fight at a time.
	 */
	public static class FightProbe extends StdBehavior
	{
		public MOB		hero		= null;
		public MOB		foe			= null;
		public boolean	active		= false;
		public int		round		= 0;
		public MOB		firstDead	= null;
		public boolean	killCounted	= false;
		public boolean	killSwingCounted	= false;
		public long		dealt		= 0;
		public long		taken		= 0;
		public long		healed		= 0;
		public int		heroSwings	= 0;
		public int		heroHits	= 0;
		public int		foeSwings	= 0;
		public int		foeHits		= 0;
		public long		classFumbles	= 0;
		public final Map<String, long[]>	dealtBy		= new TreeMap<String, long[]>();
		public final Map<String, long[]>	takenBy		= new TreeMap<String, long[]>();
		public final Map<String, int[]>		heroUses	= new TreeMap<String, int[]>();
		public final Map<String, int[]>		foeUses		= new TreeMap<String, int[]>();
		protected final Set<String>			usedThisRound	= new HashSet<String>();
		public List<String>					log			= null;

		@Override
		public String ID()
		{
			return "SimFightProbe";
		}

		public void startFight(final boolean keepLog)
		{
			active=false;
			round=0;
			firstDead=null;
			killCounted=false;
			killSwingCounted=false;
			dealt=0;
			taken=0;
			healed=0;
			heroSwings=0;
			heroHits=0;
			foeSwings=0;
			foeHits=0;
			usedThisRound.clear();
			log=keepLog?new ArrayList<String>():null;
		}

		public void startRound(final int r)
		{
			round=r;
			usedThisRound.clear();
		}

		protected static void add(final Map<String,long[]> m, final String key, final long amount)
		{
			long[] v=m.get(key);
			if(v==null)
			{
				v=new long[2];
				m.put(key,v);
			}
			v[0]++;
			v[1]+=amount;
		}

		protected static String toolName(final CMMsg msg)
		{
			if(msg.tool()==null)
				return "(nothing)";
			if(msg.tool() instanceof Ability)
				return msg.tool().ID();
			return SimWorld.plain(msg.tool().name());
		}

		protected void used(final MOB who, final Map<String,int[]> uses, final CMMsg msg)
		{
			if(!(msg.tool() instanceof Ability))
				return;
			final Ability A=(Ability)msg.tool();
			if(who.fetchAbility(A.ID())==null)
				return;
			final String key=(who==hero?"h:":"f:")+A.ID();
			if(!usedThisRound.add(key))
				return;
			int[] c=uses.get(A.ID());
			if(c==null)
			{
				c=new int[1];
				uses.put(A.ID(),c);
			}
			c[0]++;
		}

		protected void logLine(final CMMsg msg)
		{
			if((log==null)||(log.size()>=MAX_LOG_LINES))
				return;
			String text;
			if(msg.source()==hero)
				text=msg.sourceMessage();
			else
			if(msg.target()==hero)
				text=msg.targetMessage();
			else
				text=msg.othersMessage();
			if((text==null)||(text.trim().length()==0))
				return;
			try
			{
				text=CMLib.coffeeFilter().fullOutFilter(null,hero,msg.source(),msg.target(),msg.tool(),text,false);
			}
			catch(final Exception e)
			{
			}
			text=tidy(text,hero,foe);
			if(text.length()>0)
				log.add(round+"\t"+text);
		}

		@Override
		public boolean okMessage(final Environmental host, final CMMsg msg)
		{
			if(active)
				SimWorld.classHeals(msg);
			if(active&&(!SimWorld.classAllows(hero,msg)))
			{
				classFumbles++;
				return false;
			}
			if(((msg.sourceMinor()==CMMsg.TYP_DEATH)||(msg.targetMinor()==CMMsg.TYP_DEATH)||(msg.othersMinor()==CMMsg.TYP_DEATH))
			&&((msg.source()==hero)||(msg.source()==foe)))
			{
				if(firstDead==null)
					firstDead=msg.source();
				return false;
			}
			return super.okMessage(host,msg);
		}

		@Override
		public void executeMsg(final Environmental host, final CMMsg msg)
		{
			super.executeMsg(host,msg);
			if(!active)
				return;
			logLine(msg);
			if(firstDead!=null)
			{
				// The engine raises the death while the killing hit is still
				// being handled, so that hit can arrive here after the death.
				// Count it, and nothing after it.
				if((!killCounted)
				&&(msg.targetMinor()==CMMsg.TYP_DAMAGE)
				&&(msg.target()==firstDead)
				&&(msg.value()>0))
				{
					killCounted=true;
					countDamage(msg);
				}
				// its swing arrives last of all, since the hit happens inside it
				if((!killSwingCounted)
				&&(msg.targetMinor()==CMMsg.TYP_WEAPONATTACK)
				&&(msg.target()==firstDead))
				{
					killSwingCounted=true;
					countSwing(msg);
				}
				return;
			}
			if(msg.source()==hero)
				used(hero,heroUses,msg);
			else
			if(msg.source()==foe)
				used(foe,foeUses,msg);
			if(msg.targetMinor()==CMMsg.TYP_WEAPONATTACK)
				countSwing(msg);
			if((msg.targetMinor()==CMMsg.TYP_DAMAGE)&&(msg.value()>0))
				countDamage(msg);
			else
			if((msg.targetMinor()==CMMsg.TYP_HEALING)&&(msg.target()==hero))
				healed+=Math.max(0,msg.value());
		}

		protected void countSwing(final CMMsg msg)
		{
			if((msg.source()==hero)&&(msg.target()==foe))
				heroSwings++;
			else
			if((msg.source()==foe)&&(msg.target()==hero))
				foeSwings++;
		}

		protected void countDamage(final CMMsg msg)
		{
			{
				if(msg.target()==foe)
				{
					dealt+=msg.value();
					add(dealtBy,toolName(msg),msg.value());
					if((msg.source()==hero)&&(msg.tool() instanceof Weapon))
						heroHits++;
				}
				else
				if(msg.target()==hero)
				{
					taken+=msg.value();
					add(takenBy,toolName(msg),msg.value());
					if((msg.source()==foe)&&(msg.tool() instanceof Weapon))
						foeHits++;
				}
			}
		}
	}

	/**
	 * Moves a mob's skill timers back by the given time, as if that much time
	 * had passed: each ability's next-allowed-use time, and the last-used
	 * stamp the engine reads for recast delays and proficiency gains.
	 * @param M the mob
	 * @param millis how much time has passed
	 */
	protected void passTime(final MOB M, final long millis)
	{
		for(final Enumeration<Ability> a=M.abilities();a.hasMoreElements();)
			passTime(a.nextElement(),millis);
		for(final Enumeration<Ability> a=M.effects();a.hasMoreElements();)
			passTime(a.nextElement(),millis);
	}

	protected void passTime(final Ability A, final long millis)
	{
		if(A==null)
			return;
		if(nextCastGet==null)
		{
			// take the base class's declaration; invoking it still runs each subclass's override
			for(Class<?> c=A.getClass();(c!=null)&&(c!=Object.class);c=c.getSuperclass())
			{
				try
				{
					final java.lang.reflect.Method g=c.getDeclaredMethod("getTimeOfNextCast");
					final java.lang.reflect.Method s=c.getDeclaredMethod("setTimeOfNextCast",long.class);
					g.setAccessible(true);
					s.setAccessible(true);
					nextCastGet=g;
					nextCastSet=s;
				}
				catch(final Exception e)
				{
				}
			}
		}
		if((nextCastGet!=null)&&nextCastGet.getDeclaringClass().isInstance(A))
		{
			// the getter and setter are overridden by every ability that keeps a
			// cooldown, wherever it keeps it, so call them rather than read fields
			try
			{
				final long next=((Long)nextCastGet.invoke(A)).longValue();
				if(next>0)
					nextCastSet.invoke(A,Long.valueOf(next-millis));
			}
			catch(final Exception e)
			{
			}
		}
		Field f=clockFields.get(A.getClass());
		if((f==null)&&(!clockFields.containsKey(A.getClass())))
		{
			for(Class<?> c=A.getClass();(c!=null)&&(c!=Object.class)&&(f==null);c=c.getSuperclass())
			{
				try
				{
					f=c.getDeclaredField("lastCastHelp");
					f.setAccessible(true);
				}
				catch(final Exception e)
				{
					f=null;
				}
			}
			clockFields.put(A.getClass(),f);
		}
		if(f!=null)
		{
			try
			{
				final long last=f.getLong(A);
				if(last>0)
					f.setLong(A,last-millis);
			}
			catch(final Exception e)
			{
			}
		}
	}

	protected static boolean down(final MOB M, final FightProbe probe)
	{
		return (probe.firstDead==M)||(M.curState().getHitPoints()<=0)||M.amDead()||M.amDestroyed();
	}

	protected static Behavior addAI(final MOB M, final String mode)
	{
		final Behavior B=CMClass.getBehavior("CombatAbilities");
		if(B==null)
			return null;
		B.setParms(mode+" NOSTAT NOCOMBATSTAT");
		M.addBehavior(B);
		return B;
	}

	protected static void addTally(final Map<String,long[]> into, final Map<String,long[]> from)
	{
		for(final Map.Entry<String,long[]> e : from.entrySet())
		{
			long[] v=into.get(e.getKey());
			if(v==null)
			{
				v=new long[2];
				into.put(e.getKey(),v);
			}
			v[0]+=e.getValue()[0];
			v[1]+=e.getValue()[1];
		}
	}

	protected static Object[] tallyTable(final Map<String,long[]> tally, final long total, final int fights)
	{
		final List<Map.Entry<String,long[]>> rows=new ArrayList<Map.Entry<String,long[]>>(tally.entrySet());
		Collections.sort(rows,new Comparator<Map.Entry<String,long[]>>()
		{
			@Override
			public int compare(final Map.Entry<String,long[]> o1, final Map.Entry<String,long[]> o2)
			{
				return Long.compare(o2.getValue()[1],o1.getValue()[1]);
			}
		});
		final List<Object> out=new ArrayList<Object>();
		for(final Map.Entry<String,long[]> e : rows)
		{
			final MiniJSON.JSONObject t=SimWorld.obj();
			t.put("source",e.getKey());
			t.put("hitsPerFight",round1(e.getValue()[0]/(double)Math.max(1,fights)));
			t.put("mean",round1(e.getValue()[1]/(double)Math.max(1,e.getValue()[0])));
			t.put("perFight",round1(e.getValue()[1]/(double)Math.max(1,fights)));
			t.put("share",pct(e.getValue()[1],total));
			out.add(t);
		}
		return SimWorld.arr(out);
	}

	protected static Object[] useTable(final Map<String,int[]> uses, final int fights, final long rounds)
	{
		final List<Map.Entry<String,int[]>> rows=new ArrayList<Map.Entry<String,int[]>>(uses.entrySet());
		Collections.sort(rows,new Comparator<Map.Entry<String,int[]>>()
		{
			@Override
			public int compare(final Map.Entry<String,int[]> o1, final Map.Entry<String,int[]> o2)
			{
				return o2.getValue()[0]-o1.getValue()[0];
			}
		});
		final List<Object> out=new ArrayList<Object>();
		for(final Map.Entry<String,int[]> e : rows)
		{
			final MiniJSON.JSONObject t=SimWorld.obj();
			final Ability A=CMClass.getAbility(e.getKey());
			t.put("id",e.getKey());
			t.put("name",(A==null)?e.getKey():A.name());
			t.put("perFight",round1(e.getValue()[0]/(double)Math.max(1,fights)));
			t.put("roundsPct",pct(e.getValue()[0],rounds));
			out.add(t);
		}
		return SimWorld.arr(out);
	}

	protected static List<String> lines(final MiniJSON.JSONObject o, final String key)
	{
		final List<String> out=new ArrayList<String>();
		// one string with a line each, or a list of lines
		final Object v=((o!=null)&&o.containsKey(key))?o.get(key):null;
		final String text;
		if(v instanceof Object[])
		{
			final StringBuilder b=new StringBuilder();
			for(final Object x : (Object[])v)
				b.append(x).append('\n');
			text=b.toString();
		}
		else
			text=SimWorld.str(o,key,"");
		for(final String line : text.split("\n"))
		{
			String s=line.trim();
			if(s.startsWith("#"))
				continue;
			out.add(s);
		}
		while((out.size()>0)&&(out.get(out.size()-1).length()==0))
			out.remove(out.size()-1);
		return out;
	}

	/**
	 * Runs a batch of fights.
	 * @param req attacker (character id), target (spec), tactics, foeAI, rearm (pick up a weapon knocked from the hand, on unless false), setup, trials, maxRounds
	 * @return the results as json
	 * @throws SimException if the request can't be run
	 */
	public MiniJSON.JSONObject fight(final MiniJSON.JSONObject req) throws SimException
	{
		final MOB hero=world.getChar(SimWorld.str(req,"attacker",""));
		final MiniJSON.JSONObject targetSpec=SimWorld.sub(req,"target");
		if(targetSpec==null)
			throw new SimException("No target given.");
		final MiniJSON.JSONObject setup=SimWorld.sub(req,"setup");
		final MiniJSON.JSONObject tactics=SimWorld.sub(req,"tactics");
		final int trials=Math.max(1,Math.min(SimWorld.num(req,"trials",200),MAX_TRIALS));
		final int maxRounds=Math.max(1,Math.min(SimWorld.num(req,"maxRounds",100),MAX_ROUNDS));
		final String plan=SimWorld.str(tactics,"plan","attack");
		final String aiMode=SimWorld.str(tactics,"aiMode","RANDOM").toUpperCase();
		final List<String> opener=lines(tactics,"opener");
		final List<String> rotation=lines(tactics,"rotation");
		final boolean foeAI=SimWorld.bool(req,"foeAI",false);
		final boolean rearm=SimWorld.bool(req,"rearm",true);
		final Room arena=world.arena();
		final long roundMillis=CMProps.getTickMillis();

		if(plan.equals("ai")&&(!Arrays.asList(AI_MODES).contains(aiMode)))
			throw new SimException("Unknown AI mode '"+aiMode+"'.");
		if(plan.equals("rotation")&&(rotation.size()==0))
			throw new SimException("The rotation is empty. Give it at least one command, or a blank line for plain attacks.");
		if((!plan.equals("attack"))&&(!plan.equals("ai"))&&(!plan.equals("rotation")))
			throw new SimException("Unknown tactics '"+plan+"'.");

		final boolean targetIsChar=SimWorld.str(targetSpec,"kind","generic").equals("character");
		final MOB foe;
		if(targetIsChar)
		{
			foe=world.getChar(SimWorld.str(targetSpec,"id",""));
			if(foe==hero)
				throw new SimException("A character can't fight itself. Load a second copy to use as the target.");
		}
		else
			foe=world.buildTarget(targetSpec);

		final FightProbe probe=new FightProbe();
		final List<String> warnings=new ArrayList<String>();
		final Stash stashA=new Stash(hero);
		final Stash stashT=new Stash(foe);
		Baseline baseA=null;
		Baseline baseT=null;
		Behavior heroAI=null;
		Behavior foeBrain=null;
		final int heroWimp=hero.getWimpHitPoint();
		final int foeWimp=foe.getWimpHitPoint();
		int setAside=0;
		// every fight starts at the same simulated moment, and each round moves
		// the clock on by one tick; without the agent, cooldowns are shifted instead
		final boolean simClock=SimTime.available();
		final long startTime=System.currentTimeMillis();
		if(simClock)
			SimTime.start(startTime);
		try
		{
			arena.bringMobHere(hero,false);
			if(targetIsChar)
				arena.bringMobHere(foe,false);
			SimWorld.settleEquipment(hero);
			if(targetIsChar)
				SimWorld.settleEquipment(foe);
			hero.setWimpHitPoint(0);
			foe.setWimpHitPoint(0);
			SimWorld.recover(hero);
			hero.resetToMaxState();
			SimWorld.recover(foe);
			foe.resetToMaxState();
			if(SimWorld.bool(req,"lightPack",true))
			{
				if(stashA.take())
					setAside=stashA.items.size();
				if(targetIsChar)
					stashT.take();
			}
			if(plan.equals("ai"))
				heroAI=addAI(hero,aiMode);
			if(foeAI)
			{
				foeBrain=addAI(foe,"RANDOM");
				if(foe.numAbilities()==0)
					warnings.add(foe.Name()+" knows no skills, so letting it use them changes nothing.");
			}
			CMLib.awards().giveAutoProperties(hero,false);
			CMLib.awards().giveAutoProperties(foe,false);
			SimWorld.recover(hero);
			hero.resetToMaxState();
			SimWorld.recover(foe);
			foe.resetToMaxState();

			final Set<Ability> roomEffects=Collections.newSetFromMap(new IdentityHashMap<Ability, Boolean>());
			for(final Enumeration<Ability> a=arena.effects();a.hasMoreElements();)
				roomEffects.add(a.nextElement());
			baseA=new Baseline(hero);
			baseT=new Baseline(foe);
			freeze(baseA,baseT,roomEffects);
			final String before=fingerprint(hero);
			final MiniJSON.JSONObject heroSheet=SimWorld.sheet(hero);
			final MiniJSON.JSONObject foeDesc=SimWorld.describeTarget(foe);

			probe.hero=hero;
			probe.foe=foe;
			arena.addBehavior(probe);

			final String targetWord;
			{
				final List<String> words=CMParms.parse(foe.name());
				targetWord=(words.size()==0)?foe.name():words.get(words.size()-1);
			}
			final Random order=new Random();

			int done=0;
			int wins=0;
			int losses=0;
			int timeouts=0;
			int stalls=0;
			long totalRounds=0;
			long winRounds=0;
			long dealtAll=0;
			long takenAll=0;
			long healedAll=0;
			long heroSwings=0;
			long heroHits=0;
			long foeSwings=0;
			long foeHits=0;
			long hpLeftPctOnWin=0;
			long manaUsed=0;
			long moveUsed=0;
			long foeHpLeftPctOnLoss=0;
			final int[] winLengths=new int[trials];
			final double[] fightRates=new double[trials];
			int numWinLengths=0;
			final Map<String,long[]> dealtBy=new TreeMap<String,long[]>();
			final Map<String,long[]> takenBy=new TreeMap<String,long[]>();
			final Map<String,int[]> heroUses=new TreeMap<String,int[]>();
			final Map<String,int[]> foeUses=new TreeMap<String,int[]>();
			List<String> sampleLog=null;
			String sampleOutcome="";
			final long start=System.currentTimeMillis();
			for(int t=0;t<trials;t++)
			{
				if(((System.currentTimeMillis()-start)>MAX_FIGHT_MILLIS))
				{
					warnings.add("Stopped after "+done+" of "+trials+" fights: the run hit the "+(MAX_FIGHT_MILLIS/1000)+" second limit.");
					break;
				}
				if(simClock)
					SimTime.set(startTime);
				freeze(baseA,baseT,roomEffects);
				hero.clearCommandQueue();
				foe.clearCommandQueue();
				hero.setActions(0);
				foe.setActions(0);
				probe.dealtBy.clear();
				probe.takenBy.clear();
				probe.heroUses.clear();
				probe.foeUses.clear();
				probe.startFight(t==0);
				applySetup(setup,hero,foe);
				final int mana0=hero.curState().getMana();
				final int move0=hero.curState().getMovement();

				final Item inHand=hero.fetchWieldedItem();
				probe.active=true;
				probe.startRound(0);
				for(final String line : opener)
				{
					if(line.length()==0)
						continue;
					if(line.equalsIgnoreCase("wait"))
					{
						// one tick passes before the fight: what an ability notices at its
						// tick, such as Sneak Attack seeing that its owner is hidden, needs it
						hero.tick(hero,Tickable.TICKID_MOB);
						if(simClock)
							SimTime.advance(roundMillis);
						else
							passTime(hero,roundMillis);
						continue;
					}
					hero.doCommand(CMParms.parse(line.replace("$t",targetWord)),0);
					if(down(hero,probe)||down(foe,probe))
						break;
				}
				if((!down(hero,probe))&&(!down(foe,probe))
				&&((hero.getVictim()!=foe)||(foe.getVictim()!=hero)))
				{
					hero.setVictim(foe);
					foe.setVictim(hero);
					hero.setRangeToTarget(0);
					foe.setRangeToTarget(0);
				}
				int round=0;
				int rotationAt=0;
				boolean stalled=false;
				while((!down(hero,probe))&&(!down(foe,probe))&&(round<maxRounds))
				{
					if((hero.getVictim()==null)&&(foe.getVictim()==null))
					{
						stalled=true;
						break;
					}
					round++;
					probe.startRound(round);
					// disarmed: pick it up and wield it again, like the helper scripts do
					if(rearm&&(inHand!=null)&&(hero.fetchWieldedItem()==null)
					&&(inHand.owner()==arena)&&(hero.commandQueSize()==0))
					{
						hero.enqueCommand(new XVector<String>("GET",inHand.name()),0,0);
						hero.enqueCommand(new XVector<String>("WIELD",inHand.name()),0,0);
					}
					if(plan.equals("rotation")&&(hero.commandQueSize()==0)&&hero.isInCombat())
					{
						final String line=rotation.get(rotationAt % rotation.size()).replace("$t",targetWord);
						rotationAt++;
						if(line.length()>0)
							hero.enqueCommand(CMParms.parse(line),0,0);
					}
					final boolean heroFirst=order.nextBoolean();
					final MOB first=heroFirst?hero:foe;
					final MOB second=heroFirst?foe:hero;
					first.tick(first,Tickable.TICKID_MOB);
					if((!down(hero,probe))&&(!down(foe,probe)))
						second.tick(second,Tickable.TICKID_MOB);
					if(simClock)
						SimTime.advance(roundMillis);
					else
					{
						passTime(hero,roundMillis);
						passTime(foe,roundMillis);
					}
				}
				probe.active=false;
				done++;
				totalRounds+=round;
				final boolean heroDown=(probe.firstDead==hero)||((probe.firstDead==null)&&down(hero,probe));
				final boolean foeDown=(probe.firstDead==foe)||((probe.firstDead==null)&&(!heroDown)&&down(foe,probe));
				String outcome;
				if(foeDown)
				{
					wins++;
					winRounds+=round;
					winLengths[numWinLengths++]=Math.max(round,0);
					hpLeftPctOnWin+=Math.round(100.0*Math.max(0,hero.curState().getHitPoints())/Math.max(1,hero.maxState().getHitPoints()));
					outcome=hero.Name()+" won in "+round+" round"+(round==1?"":"s")+".";
				}
				else
				if(heroDown)
				{
					losses++;
					foeHpLeftPctOnLoss+=Math.round(100.0*Math.max(0,foe.curState().getHitPoints())/Math.max(1,foe.maxState().getHitPoints()));
					outcome=hero.Name()+" lost in round "+round+".";
				}
				else
				if(stalled)
				{
					stalls++;
					outcome="The fight stopped after round "+round+": neither side was fighting any more.";
				}
				else
				{
					timeouts++;
					outcome="No winner after "+maxRounds+" rounds.";
				}
				if(round>0)
					fightRates[done-1]=probe.dealt/(double)round;
				else
					fightRates[done-1]=probe.dealt;
				dealtAll+=probe.dealt;
				takenAll+=probe.taken;
				healedAll+=probe.healed;
				heroSwings+=probe.heroSwings;
				heroHits+=probe.heroHits;
				foeSwings+=probe.foeSwings;
				foeHits+=probe.foeHits;
				manaUsed+=Math.max(0,mana0-hero.curState().getMana());
				moveUsed+=Math.max(0,move0-hero.curState().getMovement());
				addTally(dealtBy,probe.dealtBy);
				addTally(takenBy,probe.takenBy);
				for(final Map.Entry<String,int[]> e : probe.heroUses.entrySet())
				{
					int[] c=heroUses.get(e.getKey());
					if(c==null)
						heroUses.put(e.getKey(),c=new int[1]);
					c[0]+=e.getValue()[0];
				}
				for(final Map.Entry<String,int[]> e : probe.foeUses.entrySet())
				{
					int[] c=foeUses.get(e.getKey());
					if(c==null)
						foeUses.put(e.getKey(),c=new int[1]);
					c[0]+=e.getValue()[0];
				}
				if(probe.log!=null)
				{
					sampleLog=probe.log;
					sampleOutcome=outcome;
					probe.log=null;
				}
			}
			final long elapsed=System.currentTimeMillis()-start;
			freeze(baseA,baseT,roomEffects);
			warnings.addAll(baseA.warned);
			warnings.addAll(baseT.warned);
			for(final Baseline B : new Baseline[]{baseA,baseT})
			{
				for(final Map.Entry<String,int[]> e : B.lost.entrySet())
				{
					warnings.add(B.mob.Name()+"'s "+e.getKey()+" was destroyed in "+pct(e.getValue()[0],Math.max(1,done))+"% of fights. "
						+"The rest of that one went on without it; the next started with a fresh copy.");
				}
			}
			final String after=fingerprint(hero);
			if(!after.equals(before))
				warnings.add("The character did not return to its starting state. Before: "+before+". After: "+after+".");
			if(done>0)
			{
				if(stalls*5>done)
					warnings.add("In "+pct(stalls,done)+"% of fights both sides stopped fighting. An opener that doesn't start combat, or a skill that ends it, can cause this.");
				if(timeouts*5>done)
					warnings.add("In "+pct(timeouts,done)+"% of fights nobody won within "+maxRounds+" rounds. Raise the round limit if that is too short.");
			}

			final MiniJSON.JSONObject out=SimWorld.obj();
			out.put("kind","fight");
			out.put("fights",Integer.valueOf(done));
			out.put("elapsedMs",Long.valueOf(elapsed));
			out.put("setAside",Integer.valueOf(setAside));
			out.put("clock",simClock?"simulated":"shifted");
			out.put("attacker",hero.Name());
			out.put("attackerSheet",heroSheet);
			out.put("target",foeDesc);
			String label;
			if(plan.equals("ai"))
				label="engine AI ("+aiMode.toLowerCase()+")";
			else
			if(plan.equals("rotation"))
				label="rotation of "+rotation.size();
			else
				label="auto-attack";
			if(opener.size()>0)
				label="opener + "+label;
			out.put("tacticsLabel",label);
			out.put("winPct",pct(wins,done));
			// 95% margins of error, so two runs can be told apart from noise
			final double p=wins/(double)Math.max(1,done);
			out.put("winPctMargin",round1(100.0*1.96*Math.sqrt(p*(1.0-p)/Math.max(1,done))));
			out.put("lossPct",pct(losses,done));
			out.put("timeoutPct",pct(timeouts,done));
			out.put("stallPct",pct(stalls,done));
			out.put("meanRounds",round1(totalRounds/(double)Math.max(1,done)));
			out.put("meanWinRounds",round1(winRounds/(double)Math.max(1,wins)));
			final MiniJSON.JSONObject winDist=distribution(Arrays.copyOf(winLengths,numWinLengths));
			out.put("winRounds",winDist);
			out.put("meanWinRoundsMargin",round1((numWinLengths<2)?0.0:1.96*SimWorld.dbl(winDist,"sd",0)/Math.sqrt(numWinLengths)));
			out.put("dealtPerRound",round1(dealtAll/(double)Math.max(1,totalRounds)));
			{
				// 95% margin of damage per round, from how much it varied fight to fight
				double mean=0;
				for(int i=0;i<done;i++)
					mean+=fightRates[i];
				mean/=Math.max(1,done);
				double var=0;
				for(int i=0;i<done;i++)
					var+=(fightRates[i]-mean)*(fightRates[i]-mean);
				final double sd=(done<2)?0:Math.sqrt(var/(done-1));
				out.put("dealtPerRoundMargin",round1((done<2)?0:1.96*sd/Math.sqrt(done)));
			}
			out.put("takenPerRound",round1(takenAll/(double)Math.max(1,totalRounds)));
			out.put("dealtPerFight",round1(dealtAll/(double)Math.max(1,done)));
			out.put("takenPerFight",round1(takenAll/(double)Math.max(1,done)));
			out.put("healedPerFight",round1(healedAll/(double)Math.max(1,done)));
			out.put("heroHitPct",pct(heroHits,heroSwings));
			out.put("heroSwingsPerRound",round1(heroSwings/(double)Math.max(1,totalRounds)));
			out.put("foeHitPct",pct(foeHits,foeSwings));
			out.put("hpLeftOnWinPct",round1(hpLeftPctOnWin/(double)Math.max(1,wins)));
			out.put("foeHpLeftOnLossPct",round1(foeHpLeftPctOnLoss/(double)Math.max(1,losses)));
			out.put("manaPerFight",round1(manaUsed/(double)Math.max(1,done)));
			out.put("movePerFight",round1(moveUsed/(double)Math.max(1,done)));
			out.put("dealtBy",tallyTable(dealtBy,dealtAll,done));
			out.put("takenBy",tallyTable(takenBy,takenAll,done));
			out.put("heroUses",useTable(heroUses,done,totalRounds));
			out.put("classFumblesPerFight",round1((done==0)?0.0:(probe.classFumbles/(double)done)));
			out.put("foeUses",useTable(foeUses,done,totalRounds));
			final List<Object> logOut=new ArrayList<Object>();
			if(sampleLog!=null)
			{
				for(final String l : sampleLog)
				{
					final int tab=l.indexOf('\t');
					final MiniJSON.JSONObject e=SimWorld.obj();
					e.put("round",Integer.valueOf(CMath.s_int(l.substring(0,tab))));
					e.put("text",l.substring(tab+1));
					logOut.add(e);
				}
			}
			out.put("sampleLog",SimWorld.arr(logOut));
			out.put("sampleOutcome",sampleOutcome);
			out.put("warnings",SimWorld.arr(warnings));
			return out;
		}
		finally
		{
			if(simClock)
			{
				SimTime.set(startTime);
				SimTime.stop();
			}
			probe.active=false;
			arena.delBehavior(probe);
			if(heroAI!=null)
				hero.delBehavior(heroAI);
			if(foeBrain!=null)
				foe.delBehavior(foeBrain);
			hero.clearCommandQueue();
			hero.makePeace(true);
			if(baseA!=null)
				stashA.follow(baseA.replaced);
			if(baseT!=null)
				stashT.follow(baseT.replaced);
			stashA.giveBack();
			stashT.giveBack();
			hero.setWimpHitPoint(heroWimp);
			world.lobby().bringMobHere(hero,false);
			if(targetIsChar)
			{
				foe.clearCommandQueue();
				foe.makePeace(true);
				foe.setWimpHitPoint(foeWimp);
				world.lobby().bringMobHere(foe,false);
				SimWorld.recover(foe);
				foe.resetToMaxState();
			}
			else
				foe.destroy();
			SimWorld.recover(hero);
			hero.resetToMaxState();
		}
	}
}
