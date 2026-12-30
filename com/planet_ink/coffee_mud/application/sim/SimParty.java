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

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
 * Runs whole fights between a group of characters and one or more mobs.
 *
 * The characters are grouped the way the game groups them, as followers of
 * the first one, so songs, group prayers and anything else that looks for
 * "my group" finds them.  Every round each fighter still standing gets one
 * tick, in a random order, exactly as in a one-on-one fight (see SimFight).
 *
 * Each character has its own tactics.  Besides plain attacks, a fixed
 * rotation and the engine's own AI, a character can follow rules, which are
 * the triggers a player sets up in a client: one per line, a condition, a
 * colon and a command, tried from the top each round the character is free
 * to act.
 *
 * <pre>
 * lowest &lt; 50 : pray "cure serious wounds" $lowest
 * self missing Armor : sing armor
 * foe &lt; 20 &amp; mana &gt; 10 : cast "magic missile" $t
 * once : trip $t
 * always : kick $t
 * </pre>
 *
 * A fighter whose hit points run out is taken out of the room for the rest
 * of that fight; death itself is vetoed and recorded, as everywhere in the
 * sim.  Mobs start on the first character and, when their victim drops,
 * turn on a random survivor.
 *
 * @author Count Infinity
 */
public class SimParty extends SimFight
{
	protected static final int		MAX_MEMBERS	= 6;
	protected static final int		MAX_FOES	= 5;
	protected static final String[]	FOE_TAGS	= { "alpha", "beta", "gamma", "delta", "epsilon" };

	public SimParty(final SimWorld world)
	{
		super(world);
	}

	/** One test inside a rule's condition. */
	protected static class Cond
	{
		String	kind	= "always";	// always, once, hp, mana, missing, has
		String	who		= "self";
		char	op		= '<';
		double	value	= 0;
		String	effect	= "";
	}

	/** One rule: every test must hold for the command to be given. */
	protected static class Rule
	{
		final List<Cond>	conds	= new ArrayList<Cond>();
		String				command	= "";
		String				text	= "";
		boolean				once	= false;
	}

	/** One character in the group, its tactics, and its running totals. */
	protected static class Member
	{
		MOB					mob;
		String				plan		= "attack";
		String				aiMode		= "RANDOM";
		List<String>		opener		= new ArrayList<String>();
		List<String>		rotation	= new ArrayList<String>();
		final List<Rule>	rules		= new ArrayList<Rule>();
		final List<String>	effects		= new ArrayList<String>();
		Behavior			ai			= null;
		int					wimp		= 0;
		MOB					wasFollowing= null;
		Stash				stash		= null;
		Baseline			base		= null;
		int					rotationAt	= 0;
		int					startHp		= 100;	// percent of full, when the fight starts
		int					startMana	= 100;
		int					petTries	= 1;	// summons again, up to this often, while what came is below his own level
		long				petCasts	= 0;
		final Set<Rule>		fired		= Collections.newSetFromMap(new IdentityHashMap<Rule, Boolean>());
		int					mana0		= 0;
		int					move0		= 0;
		// totals over every fight
		long				dealt		= 0;
		long				taken		= 0;
		long				healingDone	= 0;
		long				healed		= 0;
		long				swings		= 0;
		long				hits		= 0;
		long				manaUsed	= 0;
		long				moveUsed	= 0;
		long				hpLeftOnWin	= 0;
		int					deaths		= 0;
		long				deathRounds	= 0;
		double				xpPerKill	= 0;
		final Map<String, int[]>	uses	= new TreeMap<String, int[]>();
		final Map<String, int[]>	ruleUses= new LinkedHashMap<String, int[]>();
	}

	/**
	 * Watches a group fight and keeps the books for one fight at a time.
	 */
	public static class PartyProbe extends StdBehavior
	{
		public MOB							leader	= null;
		public MOB							firstFoe= null;
		public final Set<MOB>				heroes	= Collections.newSetFromMap(new IdentityHashMap<MOB, Boolean>());
		public final Set<MOB>				foes	= Collections.newSetFromMap(new IdentityHashMap<MOB, Boolean>());
		public boolean						active	= false;
		public int							round	= 0;
		/** summoned or charmed helpers of the heroes, for this fight only */
		public final Set<MOB>				pets	= Collections.newSetFromMap(new IdentityHashMap<MOB, Boolean>());
		public final Set<MOB>				dead	= Collections.newSetFromMap(new IdentityHashMap<MOB, Boolean>());
		protected final Set<MOB>			lastHit	= Collections.newSetFromMap(new IdentityHashMap<MOB, Boolean>());
		/** per fighter this fight: dealt, taken, healing done, healed, swings, hits */
		public final Map<MOB, long[]>		stats	= new IdentityHashMap<MOB, long[]>();
		public final Map<MOB, Map<String, int[]>> uses = new IdentityHashMap<MOB, Map<String, int[]>>();
		public final Map<String, long[]>	dealtBy	= new TreeMap<String, long[]>();
		public final Map<String, long[]>	takenBy	= new TreeMap<String, long[]>();
		protected final Set<String>			usedThisRound = new HashSet<String>();
		public long							classFumbles = 0;
		public List<String>					log		= null;

		@Override
		public String ID()
		{
			return "SimPartyProbe";
		}

		public void startFight(final boolean keepLog)
		{
			active=false;
			round=0;
			dead.clear();
			lastHit.clear();
			stats.clear();
			uses.clear();
			dealtBy.clear();
			takenBy.clear();
			usedThisRound.clear();
			log=keepLog?new ArrayList<String>():null;
		}

		public void startRound(final int r)
		{
			round=r;
			usedThisRound.clear();
		}

		public long[] of(final MOB M)
		{
			long[] s=stats.get(M);
			if(s==null)
			{
				s=new long[6];
				stats.put(M,s);
			}
			return s;
		}

		protected boolean taking(final Environmental E)
		{
			return (E instanceof MOB)&&(heroes.contains(E)||foes.contains(E)||pets.contains(E));
		}

