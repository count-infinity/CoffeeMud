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

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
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
 * Uses every combat ability in the game once, on a throwaway caster and
 * target, and writes down what it did: the kind of damage it dealt, which
 * saving throws the target got, what it changed on either mob's sheet, what
 * it left behind as an effect, and which starting conditions (in a fight,
 * target asleep, caster hidden...) it needs or benefits from.
 *
 * The result is the raw material for finding abilities that work together.
 * One that lowers a target's save against fire, and one whose damage is
 * checked against that save, meet on the "fire" channel.
 *
 * Nothing here is read from the source of an ability except two hints the
 * engine can't show from outside: the other abilities it mentions by name,
 * and whether it rewrites damage as it happens.
 *
 * The census is long, so it runs in slices: each call to step works for a
 * moment and returns how far it has got.
 *
 * @author Count Infinity
 */
public class SimCensus extends SimSampler
{
	/** Where the finished census is kept between runs of the simulator. */
	public static final String		CACHE_FILE	= "sim/data/census.json";
	/** Where ability sources are looked for, for the two source hints. */
	public static final String		SOURCE_DIR	= "com/planet_ink/coffee_mud/Abilities";

	protected static final int		TRIES		= 8;
	protected static final int		DOT_TICKS	= 3;
	protected static final String[]	KIT_NAMES	= { "sword", "dagger", "bare hands", "staff", "sword and shield" };
	protected static final String[][] KITS		= { { "Longsword" }, { "Dagger" }, {}, { "Quarterstaff" }, { "Longsword", "StdShield" } };
	protected static final String[]	SETUPS		= { "peace", "combat", "sleeping", "sitting", "hidden", "blind" };

	protected Room								room		= null;
	protected Room								woods		= null;
	protected int								level		= 91;
	protected final List<String>				queue		= new ArrayList<String>();
	protected int								next		= 0;
	protected final List<MiniJSON.JSONObject>	rows		= new ArrayList<MiniJSON.JSONObject>();
	protected MiniJSON.JSONObject				finished	= null;
	protected long								startedAt	= 0;
	protected String							current		= "";
	protected int								targetHp	= 0;
	protected Map<String, File>					sources		= null;
	protected Set<String>						allIds		= null;
	protected Field								tickDownField = null;
	protected String[]							snapNames	= null;

	public SimCensus(final SimWorld world)
	{
		super(world);
	}

	/**
	 * Watches one ability being used and sorts what it sees by kind.
	 */
	public static class CensusProbe extends Probe
	{
		/** damage to the target, by "element|what dealt it": hits and total */
		public final Map<String, long[]>	dmgTypes	= new TreeMap<String, long[]>();
		/** the saves the target was given against the ability itself */
		public final Set<String>			resists		= new TreeSet<String>();
		public long							healedAttacker	= 0;
		public long							healedTarget	= 0;

		@Override
		public String ID()
		{
			return "SimCensusProbe";
		}

		@Override
		public boolean okMessage(final Environmental host, final CMMsg msg)
		{
			if(active
			&&(msg.target()==target)
			&&(msg.source()==attacker)
			&&(msg.targetMajor(CMMsg.MASK_MALICIOUS))
			&&(msg.targetMinor()!=CMMsg.TYP_DAMAGE)
			&&(msg.targetMinor()!=CMMsg.TYP_WEAPONATTACK))
			{
				final int code=CharStats.CODES.RVSCMMSGMAP(msg.targetMinor());
				if(code>=0)
					resists.add(CharStats.CODES.NAME(code));
				if(msg.tool() instanceof Ability)
				{
					switch(((Ability)msg.tool()).classificationCode()&Ability.ALL_ACODES)
					{
					case Ability.ACODE_CHANT:
						resists.add(CharStats.CODES.NAME(CharStats.STAT_SAVE_CHANTS));
						break;
					case Ability.ACODE_PRAYER:
						resists.add(CharStats.CODES.NAME(CharStats.STAT_SAVE_PRAYERS));
						break;
					case Ability.ACODE_SPELL:
						resists.add(CharStats.CODES.NAME(CharStats.STAT_SAVE_SPELLS));
						break;
					case Ability.ACODE_SONG:
						resists.add(CharStats.CODES.NAME(CharStats.STAT_SAVE_SONGS));
						break;
					default:
						break;
					}
				}
			}
			return super.okMessage(host,msg);
		}

		@Override
		public void executeMsg(final Environmental host, final CMMsg msg)
		{
			super.executeMsg(host,msg);
			if(!active)
				return;
			if((msg.targetMinor()==CMMsg.TYP_DAMAGE)&&(msg.target()==target)&&(msg.value()>0))
			{
				String key;
				if(msg.tool() instanceof Weapon)
				{
					final int type=((Weapon)msg.tool()).weaponDamageType();
					key=(((type>=0)&&(type<Weapon.TYPE_DESCS.length))?Weapon.TYPE_DESCS[type]:"WEAPON")+"|WEAPON";
				}
				else
				{
					final int code=CharStats.CODES.RVSCMMSGMAP(msg.sourceMinor());
					key=(code>=0)?CharStats.CODES.NAME(code):"NONE";
					if(msg.tool() instanceof Ability)
						key+="|"+Ability.ACODE.DESCS.get(((Ability)msg.tool()).classificationCode()&Ability.ALL_ACODES);
					else
						key+="|OTHER";
				}
				long[] t=dmgTypes.get(key);
				if(t==null)
				{
					t=new long[2];
					dmgTypes.put(key,t);
				}
				t[0]++;
				t[1]+=msg.value();
			}
			else
			if((msg.targetMinor()==CMMsg.TYP_HEALING)&&(msg.value()>0))
			{
				if(msg.target()==attacker)
					healedAttacker+=msg.value();
				else
				if(msg.target()==target)
					healedTarget+=msg.value();
			}
		}
	}