		protected void used(final MOB who, final CMMsg msg)
		{
			if(!(msg.tool() instanceof Ability))
				return;
			final Ability A=(Ability)msg.tool();
			if(who.fetchAbility(A.ID())==null)
				return;
			if(!usedThisRound.add(System.identityHashCode(who)+":"+A.ID()))
				return;
			Map<String, int[]> m=uses.get(who);
			if(m==null)
			{
				m=new TreeMap<String, int[]>();
				uses.put(who,m);
			}
			int[] c=m.get(A.ID());
			if(c==null)
				m.put(A.ID(),c=new int[1]);
			c[0]++;
		}

		protected void logLine(final CMMsg msg)
		{
			if((log==null)||(log.size()>=MAX_LOG_LINES))
				return;
			String text;
			if(msg.source()==leader)
				text=msg.sourceMessage();
			else
			if(msg.target()==leader)
				text=msg.targetMessage();
			else
				text=msg.othersMessage();
			if((text==null)||(text.trim().length()==0))
				return;
			try
			{
				text=CMLib.coffeeFilter().fullOutFilter(null,leader,msg.source(),msg.target(),msg.tool(),text,false);
			}
			catch(final Exception e)
			{
			}
			text=tidy(text,leader,firstFoe);
			if(text.length()>0)
				log.add(round+"\t"+text);
		}

		@Override
		public boolean okMessage(final Environmental host, final CMMsg msg)
		{
			if(active)
				SimWorld.classHeals(msg);
			if(active&&heroes.contains(msg.source())&&(!SimWorld.classAllows(msg.source(),msg)))
			{
				classFumbles++;
				return false;
			}
			if(((msg.sourceMinor()==CMMsg.TYP_DEATH)||(msg.targetMinor()==CMMsg.TYP_DEATH)||(msg.othersMinor()==CMMsg.TYP_DEATH))
			&&taking(msg.source()))
			{
				dead.add(msg.source());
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
			final boolean damage=(msg.targetMinor()==CMMsg.TYP_DAMAGE)&&(msg.value()>0)&&taking(msg.target());
			if(damage&&dead.contains(msg.target()))
			{
				// the killing hit can arrive after the death it caused: count it once
				if(!lastHit.add((MOB)msg.target()))
					return;
			}
			if(taking(msg.source())&&(!dead.contains(msg.source())))
				used(msg.source(),msg);
			if((msg.targetMinor()==CMMsg.TYP_WEAPONATTACK)&&taking(msg.source())&&taking(msg.target()))
				of(msg.source())[4]++;
			if(damage)
			{
				final MOB hit=(MOB)msg.target();
				of(hit)[1]+=msg.value();
				if(taking(msg.source())&&(msg.source()!=hit))
				{
					of(msg.source())[0]+=msg.value();
					if(msg.tool() instanceof Weapon)
						of(msg.source())[5]++;
				}
				final String tool=FightProbe.toolName(msg);
				FightProbe.add(foes.contains(hit)?dealtBy:takenBy,tool,msg.value());
			}
			else
			if((msg.targetMinor()==CMMsg.TYP_HEALING)&&(msg.value()>0)&&taking(msg.target()))
			{
				of((MOB)msg.target())[3]+=msg.value();
				if(taking(msg.source()))
					of(msg.source())[2]+=msg.value();
			}
		}
	}

	/* ------------------------------------------------------------------ */
	/* rules                                                                */
	/* ------------------------------------------------------------------ */

	protected static final Pattern	HP_TEST		= Pattern.compile("^(\\w+)\\s*([<>])\\s*(\\d+(?:\\.\\d+)?)\\s*%?$");
	protected static final Pattern	FX_TEST		= Pattern.compile("^(?:(\\w+)\\s+)?(missing|has)\\s+(.+)$",Pattern.CASE_INSENSITIVE);

	protected static Cond parseCond(final String text)
	{
		final String s=text.trim();
		final Cond c=new Cond();
		if(s.equalsIgnoreCase("always"))
			return c;
		if(s.equalsIgnoreCase("once"))
		{
			c.kind="once";
			return c;
		}
		final Matcher fx=FX_TEST.matcher(s);
		if(fx.matches())
		{
			c.kind=fx.group(2).toLowerCase();
			c.who=(fx.group(1)==null)?"self":fx.group(1).toLowerCase();
			c.effect=fx.group(3).trim();
			return c;
		}
		final Matcher hp=HP_TEST.matcher(s);
		if(hp.matches())
		{
			c.who=hp.group(1).toLowerCase();
			c.kind=c.who.equals("mana")?"mana":"hp";
			c.op=hp.group(2).charAt(0);
			c.value=CMath.s_double(hp.group(3));
			return c;
		}
		return null;
	}

	/**
	 * Reads one rule line.  A line with no recognisable condition before a
	 * colon is taken whole as a command to give whenever the character is free.
	 * @param line the line
	 * @return the rule
	 */
	protected static Rule parseRule(final String line)
	{
		final Rule r=new Rule();
		r.text=line;
		final int colon=line.indexOf(':');
		if(colon>=0)
		{
			final List<Cond> conds=new ArrayList<Cond>();
			boolean ok=true;
			for(final String part : line.substring(0,colon).split("&"))
			{
				final Cond c=parseCond(part);
				if(c==null)
				{
					ok=false;
					break;
				}
				conds.add(c);
			}
			if(ok&&(conds.size()>0))
			{
				r.conds.addAll(conds);
				r.command=line.substring(colon+1).trim();
				for(final Cond c : conds)
				{
					if(c.kind.equals("once"))
						r.once=true;
				}
				return r;
			}
		}
		r.conds.add(new Cond());
		r.command=line.trim();
		return r;
	}

	protected static double hpPct(final MOB M)
	{
		return 100.0*Math.max(0,M.curState().getHitPoints())/Math.max(1,M.maxState().getHitPoints());
	}

	protected static boolean hasEffect(final MOB M, final String name)
	{
		if(M.fetchEffect(name)!=null)
			return true;
		final String want=name.replace(" ","").toLowerCase();
		for(final Enumeration<Ability> a=M.effects();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if(A==null)
				continue;
			final String id=A.ID().toLowerCase();
			if(id.equals(want)||id.endsWith("_"+want)||A.name().replace(" ","").equalsIgnoreCase(want))
				return true;
		}
		return false;
	}

	protected static String word(final MOB M)
	{
		final List<String> words=CMParms.parse(M.name());
		return (words.size()==0)?M.name():words.get(words.size()-1);
	}

	protected static MOB lowest(final List<MOB> living)
	{
		MOB low=null;
		for(final MOB M : living)
		{
			if((low==null)||(hpPct(M)<hpPct(low)))
				low=M;
		}
		return low;
	}

	/* ------------------------------------------------------------------ */
	/* the fight                                                            */
	/* ------------------------------------------------------------------ */

	protected void cleanArenaKeeping(final Set<MOB> keep, final Set<Ability> roomEffects)
	{
		final Room R=world.arena();
		final List<MOB> extras=new ArrayList<MOB>();
		for(final Enumeration<MOB> m=R.inhabitants();m.hasMoreElements();)
		{
			final MOB M=m.nextElement();
			if((M!=null)&&(!keep.contains(M)))
				extras.add(M);
		}
		for(final MOB M : extras)
			M.destroy();
		final List<Ability> extraFx=new ArrayList<Ability>();
		for(final Enumeration<Ability> a=R.effects();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if((A!=null)&&(!roomEffects.contains(A)))
				extraFx.add(A);
		}
		for(final Ability A : extraFx)
		{
			A.unInvoke();
			R.delEffect(A);
		}
	}

	/** Puts every fighter back in the arena the way it was before the first fight. */
	protected void freezeAll(final List<Baseline> all, final Set<MOB> keep, final Set<Ability> roomEffects)
	{
		final Room R=world.arena();
		for(final Baseline B : all)
		{
			B.mob.makePeace(true);
			B.mob.clearCommandQueue();
			B.mob.setActions(0);
			if(B.mob.location()!=R)
				R.bringMobHere(B.mob,false);
		}
		cleanArenaKeeping(keep,roomEffects);
		for(final Baseline B : all)
			B.restoreItems();
		for(final Baseline B : all)
			B.dropStrays();
		destroyArenaItems();
		for(final Baseline B : all)
			B.restoreRest();
	}

	protected Member readMember(final MiniJSON.JSONObject spec, final Set<MOB> taken) throws SimException
	{
		final Member m=new Member();
		m.mob=world.getChar(SimWorld.str(spec,"id",""));
		if(!taken.add(m.mob))
			throw new SimException(m.mob.Name()+" is in the group twice. Load a second copy to use the same character twice.");
		m.plan=SimWorld.str(spec,"plan","attack");
		m.aiMode=SimWorld.str(spec,"aiMode","RANDOM").toUpperCase();
		m.opener=lines(spec,"opener");
		m.rotation=lines(spec,"rotation");
		m.startHp=Math.max(1,Math.min(100,SimWorld.num(spec,"startHp",100)));
		m.petTries=Math.max(1,Math.min(20,SimWorld.num(spec,"petTries",1)));
		m.startMana=Math.max(0,Math.min(100,SimWorld.num(spec,"startMana",100)));
		for(final String line : lines(spec,"rules"))
		{
			if(line.length()>0)
				m.rules.add(parseRule(line));
		}
		for(final Object o : SimWorld.list(spec,"effects"))
			m.effects.add(o.toString().trim());
		if(m.plan.equals("ai")&&(!Arrays.asList(AI_MODES).contains(m.aiMode)))
			throw new SimException("Unknown AI mode '"+m.aiMode+"' for "+m.mob.Name()+".");
		if(m.plan.equals("rotation")&&(m.rotation.size()==0))
			throw new SimException(m.mob.Name()+"'s rotation is empty.");
		if(m.plan.equals("rules")&&(m.rules.size()==0))
			throw new SimException(m.mob.Name()+" has no rules. Give at least one line, such as: lowest < 50 : pray \"cure light wounds\" $lowest");
		if((!m.plan.equals("attack"))&&(!m.plan.equals("ai"))&&(!m.plan.equals("rotation"))&&(!m.plan.equals("rules")))
			throw new SimException("Unknown tactics '"+m.plan+"' for "+m.mob.Name()+".");
		return m;
	}

	/**
	 * What one kill is worth to each character, by the engine's own sums.
	 * A pet counts as one of the group, and takes its share.
	 */
	protected static void setKillXP(final List<Member> party, final Set<MOB> pets, final MOB foe)
	{
		double sumSq=0;
		double sum=0;
		double high=0;
		final List<MOB> all=new ArrayList<MOB>(pets);
		for(final Member m : party)
			all.add(m.mob);
		for(final MOB M : all)
		{
			final double lvl=M.phyStats().level();
			sumSq+=lvl*lvl;
			sum+=lvl;
			high=Math.max(high,lvl);
		}
		final double foeLevel=foe.phyStats().level();
		final double[] totalVars={ all.size(), sumSq, sum, all.size(), high, foeLevel };
		final double pool=CMath.s_parseMathExpression(CMProps.getVar(CMProps.Str.FORMULA_TOTALCOMBATXP),totalVars);
		for(final Member m : party)
		{
			final double lvl=m.mob.phyStats().level();
			final double[] indVars={ pool, lvl*lvl, sumSq, lvl, sum, all.size(), high, foeLevel };
			final int share=(int)Math.round(CMath.s_parseMathExpression(CMProps.getVar(CMProps.Str.FORMULA_INDCOMBATXP),indVars));
			m.xpPerKill=CMLib.leveler().adjustedExperience(m.mob,foe,share);
		}
	}

	/** Finds the monsters that follow the group and aren't part of the setup: what somebody summoned. */
	protected static void findPets(final Room arena, final PartyProbe probe)
	{
		for(final Enumeration<MOB> e=arena.inhabitants();e.hasMoreElements();)
		{
			final MOB M=e.nextElement();
			if((M!=null)
			&&(!probe.heroes.contains(M))
			&&(!probe.foes.contains(M))
			&&(probe.heroes.contains(M.amFollowing())))
				probe.pets.add(M);
		}
	}