	/** What one way of using an ability (kit, room, cast or forced) produced. */
	protected static class Attempt
	{
		boolean						worked		= false;
		String						failText	= "";
		String						error		= null;
		final MiniJSON.JSONObject	json		= SimWorld.obj();
	}

	@Override
	protected void cleanArena(final MOB attacker, final MOB target, final Set<Ability> roomEffects)
	{
		final Room R=(room==null)?world.arena():room;
		final List<MOB> extras=new ArrayList<MOB>();
		for(final Enumeration<MOB> m=R.inhabitants();m.hasMoreElements();)
		{
			final MOB M=m.nextElement();
			if((M!=null)&&(M!=attacker)&&(M!=target))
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

	@Override
	protected void destroyArenaItems()
	{
		final Room R=(room==null)?world.arena():room;
		final List<Item> loose=new ArrayList<Item>();
		for(int i=0;i<R.numItems();i++)
		{
			final Item I=R.getItem(i);
			if(I!=null)
				loose.add(I);
		}
		for(final Item I : loose)
			I.destroy();
	}

	protected Room woods()
	{
		if(woods==null)
		{
			final Room R=CMClass.getLocale("Woods");
			R.setRoomID("SimArea#woods");
			R.setArea(world.arena().getArea());
			final Ability light=CMClass.getAbility("Spell_Light");
			if(light!=null)
				R.addNonUninvokableEffect(light);
			R.recoverPhyStats();
			woods=R;
		}
		return woods;
	}

	/* ------------------------------------------------------------------ */
	/* what is in the census                                                */
	/* ------------------------------------------------------------------ */

	protected static boolean listed(final Ability A)
	{
		if((A==null)||(A.ID()==null)||(A.name()==null)||(A.name().trim().length()==0))
			return false;
		final String id=A.ID();
		if(id.startsWith("Gen")||id.startsWith("Std")||id.equals("ExtAbility")||id.equals("ThinAbility")||id.startsWith("Archon_"))
			return false;
		if(((A.classificationCode()&Ability.ALL_DOMAINS)==Ability.DOMAIN_ARCHON))
			return false;
		switch(A.classificationCode()&Ability.ALL_ACODES)
		{
		case Ability.ACODE_SKILL:
		case Ability.ACODE_SPELL:
		case Ability.ACODE_PRAYER:
		case Ability.ACODE_SONG:
		case Ability.ACODE_CHANT:
		case Ability.ACODE_THIEF_SKILL:
		case Ability.ACODE_SUPERPOWER:
		case Ability.ACODE_DISEASE:
		case Ability.ACODE_POISON:
			return true;
		default:
			return false;
		}
	}

	/**
	 * Why an ability is described but not used, or null if it can be used.
	 * These either go somewhere, build parts of the world, or can't mean
	 * anything in an empty room.
	 * @param A the ability
	 * @return the reason, or null
	 */
	protected static String unprobeable(final Ability A)
	{
		for(Class<?> c=A.getClass();(c!=null)&&(c!=Object.class);c=c.getSuperclass())
		{
			if(c.getSimpleName().equals("StdPlanarAbility"))
				return "It travels to another plane.";
		}
		if(CMath.bset(A.flags(),Ability.FLAG_TRANSPORTING))
			return "It moves the caster or target somewhere else.";
		final String id=A.ID();
		if(id.equals("Spell_Wish")||id.equals("Spell_LimitedWish")||id.equals("Prayer_Wish")||id.equals("Spell_TimeStop"))
			return "It needs to be told what to do, or changes the world around it.";
		return null;
	}

	protected String[] flagNames(final long flags)
	{
		final List<String> names=new ArrayList<String>();
		for(int i=0;i<Ability.FLAG_DESCS.length;i++)
		{
			if((flags&(1L<<i))!=0)
				names.add(Ability.FLAG_DESCS[i]);
		}
		return names.toArray(new String[names.size()]);
	}

	protected void loadSources()
	{
		sources=new HashMap<String, File>();
		final File root=new File(SOURCE_DIR);
		if(!root.isDirectory())
			return;
		final LinkedList<File> todo=new LinkedList<File>();
		todo.add(root);
		while(todo.size()>0)
		{
			final File dir=todo.removeFirst();
			final File[] list=dir.listFiles();
			if(list==null)
				continue;
			for(final File F : list)
			{
				if(F.isDirectory())
					todo.add(F);
				else
				if(F.getName().endsWith(".java"))
					sources.put(F.getName().substring(0,F.getName().length()-5),F);
			}
		}
	}

	protected static final Pattern ID_LITERAL = Pattern.compile("\"([A-Z][A-Za-z]+_[A-Za-z0-9_]+)\"");

	/**
	 * Adds the two hints that can only come from an ability's source: which
	 * other abilities it names, and whether it changes damage or healing
	 * amounts as they pass.
	 * @param A the ability
	 * @param row the row to add to
	 */
	protected void sourceHints(final Ability A, final MiniJSON.JSONObject row)
	{
		final File F=sources.get(A.ID());
		if(F==null)
			return;
		final String text;
		try
		{
			text=new String(Files.readAllBytes(F.toPath()),StandardCharsets.UTF_8);
		}
		catch(final Exception e)
		{
			return;
		}
		final Set<String> refs=new TreeSet<String>();
		final Matcher m=ID_LITERAL.matcher(text);
		while(m.find())
		{
			final String id=m.group(1);
			if((!id.equals(A.ID()))&&allIds.contains(id))
				refs.add(id);
		}
		if(refs.size()>0)
			row.put("refs",refs.toArray(new Object[refs.size()]));
		final boolean setsValue=text.indexOf("setValue(")>=0;
		if(setsValue&&(text.indexOf("TYP_DAMAGE")>=0))
			row.put("dmgHook",Boolean.TRUE);
		if(setsValue&&(text.indexOf("TYP_HEALING")>=0))
			row.put("healHook",Boolean.TRUE);
	}

	protected String helpFor(final Ability A)
	{
		String help=null;
		try
		{
			help=CMLib.help().getHelpText(A.ID(),null,false);
			if(help==null)
				help=CMLib.help().getHelpText(A.name(),null,false);
		}
		catch(final Exception e)
		{
			help=null;
		}
		if(help==null)
			return "";
		help=SimWorld.plain(help).replace("\r","");
		// the description follows the header lines, the last of which is Example or Usage
		final String[] lines=help.split("\n");
		int from=0;
		for(int i=0;i<lines.length;i++)
		{
			final String l=lines[i].trim();
			if(l.matches("^(Example|Usage|Commands|Shorts|Range|Targets|Quality|Use Cost|Alignment|Allows|Available|Domain|Requires|Invoked|Expertise)\\s*:.*"))
				from=i+1;
		}
		final StringBuilder s=new StringBuilder();
		for(int i=from;i<lines.length;i++)
			s.append(lines[i].trim()).append(' ');
		String desc=s.toString().replaceAll("<[^>]*>","").replaceAll("\\s+"," ").trim();
		if(desc.length()>700)
			desc=desc.substring(0,700)+"...";
		return desc;
	}

	protected MiniJSON.JSONObject describe(final Ability A, final List<CharClass> classes)
	{
		final MiniJSON.JSONObject row=SimWorld.obj();
		row.put("id",A.ID());
		row.put("name",A.name());
		row.put("type",Ability.ACODE.DESCS.get(A.classificationCode()&Ability.ALL_ACODES));
		row.put("domain",Ability.DOMAIN.DESCS.get((A.classificationCode()&Ability.ALL_DOMAINS)>>5));
		final int q=A.abstractQuality();
		row.put("quality",((q>=0)&&(q<Ability.QUALITY_DESCS.length))?Ability.QUALITY_DESCS[q]:"INDIFFERENT");
		row.put("flags",flagNames(A.flags()));
		row.put("passive",Boolean.valueOf(A.isAutoInvoked()));
		row.put("range",new Object[]{Integer.valueOf(A.minRange()),Integer.valueOf(A.maxRange())});
		final List<Object> cls=new ArrayList<Object>();
		for(final CharClass C : classes)
		{
			final int lvl=CMLib.ableMapper().getQualifyingLevel(C.ID(),false,A.ID());
			if(lvl>=0)
				cls.add(new Object[]{C.ID(),Integer.valueOf(lvl),Integer.valueOf(CMLib.ableMapper().getDefaultGain(C.ID(),false,A.ID())?1:0)});
		}
		row.put("classes",SimWorld.arr(cls));
		row.put("help",helpFor(A));
		sourceHints(A,row);
		return row;
	}

	/* ------------------------------------------------------------------ */
	/* the two mobs                                                         */
	/* ------------------------------------------------------------------ */

	protected CharClass bestClass(final Ability A, final List<CharClass> classes)
	{
		CharClass best=null;
		int bestLvl=Integer.MAX_VALUE;
		for(final CharClass C : classes)
		{
			final int lvl=CMLib.ableMapper().getQualifyingLevel(C.ID(),false,A.ID());
			if((lvl>=0)&&(lvl<bestLvl))
			{
				best=C;
				bestLvl=lvl;
			}
		}
		if(best==null)
			best=CMClass.getCharClass("Fighter");
		return best;
	}

	protected MOB makeCaster(final Ability proto, final Room R, final List<CharClass> classes)
	{
		final MOB mob=CMClass.getMOB("StdMOB");
		mob.setName("Caster");
		mob.setPlayerStats((PlayerStats)CMClass.getCommon("DefaultPlayerStats"));
		final boolean holy=CMath.bset(proto.flags(),Ability.FLAG_HOLY);
		final boolean unholy=CMath.bset(proto.flags(),Ability.FLAG_UNHOLY);
		CMLib.factions().setAlignment(mob,(holy&&!unholy)?Faction.Align.GOOD:((unholy&&!holy)?Faction.Align.EVIL:Faction.Align.NEUTRAL));
		mob.baseCharStats().setMyRace(CMClass.getRace("Human"));
		mob.baseCharStats().setStat(CharStats.STAT_GENDER,'M');
		mob.basePhyStats().setLevel(level);
		mob.basePhyStats().setAbility(CMProps.getMobHPBase());
		SimWorld.recover(mob);
		mob.bringToLife(R,true);
		CMLib.threads().deleteTick(mob,Tickable.TICKID_MOB);
		CMLib.leveler().fillOutMOB(mob,level);
		for(final int code : CharStats.CODES.BASECODES())
			mob.baseCharStats().setStat(code,18);
		final CharClass C=bestClass(proto,classes);
		if(C!=null)
		{
			mob.baseCharStats().setCurrentClass(C);
			mob.baseCharStats().setClassLevel(C,level);
		}
		// what a weapon skill does matters here, not whether this caster can hit
		mob.basePhyStats().setAttackAdjustment(mob.basePhyStats().attackAdjustment()+500);
		mob.baseState().setMana(20000);
		mob.baseState().setMovement(20000);
		mob.baseState().setHitPoints(Math.max(5000,mob.baseState().getHitPoints()));
		mob.setWimpHitPoint(0);
		SimWorld.recover(mob);
		mob.resetToMaxState();
		return mob;
	}

	protected MOB makeTarget(final Room R)
	{
		final MOB mob=CMClass.getMOB("StdMOB");
		mob.setName("the target");
		mob.baseCharStats().setMyRace(CMClass.getRace("Human"));
		mob.basePhyStats().setLevel(level);
		mob.basePhyStats().setAbility(CMProps.getMobHPBase());
		SimWorld.recover(mob);
		mob.bringToLife(R,true);
		CMLib.threads().deleteTick(mob,Tickable.TICKID_MOB);
		CMLib.leveler().fillOutMOB(mob,level);
		// hit points stay what the level gives: some abilities take a share of
		// them, and nothing can kill the target here anyway
		mob.baseState().setMana(Math.max(1000,mob.baseState().getMana()));
		mob.baseState().setMovement(Math.max(1000,mob.baseState().getMovement()));
		mob.setWimpHitPoint(0);
		SimWorld.recover(mob);
		mob.resetToMaxState();
		return mob;
	}

	protected void equip(final MOB mob, final String[] kit)
	{
		for(final String id : kit)
		{
			Item I=CMClass.getWeapon(id);
			if(I==null)
				I=CMClass.getArmor(id);
			if(I==null)
				continue;
			I.basePhyStats().setLevel(1);
			I.recoverPhyStats();
			mob.addItem(I);
			if(I instanceof Weapon)
				I.wearAt(Wearable.WORN_WIELD);
			else
				I.wearAt(Wearable.WORN_HELD);
		}
		SimWorld.forgetWielded(mob);
		SimWorld.recover(mob);
	}

	/* ------------------------------------------------------------------ */
	/* measuring a mob                                                      */
	/* ------------------------------------------------------------------ */

	protected String[] snapNames()
	{
		if(snapNames==null)
		{
			final List<String> names=new ArrayList<String>();
			for(final int code : CharStats.CODES.ALLCODES())
				names.add(CharStats.CODES.NAME(code));
			names.addAll(Arrays.asList("ARMOR","ATTACK","DAMAGE","SPEED","LEVEL","DEFENCE","PROWESS","MAXHP","MAXMANA","MAXMOVE"));
			snapNames=names.toArray(new String[names.size()]);
		}
		return snapNames;
	}

	protected double[] snap(final MOB M)
	{
		final int[] codes=CharStats.CODES.ALLCODES();
		final Set<Integer> saves=new HashSet<Integer>();
		for(final int code : CharStats.CODES.SAVING_THROWS())
			saves.add(Integer.valueOf(code));
		final double[] v=new double[codes.length+10];
		for(int i=0;i<codes.length;i++)
		{
			if(codes[i]==CharStats.STAT_GENDER)
				v[i]=0;
			else
				v[i]=saves.contains(Integer.valueOf(codes[i]))?M.charStats().getSave(codes[i]):M.charStats().getStat(codes[i]);
		}
		int at=codes.length;
		v[at++]=M.phyStats().armor();
		v[at++]=M.phyStats().attackAdjustment();
		v[at++]=M.phyStats().damage();
		v[at++]=M.phyStats().speed();
		v[at++]=M.phyStats().level();
		v[at++]=-CMLib.combat().adjustedArmor(M);
		v[at++]=CMLib.combat().adjustedAttackBonus(M,null);
		v[at++]=M.maxState().getHitPoints();
		v[at++]=M.maxState().getMana();
		v[at++]=M.maxState().getMovement();
		return v;
	}

	protected void mergeDiff(final Map<String, Double> into, final double[] before, final double[] after)
	{
		final String[] names=snapNames();
		for(int i=0;i<names.length;i++)
		{
			final double d=after[i]-before[i];
			if(Math.abs(d)<0.005)
				continue;
			final Double had=into.get(names[i]);
			if((had==null)||(Math.abs(d)>Math.abs(had.doubleValue())))
				into.put(names[i],Double.valueOf(Math.round(d*100.0)/100.0));
		}
	}

	protected static void flagDiff(final Set<String> on, final Set<String> off, final int before, final int after, final String[] names)
	{
		for(int i=0;i<names.length;i++)
		{
			final int bit=1<<i;
			if(((before&bit)==0)&&((after&bit)!=0))
				on.add(names[i]);
			else
			if(((before&bit)!=0)&&((after&bit)==0))
				off.add(names[i]);
		}
	}

	protected int ticksLeft(final Ability A)
	{
		try
		{
			if(tickDownField==null)
			{
				Class<?> c=A.getClass();
				while((c!=null)&&(!c.getSimpleName().equals("StdAbility")))
					c=c.getSuperclass();
				if(c==null)
					return -1;
				tickDownField=c.getDeclaredField("tickDown");
				tickDownField.setAccessible(true);
			}
			return tickDownField.getInt(A);
		}
		catch(final Exception e)
		{
			return -1;
		}
	}

	protected static MiniJSON.JSONObject mapJson(final Map<String, Double> m)
	{
		final MiniJSON.JSONObject o=SimWorld.obj();
		for(final Map.Entry<String, Double> e : m.entrySet())
			o.put(e.getKey(),e.getValue());
		return o;
	}

	/* ------------------------------------------------------------------ */
	/* using an ability                                                     */
	/* ------------------------------------------------------------------ */

	protected void arrange(final String setup, final MOB caster, final MOB target)
	{
		caster.makePeace(true);
		target.makePeace(true);
		if(setup.equals("combat"))
		{
			caster.setVictim(target);
			target.setVictim(caster);
			caster.setRangeToTarget(0);
			target.setRangeToTarget(0);
		}
		else
		if(setup.equals("sleeping"))
			target.basePhyStats().setDisposition(target.basePhyStats().disposition()|PhyStats.IS_SLEEPING);
		else
		if(setup.equals("sitting"))
			target.basePhyStats().setDisposition(target.basePhyStats().disposition()|PhyStats.IS_SITTING);
		else
		if(setup.equals("hidden"))
			caster.basePhyStats().setDisposition(caster.basePhyStats().disposition()|PhyStats.IS_HIDDEN);
		else
		if(setup.equals("blind"))
			target.basePhyStats().setSensesMask(target.basePhyStats().sensesMask()|PhyStats.CAN_NOT_SEE);
		caster.recoverPhyStats();
		target.recoverPhyStats();
	}

	protected Attempt attempt(final Ability proto, final int kit, final Room R, final boolean auto, final boolean atTarget, final List<CharClass> classes)
	{
		final Attempt out=new Attempt();
		room=R;
		final boolean simClock=SimTime.available();
		final long frozenAt=System.currentTimeMillis();
		if(simClock)
			SimTime.start(frozenAt);
		MOB caster=null;
		MOB target=null;
		final CensusProbe probe=new CensusProbe();
		final Ear session=new Ear();
		try
		{
			caster=makeCaster(proto,R,classes);
			target=makeTarget(R);
			equip(caster,KITS[kit]);
			equip(target,KITS[0]);
			final Ability A=CMClass.getAbility(proto.ID());
			A.setProficiency(100);
			caster.addAbility(A);
			final Set<Ability> roomEffects=Collections.newSetFromMap(new IdentityHashMap<Ability, Boolean>());
			for(final Enumeration<Ability> a=R.effects();a.hasMoreElements();)
				roomEffects.add(a.nextElement());
			CMLib.awards().giveAutoProperties(caster,false);
			CMLib.awards().giveAutoProperties(target,false);
			SimWorld.recover(caster);
			caster.resetToMaxState();
			SimWorld.recover(target);
			target.resetToMaxState();
			final Baseline baseC=new Baseline(caster);
			final Baseline baseT=new Baseline(target);
			final int senses0=target.basePhyStats().sensesMask();
			freeze(baseC,baseT,roomEffects);
			final double[] snapC=snap(caster);
			final double[] snapT=snap(target);
			final int dispC=caster.phyStats().disposition();
			final int dispT=target.phyStats().disposition();
			final int sensC=caster.phyStats().sensesMask();
			final int sensT=target.phyStats().sensesMask();
			final int[] cost=A.usageCost(caster,false);
			targetHp=target.maxState().getHitPoints();
			probe.attacker=caster;
			probe.target=target;
			R.addBehavior(probe);
			session.setMob(caster);
			caster.setSession(session);

			final int q=proto.abstractQuality();
			final boolean malicious=(q==Ability.QUALITY_MALICIOUS)||atTarget;
			final Physical given=malicious?target:(((q==Ability.QUALITY_BENEFICIAL_OTHERS)||(q==Ability.QUALITY_OK_OTHERS))?caster:null);

			final Map<String, Double> diffC=new TreeMap<String, Double>();
			final Map<String, Double> diffT=new TreeMap<String, Double>();
			final Set<String> onC=new TreeSet<String>();
			final Set<String> offC=new TreeSet<String>();
			final Set<String> onT=new TreeSet<String>();
			final Set<String> offT=new TreeSet<String>();
			final Map<String, Integer> fxC=new TreeMap<String, Integer>();
			final Map<String, Integer> fxT=new TreeMap<String, Integer>();
			final MiniJSON.JSONObject setups=SimWorld.obj();
			boolean dotDone=false;
			double dot=0;
			double regenC=0;
			long kills=0;
			long drainMana=0;
			long drainMove=0;
			long selfDamage=0;
			int primaryOk=0;
			int primaryN=0;
			int moved=0;
			final int setupCount=auto?1:(malicious?SETUPS.length:2);
			for(int s=0;s<setupCount;s++)
			{
				final String setup=SETUPS[s];
				final boolean primary=(s<2);
				int ok=0;
				long dmg=0;
				final int tries=primary?TRIES:6;
				for(int i=0;i<tries;i++)
				{
					if(simClock)
						SimTime.set(frozenAt);
					if(target.basePhyStats().sensesMask()!=senses0)
						target.basePhyStats().setSensesMask(senses0);
					freeze(baseC,baseT,roomEffects);
					probe.active=false;
					arrange(setup,caster,target);
					final Set<String> beforeC=effectIds(caster);
					final Set<String> beforeT=effectIds(target);
					final int mana0=target.curState().getMana();
					final int move0=target.curState().getMovement();
					session.clear();
					probe.reset();
					probe.active=true;
					boolean worked;
					try
					{
						worked=A.invoke(caster,new XVector<String>(),given,auto,level);
					}
					catch(final Throwable t)
					{
						worked=false;
						out.error=t.getClass().getSimpleName()+": "+t.getMessage();
					}
					probe.active=false;
					if((caster.location()!=R)||(target.location()!=R))
					{
						moved++;
						if(caster.location()!=R)
							R.bringMobHere(caster,false);
						if(target.location()!=R)
							R.bringMobHere(target,false);
					}
					dmg+=probe.dmgToTarget;
					if(probe.targetKilled)
						kills++;
					if(worked)
					{
						ok++;
						if(primary)
						{
							selfDamage+=probe.dmgToAttacker;
							drainMana+=Math.max(0,mana0-target.curState().getMana());
							drainMove+=Math.max(0,move0-target.curState().getMovement());
							SimWorld.recover(caster);
							SimWorld.recover(target);
							mergeDiff(diffC,snapC,snap(caster));
							mergeDiff(diffT,snapT,snap(target));
							flagDiff(onC,offC,dispC,caster.phyStats().disposition(),PhyStats.IS_CODES);
							flagDiff(onT,offT,dispT,target.phyStats().disposition(),PhyStats.IS_CODES);
							flagDiff(onC,offC,sensC,caster.phyStats().sensesMask(),PhyStats.CAN_SEE_CODES);
							flagDiff(onT,offT,sensT,target.phyStats().sensesMask(),PhyStats.CAN_SEE_CODES);
							final List<Ability> newC=new ArrayList<Ability>();
							final List<Ability> newT=new ArrayList<Ability>();
							for(final Enumeration<Ability> a=caster.effects();a.hasMoreElements();)
							{
								final Ability E=a.nextElement();
								if((E!=null)&&(!beforeC.contains(E.ID()))&&(!E.ID().equals(HOUSEKEEPING_EFFECT)))
								{
									newC.add(E);
									fxC.put(E.ID(),Integer.valueOf(ticksLeft(E)));
								}
							}
							for(final Enumeration<Ability> a=target.effects();a.hasMoreElements();)
							{
								final Ability E=a.nextElement();
								if((E!=null)&&(!beforeT.contains(E.ID()))&&(!E.ID().equals(HOUSEKEEPING_EFFECT)))
								{
									newT.add(E);
									fxT.put(E.ID(),Integer.valueOf(ticksLeft(E)));
								}
							}
							if((!dotDone)&&((newC.size()>0)||(newT.size()>0)))
							{
								dotDone=true;
								final long before=probe.dmgToTarget;
								final long healBefore=probe.healedAttacker;
								final Map<String, long[]> direct=new TreeMap<String, long[]>(probe.dmgTypes);
								probe.active=true;
								try
								{
									for(int t=0;t<DOT_TICKS;t++)
									{
										if(simClock)
											SimTime.advance(CMProps.getTickMillis());
										for(final Ability E : newT)
										{
											if((target.fetchEffect(E.ID())==E)&&(!E.tick(target,Tickable.TICKID_MOB)))
											{
												E.unInvoke();
												target.delEffect(E);
											}
										}
										for(final Ability E : newC)
										{
											if((caster.fetchEffect(E.ID())==E)&&(!E.tick(caster,Tickable.TICKID_MOB)))
											{
												E.unInvoke();
												caster.delEffect(E);
											}
										}
									}
								}
								catch(final Throwable t)
								{
									out.error=t.getClass().getSimpleName()+": "+t.getMessage();
								}
								probe.active=false;
								dot=(probe.dmgToTarget-before)/(double)DOT_TICKS;
								regenC=(probe.healedAttacker-healBefore)/(double)DOT_TICKS;
								if(dot>0)
								{
									// what the ticks added, by element
									final List<Object> dotTypes=new ArrayList<Object>();
									for(final Map.Entry<String, long[]> e : probe.dmgTypes.entrySet())
									{
										final long[] was=direct.get(e.getKey());
										final long extra=e.getValue()[1]-((was==null)?0:was[1]);
										if(extra>0)
											dotTypes.add(e.getKey());
									}
									out.json.put("dotTypes",SimWorld.arr(dotTypes));
								}
								probe.dmgTypes.clear();
								probe.dmgTypes.putAll(direct);
								if((caster.location()!=R)||(target.location()!=R))
								{
									R.bringMobHere(caster,false);
									R.bringMobHere(target,false);
								}
							}
						}
					}
					else
					if(out.failText.length()==0)
						out.failText=tidy(session.heard(),caster,target);
				}
				final MiniJSON.JSONObject su=SimWorld.obj();
				su.put("ok",Integer.valueOf(ok));
				su.put("n",Integer.valueOf(tries));
				su.put("dmg",round1(dmg/(double)tries));
				setups.put(setup,su);
				if(primary)
				{
					primaryOk+=ok;
					primaryN+=tries;
				}
				if(ok>0)
					out.worked=true;
			}
			freeze(baseC,baseT,roomEffects);

			out.json.put("mode",auto?"forced":"cast");
			out.json.put("kit",KIT_NAMES[kit]);
			out.json.put("where",(R==world.arena())?"indoors":"woods");
			out.json.put("setups",setups);
			out.json.put("cost",new Object[]{Integer.valueOf(cost[0]),Integer.valueOf(cost[1]),Integer.valueOf(cost[2])});
			final List<Object> types=new ArrayList<Object>();
			for(final Map.Entry<String, long[]> e : probe.dmgTypes.entrySet())
			{
				final MiniJSON.JSONObject t=SimWorld.obj();
				final int bar=e.getKey().indexOf('|');
				t.put("element",e.getKey().substring(0,bar));
				t.put("by",e.getKey().substring(bar+1));
				t.put("hits",Long.valueOf(e.getValue()[0]));
				t.put("mean",round1(e.getValue()[1]/(double)Math.max(1,e.getValue()[0])));
				types.add(t);
			}
			out.json.put("damage",SimWorld.arr(types));
			out.json.put("resists",probe.resists.toArray(new Object[probe.resists.size()]));
			if(dot>0)
				out.json.put("dot",round1(dot));
			if(regenC>0)
				out.json.put("regen",round1(regenC));
			if(kills>0)
				out.json.put("kills",Long.valueOf(kills));
			if(moved>0)
				out.json.put("moved",Integer.valueOf(moved));
			final int oks=Math.max(1,primaryOk);
			if(selfDamage>0)
				out.json.put("selfDamage",round1(selfDamage/(double)oks));
			if(drainMana>0)
				out.json.put("drainMana",round1(drainMana/(double)oks));
			if(drainMove>0)
				out.json.put("drainMove",round1(drainMove/(double)oks));
			if(probe.healedAttacker>0)
				out.json.put("healSelf",round1(probe.healedAttacker/(double)Math.max(1,primaryN)));
			if(probe.healedTarget>0)
				out.json.put("healTarget",round1(probe.healedTarget/(double)Math.max(1,primaryN)));
			out.json.put("caster",side(diffC,onC,offC,fxC));
			out.json.put("target",side(diffT,onT,offT,fxT));
		}
		catch(final Throwable t)
		{
			out.error=t.getClass().getSimpleName()+": "+t.getMessage();
		}
		finally
		{
			if(simClock)
			{
				SimTime.set(frozenAt);
				SimTime.stop();
			}
			probe.active=false;
			R.delBehavior(probe);
			try
			{
				if(caster!=null)
				{
					caster.setSession(null);
					caster.makePeace(true);
					caster.destroy();
				}
				if(target!=null)
				{
					target.makePeace(true);
					target.destroy();
				}
				cleanArena(null,null,Collections.<Ability>emptySet());
				destroyArenaItems();
				final Ability light=CMClass.getAbility("Spell_Light");
				if((light!=null)&&(R.fetchEffect("Spell_Light")==null))
					R.addNonUninvokableEffect(light);
				R.recoverPhyStats();
			}
			catch(final Throwable t)
			{
				if(out.error==null)
					out.error=t.getClass().getSimpleName()+": "+t.getMessage();
			}
			room=null;
		}
		return out;
	}

	protected static MiniJSON.JSONObject side(final Map<String, Double> diff, final Set<String> on, final Set<String> off, final Map<String, Integer> fx)
	{
		final MiniJSON.JSONObject o=SimWorld.obj();
		if(diff.size()>0)
			o.put("stats",mapJson(diff));
		if(on.size()>0)
			o.put("gains",on.toArray(new Object[on.size()]));
		if(off.size()>0)
			o.put("loses",off.toArray(new Object[off.size()]));
		if(fx.size()>0)
		{
			final MiniJSON.JSONObject f=SimWorld.obj();
			for(final Map.Entry<String, Integer> e : fx.entrySet())
				f.put(e.getKey(),e.getValue());
			o.put("effects",f);
		}
		return o;
	}

	protected MiniJSON.JSONObject probeAbility(final Ability proto, final List<CharClass> classes)
	{
		final MiniJSON.JSONObject row=describe(proto,classes);
		final String why=unprobeable(proto);
		if(why!=null)
		{
			row.put("skipped",why);
			return row;
		}
		final int type=proto.classificationCode()&Ability.ALL_ACODES;
		final boolean physical=(type==Ability.ACODE_SKILL)||(type==Ability.ACODE_THIEF_SKILL);
		final boolean ailment=(type==Ability.ACODE_DISEASE)||(type==Ability.ACODE_POISON);
		final int kits=physical?KITS.length:1;
		Attempt best=null;
		Attempt firstFail=null;
		String error=null;
		for(int k=0;(k<kits)&&(best==null);k++)
		{
			for(int r=0;(r<2)&&(best==null);r++)
			{
				final Room R=(r==0)?world.arena():woods();
				if(!ailment)
				{
					final Attempt a=attempt(proto,k,R,false,false,classes);
					if(a.error!=null)
						error=a.error;
					if(a.worked)
						best=a;
					else
					if(firstFail==null)
						firstFail=a;
				}
				// forcing an ability skips its cost and its own checks, so only
				// the first kit and room are worth forcing
				if((best==null)&&(k==0)&&(r==0))
				{
					final Attempt a=attempt(proto,k,R,true,false,classes);
					if(a.error!=null)
						error=a.error;
					if(a.worked)
						best=a;
					else
					if(firstFail==null)
						firstFail=a;
				}
				if(ailment)
					break;
			}
		}
		if((best==null)&&(!ailment)&&(proto.abstractQuality()!=Ability.QUALITY_MALICIOUS))
		{
			// some abilities that don't call themselves attacks still want a victim
			final Attempt a=attempt(proto,0,world.arena(),false,true,classes);
			if(a.error!=null)
				error=a.error;
			if(a.worked)
			{
				a.json.put("aimed",Boolean.TRUE);
				best=a;
			}
		}
		if(best!=null)
			row.put("probe",best.json);
		else
		{
			row.put("failed",((firstFail==null)||(firstFail.failText.length()==0))?"It did nothing when used.":firstFail.failText);
		}
		if(error!=null)
			row.put("error",error);
		return row;
	}

	/* ------------------------------------------------------------------ */
	/* running the census                                                   */
	/* ------------------------------------------------------------------ */

	protected List<CharClass> classList()
	{
		final List<CharClass> classes=new ArrayList<CharClass>();
		for(final Enumeration<CharClass> c=CMClass.charClasses();c.hasMoreElements();)
		{
			final CharClass C=c.nextElement();
			if((C!=null)&&(!C.ID().equals("StdCharClass")))
				classes.add(C);
		}
		return classes;
	}

	public synchronized MiniJSON.JSONObject start(final MiniJSON.JSONObject req)
	{
		level=Math.max(1,Math.min(SimWorld.num(req,"level",91),CMProps.getIntVar(CMProps.Int.LASTPLAYERLEVEL)));
		queue.clear();
		rows.clear();
		next=0;
		finished=null;
		startedAt=System.currentTimeMillis();
		allIds=new TreeSet<String>();
		for(final Enumeration<Ability> a=CMClass.abilities();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if(A!=null)
				allIds.add(A.ID());
		}
		loadSources();
		final Set<String> only=new HashSet<String>();
		for(final Object o : SimWorld.list(req,"only"))
			only.add(o.toString());
		for(final Enumeration<Ability> a=CMClass.abilities();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if(listed(A)&&((only.size()==0)||only.contains(A.ID())))
				queue.add(A.ID());
		}
		Collections.sort(queue);
		return status();
	}

	public synchronized MiniJSON.JSONObject step(final MiniJSON.JSONObject req) throws SimException
	{
		if((queue.size()==0)||(finished!=null))
			return status();
		final long budget=Math.max(100,Math.min(SimWorld.num(req,"millis",2000),20000));
		final long began=System.currentTimeMillis();
		final List<CharClass> classes=classList();
		while((next<queue.size())&&((System.currentTimeMillis()-began)<budget))
		{
			final String id=queue.get(next++);
			current=id;
			final Ability proto=CMClass.getAbilityPrototype(id);
			if(proto==null)
				continue;
			try
			{
				rows.add(probeAbility(proto,classes));
			}
			catch(final Throwable t)
			{
				final MiniJSON.JSONObject row=SimWorld.obj();
				row.put("id",id);
				row.put("name",proto.name());
				row.put("error",t.getClass().getSimpleName()+": "+t.getMessage());
				rows.add(row);
			}
		}
		if(next>=queue.size())
			finish(classes);
		return status();
	}

	protected void finish(final List<CharClass> classes) throws SimException
	{
		final MiniJSON.JSONObject out=SimWorld.obj();
		out.put("level",Integer.valueOf(level));
		out.put("built",Long.valueOf(System.currentTimeMillis()));
		out.put("targetHp",Integer.valueOf(targetHp));
		out.put("seconds",Long.valueOf((System.currentTimeMillis()-startedAt)/1000));
		final List<Object> cls=new ArrayList<Object>();
		for(final CharClass C : classes)
		{
			final MiniJSON.JSONObject c=SimWorld.obj();
			c.put("id",C.ID());
			c.put("name",C.name());
			c.put("base",C.baseClass());
			c.put("playable",Boolean.valueOf(CMath.bset(C.availabilityCode(),Area.THEME_FANTASY)&&(!CMath.bset(C.availabilityCode(),Area.THEME_SKILLONLYMASK))));
			cls.add(c);
		}
		out.put("classes",SimWorld.arr(cls));
		out.put("abilities",SimWorld.arr(rows));
		finished=out;
		try
		{
			final File F=new File(CACHE_FILE);
			if(F.getParentFile()!=null)
				F.getParentFile().mkdirs();
			Files.write(F.toPath(),out.toString().getBytes(StandardCharsets.UTF_8));
		}
		catch(final Exception e)
		{
			throw new SimException("The census finished but could not be saved to "+CACHE_FILE+": "+e.getMessage());
		}
	}

	protected static String field(final String line, final String key)
	{
		final Matcher m=Pattern.compile("\\b"+key+"=\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(line);
		return m.find()?m.group(1).replace("\\\"","\""):"";
	}

	/**
	 * The rewards the achievements file gives for remorting with 30, 60 or 90
	 * levels in a class.  Each is an account achievement that counts remorts
	 * made while holding that many levels of the class.
	 * @return the rewards, one row per achievement
	 * @throws SimException if the file can't be read
	 */
	public MiniJSON.JSONObject remortRewards() throws SimException
	{
		final List<Object> rows=new ArrayList<Object>();
		final File F=new File("resources/achievements.ini");
		final List<String> lines;
		try
		{
			lines=Files.readAllLines(F.toPath(),StandardCharsets.ISO_8859_1);
		}
		catch(final Exception e)
		{
			throw new SimException("Could not read "+F.getPath()+": "+e.getMessage());
		}
		final Pattern mask=Pattern.compile("-ANYCLASSLEVEL \\+(\\w+) \\+>(\\d+)");
		final Pattern num=Pattern.compile("\\bNUM=(\\d+)");
		for(final String line : lines)
		{
			if(line.startsWith("#")||(line.indexOf("EVENT=\"REMORT\"")<0))
				continue;
			final Matcher mm=mask.matcher(field(line,"PLAYERMASK"));
			final Matcher nm=num.matcher(line);
			if((!mm.find())||(!nm.find()))
				continue;
			final MiniJSON.JSONObject row=SimWorld.obj();
			row.put("class",mm.group(1));
			row.put("levels",Integer.valueOf(CMath.s_int(mm.group(2))+1));
			row.put("times",Integer.valueOf(CMath.s_int(nm.group(1))));
			row.put("display",field(line,"DISPLAY"));
			row.put("title",field(line,"TITLE"));
			row.put("reward",field(line,"REWARDS"));
			row.put("account",Boolean.valueOf(line.startsWith("ACCT_")));
			rows.add(row);
		}
		final MiniJSON.JSONObject out=SimWorld.obj();
		out.put("rewards",SimWorld.arr(rows));
		out.put("remortMask",CMProps.getVar(CMProps.Str.REMORTMASK));
		out.put("remortRetain",CMProps.getVar(CMProps.Str.REMORTRETAIN));
		return out;
	}

	public synchronized MiniJSON.JSONObject status()
	{
		final MiniJSON.JSONObject o=SimWorld.obj();
		o.put("total",Integer.valueOf(queue.size()));
		o.put("done",Integer.valueOf(next));
		o.put("current",current);
		o.put("finished",Boolean.valueOf(finished!=null));
		o.put("saved",Boolean.valueOf(new File(CACHE_FILE).isFile()));
		o.put("level",Integer.valueOf(level));
		return o;
	}

	/**
	 * The finished census, from this run or the saved file.
	 * @return the census, or an object with "missing" set when there is none
	 * @throws SimException if the saved file can't be read
	 */
	public synchronized MiniJSON.JSONObject data() throws SimException
	{
		if(finished!=null)
			return finished;
		final File F=new File(CACHE_FILE);
		if(!F.isFile())
		{
			final MiniJSON.JSONObject o=SimWorld.obj();
			o.put("missing",Boolean.TRUE);
			return o;
		}
		try
		{
			finished=new MiniJSON().parseObject(new String(Files.readAllBytes(F.toPath()),StandardCharsets.UTF_8));
			return finished;
		}
		catch(final Exception e)
		{
			throw new SimException("The saved census could not be read: "+e.getMessage());
		}
	}
}