	protected static void dismissPets(final PartyProbe probe)
	{
		for(final MOB M : new ArrayList<MOB>(probe.pets))
		{
			M.makePeace(true);
			M.setFollowing(null);
			M.destroy();
		}
		probe.pets.clear();
	}

	protected static boolean out(final MOB M, final PartyProbe probe)
	{
		return probe.dead.contains(M)||(M.curState().getHitPoints()<=0)||M.amDead()||M.amDestroyed();
	}

	/**
	 * Gives a rule-following character its next command, if a rule applies.
	 */
	protected void applyRules(final Member m, final List<Member> party, final List<MOB> livingHeroes, final List<MOB> livingFoes, final MOB tank)
	{
		final MOB me=m.mob;
		final MOB foe=((me.getVictim()!=null)&&livingFoes.contains(me.getVictim()))?me.getVictim():(livingFoes.size()>0?livingFoes.get(0):null);
		final MOB low=lowest(livingHeroes);
		for(final Rule r : m.rules)
		{
			if(r.once&&m.fired.contains(r))
				continue;
			MOB who=null;
			boolean all=true;
			for(final Cond c : r.conds)
			{
				boolean ok=false;
				if(c.kind.equals("always")||c.kind.equals("once"))
					ok=true;
				else
				if(c.kind.equals("mana"))
				{
					final double pct=100.0*me.curState().getMana()/Math.max(1,me.maxState().getMana());
					ok=(c.op=='<')?(pct<c.value):(pct>c.value);
				}
				else
				{
					final List<MOB> subjects=new ArrayList<MOB>();
					if(c.who.equals("self"))
						subjects.add(me);
					else
					if(c.who.equals("lowest"))
					{
						if(low!=null)
							subjects.add(low);
					}
					else
					if(c.who.equals("tank"))
					{
						if(livingHeroes.contains(tank))
							subjects.add(tank);
					}
					else
					if(c.who.equals("foe"))
					{
						if(foe!=null)
							subjects.add(foe);
					}
					else
					if(c.who.equals("anyone"))
						subjects.addAll(livingHeroes);
					else
					{
						for(final Member o : party)
						{
							if(o.mob.Name().equalsIgnoreCase(c.who)&&livingHeroes.contains(o.mob))
								subjects.add(o.mob);
						}
					}
					for(final MOB S : subjects)
					{
						boolean hit;
						if(c.kind.equals("hp"))
							hit=(c.op=='<')?(hpPct(S)<c.value):(hpPct(S)>c.value);
						else
						if(c.kind.equals("missing"))
							hit=!hasEffect(S,c.effect);
						else
							hit=hasEffect(S,c.effect);
						if(hit)
						{
							ok=true;
							if((who==null)&&(!c.who.equals("foe")))
								who=S;
							break;
						}
					}
				}
				if(!ok)
				{
					all=false;
					break;
				}
			}
			if(!all)
				continue;
			m.fired.add(r);
			int[] n=m.ruleUses.get(r.text);
			if(n==null)
				m.ruleUses.put(r.text,n=new int[1]);
			n[0]++;
			if(r.command.length()>0)
			{
				String cmd=r.command;
				cmd=cmd.replace("$lowest",(low==null)?me.Name():word(low));
				cmd=cmd.replace("$who",(who==null)?((low==null)?me.Name():word(low)):word(who));
				cmd=cmd.replace("$tank",word(tank));
				cmd=cmd.replace("$self",word(me));
				cmd=cmd.replace("$t",(foe==null)?"":word(foe));
				me.enqueCommand(CMParms.parse(cmd),0,0);
			}
			return;
		}
	}

	/**
	 * Runs a batch of group fights.
	 * @param req party (list of members), target (spec) and foes (how many copies), or pack (a list of specs,
	 * different creatures that all fight, the first one aimed at first), foeAI, rearm, setup, trials, maxRounds, lossWhen
	 * @return the results as json
	 * @throws SimException if the request can't be run
	 */
	public MiniJSON.JSONObject party(final MiniJSON.JSONObject req) throws SimException
	{
		final Object[] specs=SimWorld.list(req,"party");
		if(specs.length==0)
			throw new SimException("Put at least one character in the group.");
		if(specs.length>MAX_MEMBERS)
			throw new SimException("A group can have at most "+MAX_MEMBERS+" characters here.");
		final Object[] pack=SimWorld.list(req,"pack");
		if(pack.length>MAX_FOES)
			throw new SimException("A pack can have at most "+MAX_FOES+" creatures here.");
		for(final Object o : pack)
		{
			if(!(o instanceof MiniJSON.JSONObject))
				throw new SimException("Each creature in the pack must be a target description.");
		}
		final MiniJSON.JSONObject targetSpec=(pack.length>0)?(MiniJSON.JSONObject)pack[0]:SimWorld.sub(req,"target");
		if(targetSpec==null)
			throw new SimException("No target given.");
		final boolean rearm=SimWorld.bool(req,"rearm",true);
		final MiniJSON.JSONObject setup=SimWorld.sub(req,"setup");
		final int trials=Math.max(1,Math.min(SimWorld.num(req,"trials",200),MAX_TRIALS));
		final int maxRounds=Math.max(1,Math.min(SimWorld.num(req,"maxRounds",100),MAX_ROUNDS));
		final boolean foeAI=SimWorld.bool(req,"foeAI",false);
		final boolean anyDeathLoses=SimWorld.str(req,"lossWhen","all").equals("any");
		final int fxLevel=Math.max(0,SimWorld.num(setup,"effectLevel",0));
		final Room arena=world.arena();
		final long roundMillis=CMProps.getTickMillis();

		final List<Member> party=new ArrayList<Member>();
		final Set<MOB> heroSet=Collections.newSetFromMap(new IdentityHashMap<MOB, Boolean>());
		for(final Object o : specs)
		{
			if(!(o instanceof MiniJSON.JSONObject))
				throw new SimException("Each group member must be an object with an id.");
			party.add(readMember((MiniJSON.JSONObject)o,heroSet));
		}
		final MOB leader=party.get(0).mob;

		final boolean targetIsChar=SimWorld.str(targetSpec,"kind","generic").equals("character");
		if(targetIsChar&&(pack.length>0))
			throw new SimException("A pack can't have a character in it.");
		final int numFoes=(pack.length>0)?pack.length:targetIsChar?1:Math.max(1,Math.min(SimWorld.num(req,"foes",1),MAX_FOES));
		final List<MOB> foes=new ArrayList<MOB>();
		String foeName="";
		if(targetIsChar)
		{
			final MOB foe=world.getChar(SimWorld.str(targetSpec,"id",""));
			if(heroSet.contains(foe))
				throw new SimException(foe.Name()+" can't be both in the group and the target.");
			foes.add(foe);
		}
		else
		{
			for(int i=0;i<numFoes;i++)
			{
				final MOB foe=world.buildTarget((pack.length>0)?(MiniJSON.JSONObject)pack[i]:targetSpec);
				foeName+=((foeName.length()>0)&&(pack.length>0))?(", "+foe.Name()):(foeName.length()==0)?foe.Name():"";
				if(numFoes>1)
					foe.setName(foe.Name()+" "+FOE_TAGS[i]);
				foes.add(foe);
			}
		}
		final Set<MOB> everyone=Collections.newSetFromMap(new IdentityHashMap<MOB, Boolean>());
		everyone.addAll(heroSet);
		everyone.addAll(foes);

		final PartyProbe probe=new PartyProbe();
		final List<String> warnings=new ArrayList<String>();
		final List<Baseline> bases=new ArrayList<Baseline>();
		final List<Behavior> foeBrains=new ArrayList<Behavior>();
		final int foeWimp=foes.get(0).getWimpHitPoint();
		final boolean simClock=SimTime.available();
		final long startTime=System.currentTimeMillis();
		if(simClock)
			SimTime.start(startTime);
		try
		{
			for(final Member m : party)
			{
				m.wimp=m.mob.getWimpHitPoint();
				m.wasFollowing=m.mob.amFollowing();
				arena.bringMobHere(m.mob,false);
				SimWorld.settleEquipment(m.mob);
				m.mob.setWimpHitPoint(0);
				SimWorld.recover(m.mob);
				m.mob.resetToMaxState();
			}
			for(final MOB foe : foes)
			{
				if(targetIsChar)
				{
					arena.bringMobHere(foe,false);
					SimWorld.settleEquipment(foe);
				}
				foe.setWimpHitPoint(0);
				SimWorld.recover(foe);
				foe.resetToMaxState();
			}
			// the group, as the game makes one
			for(final Member m : party)
			{
				if(m.mob!=leader)
					m.mob.setFollowing(leader);
				else
					m.mob.setFollowing(null);
			}
			if(SimWorld.bool(req,"lightPack",true))
			{
				for(final Member m : party)
				{
					m.stash=new Stash(m.mob);
					m.stash.take();
				}
			}
			for(final Member m : party)
			{
				if(m.plan.equals("ai"))
					m.ai=addAI(m.mob,m.aiMode);
				CMLib.awards().giveAutoProperties(m.mob,false);
				SimWorld.recover(m.mob);
				m.mob.resetToMaxState();
			}
			for(final MOB foe : foes)
			{
				if(foeAI)
				{
					final Behavior B=addAI(foe,"RANDOM");
					if(B!=null)
						foeBrains.add(B);
				}
				CMLib.awards().giveAutoProperties(foe,false);
				SimWorld.recover(foe);
				foe.resetToMaxState();
			}
			if(foeAI&&(foes.get(0).numAbilities()==0))
				warnings.add(foes.get(0).Name()+" knows no skills, so letting it use them changes nothing.");

			final Set<Ability> roomEffects=Collections.newSetFromMap(new IdentityHashMap<Ability, Boolean>());
			for(final Enumeration<Ability> a=arena.effects();a.hasMoreElements();)
				roomEffects.add(a.nextElement());
			for(final Member m : party)
			{
				m.base=new Baseline(m.mob);
				bases.add(m.base);
			}
			for(final MOB foe : foes)
				bases.add(new Baseline(foe));
			freezeAll(bases,everyone,roomEffects);

			setKillXP(party,Collections.<MOB>emptySet(),foes.get(0));

			final List<MiniJSON.JSONObject> sheets=new ArrayList<MiniJSON.JSONObject>();
			for(final Member m : party)
				sheets.add(SimWorld.sheet(m.mob));
			final MiniJSON.JSONObject foeDesc=SimWorld.describeTarget(foes.get(0));

			probe.leader=leader;
			probe.firstFoe=foes.get(0);
			probe.heroes.addAll(heroSet);
			probe.foes.addAll(foes);
			arena.addBehavior(probe);

			final Random dice=new Random();
			int done=0;
			int wins=0;
			int cleanWins=0;
			int wipes=0;
			int losses=0;
			int timeouts=0;
			int anyDeath=0;
			int petsSeen=0;
			int petsLost=0;
			String petName="";
			long totalRounds=0;
			long winRounds=0;
			long dealtAll=0;
			long takenAll=0;
			long foeSwings=0;
			long foeHits=0;
			final int[] winLengths=new int[trials];
			int numWinLengths=0;
			final Map<String, long[]> dealtBy=new TreeMap<String, long[]>();
			final Map<String, long[]> takenBy=new TreeMap<String, long[]>();
			final Map<String, int[]> foeUses=new TreeMap<String, int[]>();
			List<String> sampleLog=null;
			String sampleOutcome="";
			final long start=System.currentTimeMillis();
			for(int t=0;t<trials;t++)
			{
				if((System.currentTimeMillis()-start)>MAX_FIGHT_MILLIS)
				{
					warnings.add("Stopped after "+done+" of "+trials+" fights: the run hit the "+(MAX_FIGHT_MILLIS/1000)+" second limit.");
					break;
				}
				if(simClock)
					SimTime.set(startTime);
				dismissPets(probe);
				freezeAll(bases,everyone,roomEffects);
				for(final Member m : party)
				{
					if((m.mob!=leader)&&(m.mob.amFollowing()!=leader))
						m.mob.setFollowing(leader);
					m.rotationAt=0;
					m.fired.clear();
				}
				probe.startFight(t==0);
				// starting effects: each member's own list, cast at the level asked for
				for(final Member m : party)
				{
					for(final String id : m.effects)
					{
						final Ability A=CMClass.getAbility(id);
						if(A==null)
							throw new SimException("Unknown ability '"+id+"' in "+m.mob.Name()+"'s starting effects.");
						for(int c=0;c<m.petTries;c++)
						{
							A.invoke(m.mob,new XVector<String>(),m.mob,true,fxLevel);
							if(m.mob.numFollowers()==0)
								break;
							m.petCasts++;
							if(m.mob.fetchFollower(0).phyStats().level()>=m.mob.phyStats().level())
								break;
						}
					}
				}
				findPets(arena,probe);
				if((t==0)&&(probe.pets.size()>0))
					setKillXP(party,probe.pets,foes.get(0));
				for(final MOB P : probe.pets)
				{
					petName=P.Name()+" (level "+P.phyStats().level()+")";
					petsSeen++;
				}
				for(final Object o : SimWorld.list(setup,"targetEffects"))
				{
					final Ability A=CMClass.getAbility(o.toString().trim());
					if(A==null)
						throw new SimException("Unknown ability '"+o+"' in the target's starting effects.");
					for(final MOB foe : foes)
						A.invoke(leader,new XVector<String>(),foe,true,fxLevel);
				}
				for(final MOB M : everyone)
					M.makePeace(true);
				for(final Member m : party)
				{
					if(m.startHp<100)
						m.mob.curState().setHitPoints(Math.max(1,m.mob.maxState().getHitPoints()*m.startHp/100));
					if(m.startMana<100)
						m.mob.curState().setMana(m.mob.maxState().getMana()*m.startMana/100);
					m.mana0=m.mob.curState().getMana();
					m.move0=m.mob.curState().getMovement();
				}

				final Set<MOB> benched=Collections.newSetFromMap(new IdentityHashMap<MOB, Boolean>());
				final Map<MOB, Integer> fellAt=new IdentityHashMap<MOB, Integer>();
				final List<MOB> livingHeroes=new ArrayList<MOB>();
				final List<MOB> livingFoes=new ArrayList<MOB>();

				final Map<MOB, Item> inHand=new IdentityHashMap<MOB, Item>();
				for(final Member m : party)
					inHand.put(m.mob,m.mob.fetchWieldedItem());
				probe.active=true;
				probe.startRound(0);
				int round=0;
				boolean firstEngage=true;
				// openers, in group order
				for(final Member m : party)
				{
					for(final String line : m.opener)
					{
						if((line.length()==0)||out(m.mob,probe))
							continue;
						if(line.equalsIgnoreCase("wait"))
						{
							// one tick passes before the fight, as in SimFight
							m.mob.tick(m.mob,Tickable.TICKID_MOB);
							continue;
						}
						final MOB aim=foes.get(0);
						if(line.contains("$pet")&&(m.mob.numFollowers()==0))
							continue;
						m.mob.doCommand(CMParms.parse(line.replace("$tank",word(leader)).replace("$t",word(aim)).replace("$self",word(m.mob)).replace("$pet",(m.mob.numFollowers()==0)?"":("\""+m.mob.fetchFollower(0).name()+"\""))),0);
					}
				}
				// the spell that was to start it fizzled: the foe hasn't noticed anything, so say it again
				for(int again=0;(again<4)&&(probe.pets.size()>0)&&(leader.numFollowers()>0)&&(party.get(0).opener.size()>0);again++)
				{
					boolean begun=false;
					for(final MOB F : foes)
						begun=begun||F.isInCombat()||out(F,probe);
					final String line=party.get(0).opener.get(party.get(0).opener.size()-1);
					if(begun||(!line.contains("$t")))
						break;
					leader.tick(leader,Tickable.TICKID_MOB);
					leader.doCommand(CMParms.parse(line.replace("$tank",word(leader)).replace("$t",word(foes.get(0)))),0);
				}
				while(round<=maxRounds)
				{
					// take the fallen out of the room, and see who is left
					livingHeroes.clear();
					livingFoes.clear();
					for(final MOB M : everyone)
					{
						if(out(M,probe))
						{
							if(benched.add(M))
							{
								fellAt.put(M,Integer.valueOf(round));
								M.makePeace(true);
								M.clearCommandQueue();
								world.lobby().bringMobHere(M,false);
							}
						}
					}
					for(final Member m : party)
					{
						if(!benched.contains(m.mob))
							livingHeroes.add(m.mob);
					}
					findPets(arena,probe);
					for(final MOB P : new ArrayList<MOB>(probe.pets))
					{
						if(out(P,probe)||(P.location()!=arena))
						{
							probe.pets.remove(P);
							P.makePeace(true);
							P.setFollowing(null);
							P.destroy();
							petsLost++;
						}
					}
					for(final MOB foe : foes)
					{
						if(!benched.contains(foe))
							livingFoes.add(foe);
					}
					if((livingFoes.size()==0)||(livingHeroes.size()==0))
						break;
					if(anyDeathLoses&&(livingHeroes.size()<party.size()))
						break;
					if(round>=maxRounds)
						break;
					// everyone standing has someone to fight
					for(final MOB H : livingHeroes)
					{
						final MOB v=H.getVictim();
						if((v==null)||(!livingFoes.contains(v)))
						{
							// someone whose pet does the fighting may stand back, as in the game, until somebody comes for him
							boolean petFights=false;
							for(final MOB P : probe.pets)
								petFights=petFights||livingFoes.contains(P.getVictim());
							for(final MOB F : livingFoes)
								petFights=petFights&&(F.getVictim()!=H);
							if(petFights)
								continue;
							if(probe.pets.size()>0)
								CMLib.combat().establishRange(H,livingFoes.get(0),H.fetchWieldedItem());
							H.setVictim(livingFoes.get(0));
							if((probe.pets.size()==0)||(H.rangeToTarget()<0))
								H.setRangeToTarget(0);
						}
					}
					for(final MOB F : livingFoes)
					{
						final MOB v=F.getVictim();
						if((v==null)||((!livingHeroes.contains(v))&&(!probe.pets.contains(v))))
						{
							MOB pick=(firstEngage&&livingHeroes.contains(leader))?leader:livingHeroes.get(dice.nextInt(livingHeroes.size()));
							for(final MOB P : probe.pets)
							{
								if(P.getVictim()==F)
									pick=P;
							}
							F.setVictim(pick);
							F.setRangeToTarget(0);
						}
					}
					firstEngage=false;
					round++;
					probe.startRound(round);
					for(final Member m : party)
					{
						if(benched.contains(m.mob)||(m.mob.commandQueSize()>0))
							continue;
						// disarmed: pick it up and wield it again, like the helper scripts do
						final Item weapon=inHand.get(m.mob);
						if(rearm&&(weapon!=null)&&(m.mob.fetchWieldedItem()==null)&&(weapon.owner()==arena))
						{
							m.mob.enqueCommand(new XVector<String>("GET",weapon.name()),0,0);
							m.mob.enqueCommand(new XVector<String>("WIELD",weapon.name()),0,0);
							continue;
						}
						if(m.plan.equals("rules"))
							applyRules(m,party,livingHeroes,livingFoes,leader);
						else
						if(m.plan.equals("rotation"))
						{
							final MOB v=((m.mob.getVictim()==null)&&(probe.pets.size()>0))?livingFoes.get(0):m.mob.getVictim();
							final String line=m.rotation.get(m.rotationAt % m.rotation.size()).replace("$tank",word(leader)).replace("$t",(v==null)?"":word(v)).replace("$self",word(m.mob));
							m.rotationAt++;
							if(line.length()>0)
								m.mob.enqueCommand(CMParms.parse(line),0,0);
						}
					}
					final List<MOB> order=new ArrayList<MOB>(livingHeroes);
					order.addAll(probe.pets);
					order.addAll(livingFoes);
					Collections.shuffle(order,dice);
					for(final MOB M : order)
					{
						if(out(M,probe))
							continue;
						boolean heroesUp=false;
						boolean foesUp=false;
						for(final MOB H : livingHeroes)
							heroesUp=heroesUp||(!out(H,probe));
						for(final MOB F : livingFoes)
							foesUp=foesUp||(!out(F,probe));
						if((!heroesUp)||(!foesUp))
							break;
						M.tick(M,Tickable.TICKID_MOB);
					}
					if(simClock)
						SimTime.advance(roundMillis);
					else
					{
						for(final MOB M : everyone)
							passTime(M,roundMillis);
						for(final MOB P : probe.pets)
							passTime(P,roundMillis);
					}
				}
				probe.active=false;
				done++;
				totalRounds+=round;
				final boolean foesDown=(livingFoes.size()==0);
				final boolean heroesDown=(livingHeroes.size()==0);
				final int fallen=party.size()-livingHeroes.size();
				if(fallen>0)
					anyDeath++;
				String outcome;
				if(foesDown&&(!heroesDown)&&(!(anyDeathLoses&&(fallen>0))))
				{
					wins++;
					if(fallen==0)
						cleanWins++;
					winRounds+=round;
					winLengths[numWinLengths++]=round;
					for(final Member m : party)
					{
						if(!benched.contains(m.mob))
							m.hpLeftOnWin+=Math.round(hpPct(m.mob));
					}
					outcome="The group won in "+round+" round"+(round==1?"":"s")+((fallen>0)?", losing "+fallen+".":" with everyone standing.");
				}
				else
				if(heroesDown||(anyDeathLoses&&(fallen>0)))
				{
					losses++;
					if(heroesDown)
						wipes++;
					outcome=heroesDown?("The whole group was down by round "+round+"."):("Someone fell in round "+round+", which counts as a loss here.");
				}
				else
				{
					timeouts++;
					outcome="No winner after "+maxRounds+" rounds.";
				}
				for(final Member m : party)
				{
					final long[] s=probe.of(m.mob);
					m.dealt+=s[0];
					m.taken+=s[1];
					m.healingDone+=s[2];
					m.healed+=s[3];
					m.swings+=s[4];
					m.hits+=s[5];
					dealtAll+=s[0];
					takenAll+=s[1];
					m.manaUsed+=Math.max(0,m.mana0-m.mob.curState().getMana());
					m.moveUsed+=Math.max(0,m.move0-m.mob.curState().getMovement());
					if(benched.contains(m.mob))
					{
						m.deaths++;
						m.deathRounds+=fellAt.get(m.mob).intValue();
					}
					final Map<String, int[]> u=probe.uses.get(m.mob);
					if(u!=null)
					{
						for(final Map.Entry<String, int[]> e : u.entrySet())
						{
							int[] c=m.uses.get(e.getKey());
							if(c==null)
								m.uses.put(e.getKey(),c=new int[1]);
							c[0]+=e.getValue()[0];
						}
					}
				}
				for(final MOB foe : foes)
				{
					final long[] s=probe.of(foe);
					foeSwings+=s[4];
					foeHits+=s[5];
					final Map<String, int[]> u=probe.uses.get(foe);
					if(u!=null)
					{
						for(final Map.Entry<String, int[]> e : u.entrySet())
						{
							int[] c=foeUses.get(e.getKey());
							if(c==null)
								foeUses.put(e.getKey(),c=new int[1]);
							c[0]+=e.getValue()[0];
						}
					}
				}
				addTally(dealtBy,probe.dealtBy);
				addTally(takenBy,probe.takenBy);
				if(probe.log!=null)
				{
					sampleLog=probe.log;
					sampleOutcome=outcome;
					probe.log=null;
				}
			}
			final long elapsed=System.currentTimeMillis()-start;
			freezeAll(bases,everyone,roomEffects);
			for(final Baseline B : bases)
			{
				warnings.addAll(B.warned);
				for(final Map.Entry<String, int[]> e : B.lost.entrySet())
				{
					warnings.add(B.mob.Name()+"'s "+e.getKey()+" was destroyed in "+pct(e.getValue()[0],Math.max(1,done))+"% of fights. "
						+"The rest of that one went on without it; the next started with a fresh copy.");
				}
			}
			if((done>0)&&(timeouts*5>done))
				warnings.add("In "+pct(timeouts,done)+"% of fights nobody won within "+maxRounds+" rounds. Raise the round limit if that is too short.");

			final MiniJSON.JSONObject out=SimWorld.obj();
			out.put("kind","party");
			out.put("fights",Integer.valueOf(done));
			out.put("elapsedMs",Long.valueOf(elapsed));
			out.put("clock",simClock?"simulated":"shifted");
			out.put("target",foeDesc);
			out.put("targetName",(foeName.length()>0)?foeName:foes.get(0).Name());
			out.put("foes",Integer.valueOf(foes.size()));
			if(petsSeen>0)
			{
				out.put("pet",petName);
				out.put("petLostPct",pct(petsLost,petsSeen));
			}
			out.put("lossWhen",anyDeathLoses?"any":"all");
			out.put("winPct",pct(wins,done));
			final double p=wins/(double)Math.max(1,done);
			out.put("winPctMargin",round1(100.0*1.96*Math.sqrt(p*(1.0-p)/Math.max(1,done))));
			out.put("cleanWinPct",pct(cleanWins,done));
			out.put("anyDeathPct",pct(anyDeath,done));
			out.put("wipePct",pct(wipes,done));
			out.put("lossPct",pct(losses,done));
			out.put("timeoutPct",pct(timeouts,done));
			out.put("meanRounds",round1(totalRounds/(double)Math.max(1,done)));
			out.put("meanWinRounds",round1(winRounds/(double)Math.max(1,wins)));
			out.put("winRounds",distribution(Arrays.copyOf(winLengths,numWinLengths)));
			out.put("dealtPerRound",round1(dealtAll/(double)Math.max(1,totalRounds)));
			out.put("takenPerRound",round1(takenAll/(double)Math.max(1,totalRounds)));
			out.put("foeHitPct",pct(foeHits,foeSwings));
			final List<Object> members=new ArrayList<Object>();
			for(int i=0;i<party.size();i++)
			{
				final Member m=party.get(i);
				final MiniJSON.JSONObject o=SimWorld.obj();
				o.put("name",m.mob.Name());
				o.put("classes",SimWorld.classLine(m.mob));
				o.put("sheet",sheets.get(i));
				String label=m.plan.equals("ai")?("engine AI ("+m.aiMode.toLowerCase()+")"):(m.plan.equals("rotation")?("rotation of "+m.rotation.size()):(m.plan.equals("rules")?(m.rules.size()+" rule"+(m.rules.size()==1?"":"s")):"auto-attack"));
				if(m.opener.size()>0)
					label="opener + "+label;
				o.put("tacticsLabel",label);
				o.put("deathPct",pct(m.deaths,done));
				o.put("meanDeathRound",round1(m.deathRounds/(double)Math.max(1,m.deaths)));
				o.put("dealtPerRound",round1(m.dealt/(double)Math.max(1,totalRounds)));
				o.put("dealtShare",pct(m.dealt,dealtAll));
				o.put("takenPerRound",round1(m.taken/(double)Math.max(1,totalRounds)));
				o.put("takenShare",pct(m.taken,takenAll));
				o.put("healingPerFight",round1(m.healingDone/(double)Math.max(1,done)));
				o.put("healedPerFight",round1(m.healed/(double)Math.max(1,done)));
				o.put("hitPct",pct(m.hits,m.swings));
				o.put("hpLeftOnWinPct",round1(m.hpLeftOnWin/(double)Math.max(1,wins)));
				o.put("manaPerFight",round1(m.manaUsed/(double)Math.max(1,done)));
				o.put("movePerFight",round1(m.moveUsed/(double)Math.max(1,done)));
				if(m.petCasts>0)
					o.put("petCasts",round1(m.petCasts/(double)Math.max(1,done)));
				o.put("xpPerKill",round1(m.xpPerKill));
				o.put("xpPerFight",round1(m.xpPerKill*foes.size()));
				o.put("xpPerRound",round1((wins==0)?0.0:(p*m.xpPerKill*foes.size()/(winRounds/(double)wins))));
				o.put("uses",useTable(m.uses,done,totalRounds));
				final List<Object> rules=new ArrayList<Object>();
				for(final Rule r : m.rules)
				{
					final MiniJSON.JSONObject ro=SimWorld.obj();
					ro.put("rule",r.text);
					final int[] n=m.ruleUses.get(r.text);
					ro.put("perFight",round1(((n==null)?0:n[0])/(double)Math.max(1,done)));
					rules.add(ro);
				}
				o.put("rules",SimWorld.arr(rules));
				members.add(o);
			}
			out.put("members",SimWorld.arr(members));
			out.put("dealtBy",tallyTable(dealtBy,dealtAll,done));
			out.put("takenBy",tallyTable(takenBy,takenAll,done));
			out.put("foeUses",useTable(foeUses,done,totalRounds));
			out.put("classFumblesPerFight",round1((done==0)?0.0:(probe.classFumbles/(double)done)));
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
			dismissPets(probe);
			arena.delBehavior(probe);
			for(final Member m : party)
			{
				if(m.ai!=null)
					m.mob.delBehavior(m.ai);
				m.mob.clearCommandQueue();
				m.mob.makePeace(true);
				m.mob.setFollowing(null);
			}
			for(final Member m : party)
			{
				if((m.stash!=null)&&(m.base!=null))
					m.stash.follow(m.base.replaced);
				if(m.stash!=null)
					m.stash.giveBack();
				m.mob.setWimpHitPoint(m.wimp);
				world.lobby().bringMobHere(m.mob,false);
				SimWorld.recover(m.mob);
				m.mob.resetToMaxState();
			}
			for(final Member m : party)
			{
				if((m.wasFollowing!=null)&&(m.wasFollowing!=m.mob))
					m.mob.setFollowing(m.wasFollowing);
			}
			for(final MOB foe : foes)
			{
				if(targetIsChar)
				{
					for(final Behavior B : foeBrains)
						foe.delBehavior(B);
					foe.clearCommandQueue();
					foe.makePeace(true);
					foe.setWimpHitPoint(foeWimp);
					world.lobby().bringMobHere(foe,false);
					SimWorld.recover(foe);
					foe.resetToMaxState();
				}
				else
					foe.destroy();
			}
		}
	}
}
