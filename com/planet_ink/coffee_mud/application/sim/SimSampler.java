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
import com.planet_ink.coffee_mud.Common.FakeSession;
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
 * Runs ONE action many times against a frozen context and reports what
 * happened: how often it worked, how much damage it did, what it cost, and
 * what effects it left behind.
 *
 * No ticks happen.  Before every sample both mobs are put back exactly as
 * they started -- hit points, mana, effects, equipment condition, cooldowns,
 * proficiency, combat state -- so every sample sees the same world.  Death is
 * vetoed and counted rather than allowed, since a real death would hand out
 * experience and remove the target.
 *
 * @author Count Infinity
 */
public class SimSampler
{
	protected static final int	MAX_SAMPLES		= 100000;
	protected static final long	MAX_RUN_MILLIS	= 60000;
	protected static final int	MAX_BINS		= 30;
	protected static final long	RECENT_USE_MILLIS = 10000;
	/**
	 * An effect the engine itself puts on every mob the first time a message
	 * reaches it, and rebuilds at some cost whenever it goes missing.  It is
	 * part of the mob, not a result of the action, so it is never reset.
	 */
	protected static final String HOUSEKEEPING_EFFECT = "AutoAwards";

	protected final SimWorld world;
	protected final Map<Class<?>, Field> castHelpFields = new HashMap<Class<?>, Field>();

	public SimSampler(final SimWorld world)
	{
		this.world=world;
	}

	/**
	 * Sits in the arena and watches every message that goes by.
	 */
	public static class Probe extends StdBehavior
	{
		public MOB		attacker		= null;
		public MOB		target			= null;
		public boolean	active			= false;
		public long		dmgToTarget		= 0;
		public int		dmgMsgs			= 0;
		public long		dmgToAttacker	= 0;
		public long		healed			= 0;
		public boolean	missed			= false;
		public boolean	targetKilled	= false;
		public boolean	attackerKilled	= false;
		public boolean	fumbled			= false;
		public final Map<String, long[]> tools = new TreeMap<String, long[]>();

		@Override
		public String ID()
		{
			return "SimProbe";
		}

		public void reset()
		{
			dmgToTarget=0;
			dmgMsgs=0;
			dmgToAttacker=0;
			healed=0;
			missed=false;
			targetKilled=false;
			attackerKilled=false;
			fumbled=false;
		}

		@Override
		public boolean okMessage(final Environmental host, final CMMsg msg)
		{
			if(active)
				SimWorld.classHeals(msg);
			if(active&&(!SimWorld.classAllows(attacker,msg)))
			{
				fumbled=true;
				return false;
			}
			if(((msg.sourceMinor()==CMMsg.TYP_DEATH)||(msg.targetMinor()==CMMsg.TYP_DEATH)||(msg.othersMinor()==CMMsg.TYP_DEATH))
			&&((msg.source()==attacker)||(msg.source()==target)))
			{
				if(msg.source()==target)
					targetKilled=true;
				else
					attackerKilled=true;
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
			if(msg.targetMinor()==CMMsg.TYP_DAMAGE)
			{
				if(msg.target()==target)
				{
					if(msg.value()>0)
					{
						dmgToTarget+=msg.value();
						dmgMsgs++;
						final String tool=(msg.tool()==null)?"(nothing)":
							((msg.tool() instanceof Ability)?msg.tool().ID():SimWorld.plain(msg.tool().name()));
						long[] t=tools.get(tool);
						if(t==null)
						{
							t=new long[2];
							tools.put(tool,t);
						}
						t[0]++;
						t[1]+=msg.value();
					}
				}
				else
				if(msg.target()==attacker)
					dmgToAttacker+=Math.max(0,msg.value());
			}
			else
			if(msg.targetMinor()==CMMsg.TYP_HEALING)
				healed+=Math.max(0,msg.value());
			else
			if((msg.sourceMinor()==CMMsg.TYP_ATTACKMISS)&&(msg.source()==attacker))
				missed=true;
		}
	}

	/**
	 * A session with nobody on the other end, which keeps what the attacker
	 * is told during one sample, with the perspective tags filled in the way
	 * a real player would see them.
	 */
	public static class Ear extends FakeSession
	{
		protected final StringBuilder heard = new StringBuilder();

		public void clear()
		{
			heard.setLength(0);
		}

		public String heard()
		{
			return heard.toString();
		}

		protected void hear(final Physical source, final Environmental target, final Environmental tool, final String msg)
		{
			if(msg==null)
				return;
			String s=msg;
			try
			{
				s=CMLib.coffeeFilter().fullOutFilter(this,mob(),source,target,tool,msg,false);
			}
			catch(final Exception e)
			{
				s=msg;
			}
			if(heard.length()<4000)
				heard.append(s).append(' ');
		}

		@Override
		public void onlyPrint(final String msg, final boolean noCache)
		{
			if((msg!=null)&&(heard.length()<4000))
				heard.append(msg).append(' ');
		}

		@Override
		public void stdPrint(final Physical source, final Environmental target, final Environmental tool, final String msg)
		{
			hear(source,target,tool,msg);
		}

		@Override
		public void stdPrintln(final Physical source, final Environmental target, final Environmental tool, final String msg)
		{
			hear(source,target,tool,msg);
		}

		@Override
		public void print(final Physical source, final Environmental target, final Environmental tool, final String msg)
		{
			hear(source,target,tool,msg);
		}

		@Override
		public void println(final Physical source, final Environmental target, final Environmental tool, final String msg)
		{
			hear(source,target,tool,msg);
		}
	}

	/**
	 * Carried items that plainly can't matter to a fight -- not worn, no
	 * properties, no behaviors -- taken off a mob for the length of a run.
	 * Every message in the room is offered to every item a mob holds, so a
	 * pack of two hundred spare items makes each sample several times slower.
	 */
	protected static class Stash
	{
		final MOB				mob;
		final List<Item>		items	= new ArrayList<Item>();
		final List<Container>	inside	= new ArrayList<Container>();
		final List<Item>		order	= new ArrayList<Item>();

		Stash(final MOB mob)
		{
			this.mob=mob;
		}

		/**
		 * Whether a carried item can only matter once it is worn or used: it
		 * is not worn, has no behaviors, and every effect on it is a builder
		 * property other than the Prop_Have family (which work from the pack).
		 * @param I the item
		 * @return true if it can be set aside
		 */
		static boolean plain(final Item I)
		{
			if((!I.amWearingAt(Wearable.IN_INVENTORY))||(I.numBehaviors()>0))
				return false;
			for(final Enumeration<Ability> a=I.effects();a.hasMoreElements();)
			{
				final Ability A=a.nextElement();
				if((A!=null)&&((!A.ID().startsWith("Prop_"))||A.ID().startsWith("Prop_Have")))
					return false;
			}
			return true;
		}

		/**
		 * Takes the plain items off the mob, then puts them straight back if
		 * doing so changed anything on the mob's sheet.
		 * @return true if the items stayed off
		 */
		boolean take()
		{
			final String before=sheetKey(mob);
			order.clear();
			for(int i=0;i<mob.numItems();i++)
			{
				final Item I=mob.getItem(i);
				if(I!=null)
					order.add(I);
			}
			final Set<Item> out=Collections.newSetFromMap(new IdentityHashMap<Item, Boolean>());
			for(int i=0;i<mob.numItems();i++)
			{
				final Item I=mob.getItem(i);
				if((I!=null)&&plain(I))
					out.add(I);
			}
			// an item can't go if something that is staying is inside it
			boolean changed=true;
			while(changed)
			{
				changed=false;
				for(int i=0;i<mob.numItems();i++)
				{
					final Item I=mob.getItem(i);
					if((I!=null)&&(!out.contains(I))&&(I.container()!=null)&&(out.remove(I.container())))
						changed=true;
				}
			}
			for(int i=0;i<mob.numItems();i++)
			{
				final Item I=mob.getItem(i);
				if((I!=null)&&(out.contains(I)))
				{
					items.add(I);
					inside.add(I.container());
				}
			}
			for(final Item I : items)
				mob.delItem(I);
			SimWorld.recover(mob);
			mob.resetToMaxState();
			if(!sheetKey(mob).equals(before))
			{
				giveBack();
				return false;
			}
			return items.size()>0;
		}

		/**
		 * Puts the set-aside items back, in their original places in the
		 * inventory, so item positions and saved files don't change.
		 */
		/**
		 * Follows items that were destroyed and replaced during the run, so
		 * the replacements go back where the originals were.
		 * @param replaced original to replacement
		 */
		void follow(final Map<Item,Item> replaced)
		{
			for(int i=0;i<order.size();i++)
			{
				final Item R=replaced.get(order.get(i));
				if(R!=null)
					order.set(i,R);
			}
		}

		void giveBack()
		{
			if(items.size()>0)
			{
				final Set<Item> known=Collections.newSetFromMap(new IdentityHashMap<Item, Boolean>());
				known.addAll(order);
				final List<Item> extras=new ArrayList<Item>();
				final List<Item> now=new ArrayList<Item>();
				for(int i=0;i<mob.numItems();i++)
				{
					final Item I=mob.getItem(i);
					if(I!=null)
					{
						now.add(I);
						if(!known.contains(I))
							extras.add(I);
					}
				}
				for(final Item I : now)
					mob.delItem(I);
				final Map<Item,Container> wasIn=new IdentityHashMap<Item,Container>();
				for(int i=0;i<items.size();i++)
					wasIn.put(items.get(i),inside.get(i));
				for(final Item I : order)
				{
					if(I.amDestroyed())
						continue;
					mob.addItem(I);
					if(wasIn.containsKey(I))
						I.setContainer(wasIn.get(I));
				}
				for(final Item I : extras)
					mob.addItem(I);
			}
			items.clear();
			inside.clear();
			order.clear();
			SimWorld.recover(mob);
			mob.resetToMaxState();
		}

		static String sheetKey(final MOB M)
		{
			final StringBuilder s=new StringBuilder(SimWorld.sheet(M).toString());
			for(final int code : CharStats.CODES.ALLCODES())
				s.append(',').append(M.charStats().getStat(code));
			return s.toString();
		}
	}

	/**
	 * A shallow copy of every instance field of one object, so the object can
	 * be put back the way it was.
	 *
	 * Skills and effects keep private bookkeeping between uses -- who was last
	 * backstabbed, whether this round's dodge is spent, when a prayer may next
	 * be cast -- that the game clears on a tick or lets expire by the clock.
	 * No ticks happen here and thousands of samples share one second, so that
	 * bookkeeping has to be rewound by hand or the second sample is not the
	 * same experiment as the first.
	 */
	protected static class FieldSnapshot
	{
		protected static final Map<Class<?>, Field[]> FIELDS = new HashMap<Class<?>, Field[]>();

		final Object	obj;
		final Field[]	fields;
		final Object[]	values;

		FieldSnapshot(final Object obj)
		{
			this.obj=obj;
			this.fields=fieldsOf(obj.getClass());
			this.values=new Object[fields.length];
			for(int i=0;i<fields.length;i++)
			{
				try
				{
					values[i]=fields[i].get(obj);
				}
				catch(final Exception e)
				{
					values[i]=null;
				}
			}
		}

		static Field[] fieldsOf(final Class<?> type)
		{
			Field[] found=FIELDS.get(type);
			if(found!=null)
				return found;
			final List<Field> all=new ArrayList<Field>();
			for(Class<?> c=type;(c!=null)&&(c!=Object.class);c=c.getSuperclass())
			{
				for(final Field f : c.getDeclaredFields())
				{
					final int mods=f.getModifiers();
					if(java.lang.reflect.Modifier.isStatic(mods)||java.lang.reflect.Modifier.isFinal(mods))
						continue;
					try
					{
						f.setAccessible(true);
						all.add(f);
					}
					catch(final Exception e)
					{
					}
				}
			}
			found=all.toArray(new Field[all.size()]);
			FIELDS.put(type,found);
			return found;
		}

		void restore()
		{
			for(int i=0;i<fields.length;i++)
			{
				try
				{
					final Object now=fields[i].get(obj);
					final Object was=values[i];
					if(now==was)
						continue;
					if((now!=null)&&(was!=null)&&(fields[i].getType().isPrimitive()||(was instanceof String))&&now.equals(was))
						continue;
					fields[i].set(obj,was);
				}
				catch(final Exception e)
				{
				}
			}
		}
	}

	/**
	 * Everything about one mob that an action might change, captured once so
	 * it can be put back before every sample.
	 */
	protected class Baseline
	{
		final MOB					mob;
		final Set<Ability>			effects		= Collections.newSetFromMap(new IdentityHashMap<Ability, Boolean>());
		final List<Item>			items		= new ArrayList<Item>();
		final List<Long>			worn		= new ArrayList<Long>();
		final List<Integer>			uses		= new ArrayList<Integer>();
		final List<Container>		inside		= new ArrayList<Container>();
		final Map<Ability, Integer>	profs		= new IdentityHashMap<Ability, Integer>();
		final List<FieldSnapshot>	memory		= new ArrayList<FieldSnapshot>();
		/** a spare copy of each item, made before anything happened to it */
		final List<Item>			spares		= new ArrayList<Item>();
		/** the item each original has been replaced by, when one was destroyed */
		final Map<Item, Item>		replaced	= new IdentityHashMap<Item, Item>();
		final List<Item>			originals	= new ArrayList<Item>();
		/** how many times each item was destroyed and replaced */
		final Map<String, int[]>	lost		= new TreeMap<String, int[]>();
		final int					experience;
		final long					hygiene;
		final int					disposition;
		final int					level;
		final Set<String>			warned		= new TreeSet<String>();

		Baseline(final MOB mob)
		{
			this.mob=mob;
			for(final Enumeration<Ability> a=mob.effects();a.hasMoreElements();)
			{
				final Ability A=a.nextElement();
				if(A!=null)
					effects.add(A);
			}
			for(int i=0;i<mob.numItems();i++)
			{
				final Item I=mob.getItem(i);
				if(I==null)
					continue;
				items.add(I);
				originals.add(I);
				spares.add((Item)I.copyOf());
				worn.add(Long.valueOf(I.rawWornCode()));
				uses.add(Integer.valueOf(I.usesRemaining()));
				inside.add(I.container());
			}
			for(final Enumeration<Ability> a=mob.abilities();a.hasMoreElements();)
			{
				final Ability A=a.nextElement();
				if(A!=null)
					profs.put(A,Integer.valueOf(A.proficiency()));
			}
			experience=mob.getExperience();
			hygiene=(mob.playerStats()==null)?0:mob.playerStats().getHygiene();
			disposition=mob.basePhyStats().disposition();
			level=mob.basePhyStats().level();
			final long recently=System.currentTimeMillis()-RECENT_USE_MILLIS;
			for(final Ability A : profs.keySet())
				remember(A,recently);
			for(final Ability A : effects)
				remember(A,recently);
			for(final Item I : items)
			{
				if(I.amWearingAt(Wearable.IN_INVENTORY))
					continue;
				for(final Enumeration<Ability> a=I.effects();a.hasMoreElements();)
				{
					final Ability A=a.nextElement();
					if(A!=null)
						memory.add(new FieldSnapshot(A));
				}
			}
			for(final Enumeration<Behavior> b=mob.behaviors();b.hasMoreElements();)
			{
				final Behavior B=b.nextElement();
				if(B!=null)
					memory.add(new FieldSnapshot(B));
			}
		}

		void remember(final Ability A, final long recently)
		{
			markRecentlyUsed(A,recently);
			memory.add(new FieldSnapshot(A));
		}

		void restoreItems()
		{
			boolean reorder=false;
			for(int i=0;i<items.size();i++)
			{
				Item I=items.get(i);
				if(I.amDestroyed())
				{
					// something in the fight destroyed it (a weapon-breaking skill,
					// say); that was real, but the next sample starts with a copy
					final Item spare=(Item)spares.get(i).copyOf();
					mob.addItem(spare);
					items.set(i,spare);
					replaced.put(originals.get(i),spare);
					final String name=SimWorld.plain(spare.name());
					int[] c=lost.get(name);
					if(c==null)
						lost.put(name,c=new int[1]);
					c[0]++;
					I=spare;
					reorder=true;
				}
				if(I.owner()!=mob)
				{
					mob.moveItemTo(I);
					reorder=true;
				}
				if(I.container()!=inside.get(i))
					I.setContainer(inside.get(i));
				if(I.rawWornCode()!=worn.get(i).longValue())
					I.setRawWornCode(worn.get(i).longValue());
				if(I.usesRemaining()!=uses.get(i).intValue())
					I.setUsesRemaining(uses.get(i).intValue());
			}
			if(!reorder)
			{
				// a mob that picks its own weapon back up after a disarm puts it
				// at the end of its inventory too, so check the order itself
				int at=0;
				for(int j=0;(j<mob.numItems())&&(!reorder);j++)
				{
					final Item I=mob.getItem(j);
					if((I!=null)&&(at<items.size())&&(I.owner()==mob))
					{
						if(I==items.get(at))
							at++;
						else
						if(items.contains(I))
							reorder=true;
					}
				}
			}
			if(reorder)
			{
				// items fetched back (from the floor after a disarm, say) land at
				// the end of the inventory; put everything back in its old place
				final List<Item> others=new ArrayList<Item>();
				final Set<Item> mine=Collections.newSetFromMap(new IdentityHashMap<Item, Boolean>());
				mine.addAll(items);
				for(int i=0;i<mob.numItems();i++)
				{
					final Item I=mob.getItem(i);
					if((I!=null)&&(!mine.contains(I)))
						others.add(I);
				}
				for(final Item I : items)
					mob.delItem(I);
				for(final Item I : others)
					mob.delItem(I);
				for(int i=0;i<items.size();i++)
				{
					final Item I=items.get(i);
					mob.addItem(I);
					I.setContainer(inside.get(i));
					I.setRawWornCode(worn.get(i).longValue());
				}
				for(final Item I : others)
					mob.addItem(I);
			}
			SimWorld.forgetWielded(mob);
		}

		void dropStrays()
		{
			if(mob.numItems()==items.size())
				return;
			final Set<Item> mine=Collections.newSetFromMap(new IdentityHashMap<Item, Boolean>());
			mine.addAll(items);
			final List<Item> strays=new ArrayList<Item>();
			for(int i=0;i<mob.numItems();i++)
			{
				final Item I=mob.getItem(i);
				if((I!=null)&&(!mine.contains(I)))
					strays.add(I);
			}
			for(final Item I : strays)
				I.destroy();
		}

		void restoreRest()
		{
			final List<Ability> extra=new ArrayList<Ability>();
			final Set<Ability> present=Collections.newSetFromMap(new IdentityHashMap<Ability, Boolean>());
			for(final Enumeration<Ability> a=mob.effects();a.hasMoreElements();)
			{
				final Ability A=a.nextElement();
				if(A==null)
					continue;
				if(effects.contains(A))
					present.add(A);
				else
				if(!A.ID().equals(HOUSEKEEPING_EFFECT))
					extra.add(A);
			}
			for(final Ability A : extra)
			{
				A.unInvoke();
				mob.delEffect(A);
			}
			for(final Ability A : effects)
			{
				if(present.contains(A)||A.ID().equals(HOUSEKEEPING_EFFECT))
					continue;
				final Ability known=mob.fetchAbility(A.ID());
				if((known!=null)&&(known.isAutoInvoked()))
					known.autoInvocation(mob,true);
				if(mob.fetchEffect(A.ID())==null)
				{
					A.setAffectedOne(mob);
					mob.addNonUninvokableEffect(A);
				}
				if(mob.fetchEffect(A.ID())==null)
					warned.add("The effect "+A.ID()+" was removed by the action and could not be put back.");
			}
			for(final FieldSnapshot snap : memory)
				snap.restore();
			for(final Map.Entry<Ability,Integer> e : profs.entrySet())
			{
				final Ability A=e.getKey();
				if(A.proficiency()!=e.getValue().intValue())
					A.setProficiency(e.getValue().intValue());
			}
			if(mob.getExperience()!=experience)
				mob.setExperience(experience);
			// being attacked makes a player dirtier, and dirt lowers charisma
			if((mob.playerStats()!=null)&&(mob.playerStats().getHygiene()!=hygiene))
				mob.playerStats().setHygiene(hygiene);
			if(mob.basePhyStats().disposition()!=disposition)
				mob.basePhyStats().setDisposition(disposition);
			if(mob.basePhyStats().level()!=level)
				warned.add(mob.Name()+" changed level during the run; results after that point are unreliable.");
			if(mob.riding()!=null)
				mob.setRiding(null);
			SimWorld.recover(mob);
			mob.resetToMaxState();
		}
	}

	/**
	 * Stamps an ability as last used a few seconds ago.  The engine reads that
	 * one timestamp two ways: within five minutes means no proficiency gain
	 * from this use, and within a couple of seconds means some prayers refuse
	 * to be cast again.  A few seconds ago satisfies both for a whole run, so
	 * proficiency doesn't creep upward mid-run and nothing is refused.
	 * @param A the ability
	 * @param when the timestamp to give it
	 */
	protected void markRecentlyUsed(final Ability A, final long when)
	{
		Field f=castHelpFields.get(A.getClass());
		if((f==null)&&(!castHelpFields.containsKey(A.getClass())))
		{
			Class<?> c=A.getClass();
			while((c!=null)&&(c!=Object.class)&&(f==null))
			{
				try
				{
					f=c.getDeclaredField("lastCastHelp");
					f.setAccessible(true);
				}
				catch(final Exception e)
				{
					f=null;
					c=c.getSuperclass();
				}
			}
			castHelpFields.put(A.getClass(),f);
		}
		if(f!=null)
		{
			try
			{
				f.setLong(A,when);
			}
			catch(final Exception e)
			{
			}
		}
	}

	protected void cleanArena(final MOB attacker, final MOB target, final Set<Ability> roomEffects)
	{
		final Room R=world.arena();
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

	protected void destroyArenaItems()
	{
		final Room R=world.arena();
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

	protected void freeze(final Baseline a, final Baseline t, final Set<Ability> roomEffects)
	{
		a.mob.makePeace(true);
		t.mob.makePeace(true);
		cleanArena(a.mob,t.mob,roomEffects);
		a.restoreItems();
		t.restoreItems();
		a.dropStrays();
		t.dropStrays();
		destroyArenaItems();
		a.restoreRest();
		t.restoreRest();
	}

	protected static String fingerprint(final MOB M)
	{
		int wornCount=0;
		long uses=0;
		for(int i=0;i<M.numItems();i++)
		{
			final Item I=M.getItem(i);
			if(I==null)
				continue;
			if(!I.amWearingAt(Wearable.IN_INVENTORY))
				wornCount++;
			uses+=I.usesRemaining();
		}
		long profs=0;
		for(final Enumeration<Ability> a=M.abilities();a.hasMoreElements();)
			profs+=a.nextElement().proficiency();
		final StringBuilder stats=new StringBuilder();
		for(final int code : CharStats.CODES.BASECODES())
			stats.append(stats.length()==0?"":"/").append(M.charStats().getStat(code));
		return "level "+M.basePhyStats().level()
			+", stats "+stats
			+", experience "+M.getExperience()
			+", hp "+M.maxState().getHitPoints()+"/"+M.curState().getHitPoints()
			+", mana "+M.maxState().getMana()+"/"+M.curState().getMana()
			+", move "+M.maxState().getMovement()+"/"+M.curState().getMovement()
			+", defence "+(-CMLib.combat().adjustedArmor(M))
			+", prowess "+(CMLib.combat().adjustedAttackBonus(M,null)-SimWorld.PROWESS_OFFSET)
			+", damage "+M.phyStats().damage()
			+", items "+M.numItems()+" ("+wornCount+" worn, condition total "+uses+")"
			+", effects "+M.numEffects()
			+", skills "+M.numAbilities()+" (proficiency total "+profs+")";
	}

	protected static Set<String> effectIds(final MOB M)
	{
		final Set<String> ids=new TreeSet<String>();
		for(final Enumeration<Ability> a=M.effects();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if((A!=null)&&(!A.ID().equals(HOUSEKEEPING_EFFECT)))
				ids.add(A.ID());
		}
		return ids;
	}

	protected static void bump(final Map<String,int[]> counts, final String key)
	{
		int[] c=counts.get(key);
		if(c==null)
		{
			if(counts.size()>=500)
				return;
			c=new int[1];
			counts.put(key,c);
		}
		c[0]++;
	}

	protected static Object[] topCounts(final Map<String,int[]> counts, final int samples, final int limit, final String keyName)
	{
		final List<Map.Entry<String,int[]>> entries=new ArrayList<Map.Entry<String,int[]>>(counts.entrySet());
		Collections.sort(entries,new Comparator<Map.Entry<String,int[]>>()
		{
			@Override
			public int compare(final Map.Entry<String,int[]> o1, final Map.Entry<String,int[]> o2)
			{
				return o2.getValue()[0]-o1.getValue()[0];
			}
		});
		final List<Object> out=new ArrayList<Object>();
		for(int i=0;(i<entries.size())&&(i<limit);i++)
		{
			final MiniJSON.JSONObject o=SimWorld.obj();
			o.put(keyName,entries.get(i).getKey());
			o.put("count",Integer.valueOf(entries.get(i).getValue()[0]));
			o.put("pct",pct(entries.get(i).getValue()[0],samples));
			out.add(o);
		}
		return SimWorld.arr(out);
	}

	protected static Double pct(final long part, final long whole)
	{
		if(whole<=0)
			return Double.valueOf(0.0);
		return Double.valueOf(Math.round(1000.0*part/whole)/10.0);
	}

	protected static Double round1(final double d)
	{
		if(Double.isNaN(d)||Double.isInfinite(d))
			return Double.valueOf(0.0);
		return Double.valueOf(Math.round(d*10.0)/10.0);
	}

	protected static String tidy(final String told, final MOB attacker, final MOB target)
	{
		String s=SimWorld.plain(told).replace('\r',' ').replace('\n',' ').trim();
		s=s.replaceAll("!!(SOUND|MUSIC)\\([^)]*\\)","").replaceAll("\\^<[^>]*\\^>","").replaceAll("</?[A-Z]+>","");
		s=s.replaceAll("\\s+"," ");
		if(s.length()>160)
			s=s.substring(0,160)+"...";
		return s;
	}

	/**
	 * Describes a distribution of positive numbers.
	 * @param vals the values, which will be sorted
	 * @return json with n, mean, sd, min, p5, p25, p50, p75, p95, max and bins
	 */
	protected static MiniJSON.JSONObject distribution(final int[] vals)
	{
		final MiniJSON.JSONObject o=SimWorld.obj();
		final int n=vals.length;
		o.put("n",Integer.valueOf(n));
		if(n==0)
		{
			o.put("bins",new Object[0]);
			return o;
		}
		Arrays.sort(vals);
		double sum=0;
		for(final int v : vals)
			sum+=v;
		final double mean=sum/n;
		double var=0;
		for(final int v : vals)
			var+=(v-mean)*(v-mean);
		o.put("mean",round1(mean));
		o.put("sd",round1((n<2)?0.0:Math.sqrt(var/(n-1))));
		o.put("min",Integer.valueOf(vals[0]));
		o.put("p5",Integer.valueOf(vals[(int)Math.floor((n-1)*0.05)]));
		o.put("p25",Integer.valueOf(vals[(int)Math.floor((n-1)*0.25)]));
		o.put("p50",Integer.valueOf(vals[(int)Math.floor((n-1)*0.50)]));
		o.put("p75",Integer.valueOf(vals[(int)Math.floor((n-1)*0.75)]));
		o.put("p95",Integer.valueOf(vals[(int)Math.floor((n-1)*0.95)]));
		o.put("max",Integer.valueOf(vals[n-1]));
		final int lo=vals[0];
		final int hi=vals[n-1];
		final int width=Math.max(1,(int)Math.ceil((hi-lo+1)/(double)MAX_BINS));
		final int numBins=Math.max(1,(int)Math.ceil((hi-lo+1)/(double)width));
		final int[] counts=new int[numBins];
		for(final int v : vals)
			counts[Math.min(numBins-1,(v-lo)/width)]++;
		final List<Object> bins=new ArrayList<Object>();
		for(int b=0;b<numBins;b++)
		{
			final MiniJSON.JSONObject bin=SimWorld.obj();
			bin.put("lo",Integer.valueOf(lo+(b*width)));
			bin.put("hi",Integer.valueOf(lo+((b+1)*width)-1));
			bin.put("count",Integer.valueOf(counts[b]));
			bins.add(bin);
		}
		o.put("bins",SimWorld.arr(bins));
		return o;
	}

	protected void applySetup(final MiniJSON.JSONObject setup, final MOB attacker, final MOB target) throws SimException
	{
		if(setup==null)
			return;
		// effects from a friend of another level: cast as that level, not the attacker's own
		final int fxLevel=Math.max(0,SimWorld.num(setup,"effectLevel",0));
		for(final Object o : SimWorld.list(setup,"attackerEffects"))
		{
			final Ability A=CMClass.getAbility(o.toString().trim());
			if(A==null)
				throw new SimException("Unknown ability '"+o+"' in the attacker's starting effects.");
			A.invoke(attacker,new XVector<String>(),attacker,true,fxLevel);
		}
		for(final Object o : SimWorld.list(setup,"targetEffects"))
		{
			final Ability A=CMClass.getAbility(o.toString().trim());
			if(A==null)
				throw new SimException("Unknown ability '"+o+"' in the target's starting effects.");
			A.invoke(attacker,new XVector<String>(),target,true,fxLevel);
		}
		final String pos=SimWorld.str(setup,"targetPosition","standing");
		if(pos.equals("sitting"))
			target.basePhyStats().setDisposition(target.basePhyStats().disposition()|PhyStats.IS_SITTING);
		else
		if(pos.equals("sleeping"))
			target.basePhyStats().setDisposition(target.basePhyStats().disposition()|PhyStats.IS_SLEEPING);
		target.recoverPhyStats();
		attacker.makePeace(true);
		target.makePeace(true);
		if(SimWorld.bool(setup,"inCombat",false))
		{
			attacker.setVictim(target);
			target.setVictim(attacker);
			attacker.setRangeToTarget(0);
			target.setRangeToTarget(0);
		}
	}

	/**
	 * Runs a sampling request.
	 * @param req attacker (character id), target (spec), action, setup, samples
	 * @return the results as json
	 * @throws SimException if the request can't be run
	 */
	public MiniJSON.JSONObject run(final MiniJSON.JSONObject req) throws SimException
	{
		final String attackerId=SimWorld.str(req,"attacker","");
		final MOB attacker=world.getChar(attackerId);
		final MiniJSON.JSONObject targetSpec=SimWorld.sub(req,"target");
		if(targetSpec==null)
			throw new SimException("No target given.");
		final MiniJSON.JSONObject action=SimWorld.sub(req,"action");
		if(action==null)
			throw new SimException("No action given.");
		final MiniJSON.JSONObject setup=SimWorld.sub(req,"setup");
		final int samples=Math.max(1,Math.min(SimWorld.num(req,"samples",2000),MAX_SAMPLES));
		final String type=SimWorld.str(action,"type","attack");
		final Room arena=world.arena();

		final boolean targetIsChar=SimWorld.str(targetSpec,"kind","generic").equals("character");
		final MOB target;
		if(targetIsChar)
		{
			target=world.getChar(SimWorld.str(targetSpec,"id",""));
			if(target==attacker)
				throw new SimException("A character can't fight itself. Load a second copy to use as the target.");
		}
		else
			target=world.buildTarget(targetSpec);

		Ability tempAbility=null;
		Ability useAbility=null;
		final Probe probe=new Probe();
		final Ear session=new Ear();
		final List<String> warnings=new ArrayList<String>();
		final boolean light=SimWorld.bool(req,"lightPack",true);
		// every sample happens at the same frozen moment
		final boolean simClock=SimTime.available();
		final long frozenAt=System.currentTimeMillis();
		if(simClock)
			SimTime.start(frozenAt);
		final Stash stashA=new Stash(attacker);
		final Stash stashT=new Stash(target);
		Baseline baseA=null;
		Baseline baseT=null;
		int setAside=0;
		try
		{
			arena.bringMobHere(attacker,false);
			if(targetIsChar)
				arena.bringMobHere(target,false);
			SimWorld.recover(attacker);
			attacker.resetToMaxState();
			SimWorld.recover(target);
			target.resetToMaxState();
			if(light)
			{
				final int had=attacker.numItems();
				if(stashA.take())
					setAside=stashA.items.size();
				else
				if(had>40)
					warnings.add("Spare carried items were left on "+attacker.Name()+" because removing them changed the character sheet; the run will be slower.");
				if(targetIsChar)
					stashT.take();
			}

			if(type.equals("ability"))
			{
				final String id=SimWorld.str(action,"id","");
				useAbility=attacker.fetchAbility(id);
				if(useAbility==null)
				{
					tempAbility=CMClass.getAbility(id);
					if(tempAbility==null)
						throw new SimException("Unknown ability '"+id+"'.");
					tempAbility.setProficiency(Math.max(0,Math.min(100,SimWorld.num(action,"proficiency",100))));
					attacker.addAbility(tempAbility);
					useAbility=tempAbility;
					warnings.add(attacker.Name()+" doesn't know "+tempAbility.name()+"; it was lent at "+tempAbility.proficiency()+"% proficiency for this run.");
				}
			}
			else
			if(type.equals("command"))
			{
				if(SimWorld.str(action,"line","").trim().length()==0)
					throw new SimException("Type the command to run.");
			}
			else
			if(!type.equals("attack"))
				throw new SimException("Unknown action type '"+type+"'.");

			final Set<Ability> roomEffects=Collections.newSetFromMap(new IdentityHashMap<Ability, Boolean>());
			for(final Enumeration<Ability> a=arena.effects();a.hasMoreElements();)
				roomEffects.add(a.nextElement());
			CMLib.awards().giveAutoProperties(attacker,false);
			CMLib.awards().giveAutoProperties(target,false);
			SimWorld.recover(attacker);
			attacker.resetToMaxState();
			SimWorld.recover(target);
			target.resetToMaxState();
			baseA=new Baseline(attacker);
			baseT=new Baseline(target);
			freeze(baseA,baseT,roomEffects);
			final String before=fingerprint(attacker);
			final String beforeT=fingerprint(target);
			final MiniJSON.JSONObject attackerSheet=SimWorld.sheet(attacker);
			final MiniJSON.JSONObject targetDesc=SimWorld.describeTarget(target);

			probe.attacker=attacker;
			probe.target=target;
			arena.addBehavior(probe);
			session.setMob(attacker);
			attacker.setSession(session);

			final String targetWord;
			{
				final List<String> words=CMParms.parse(target.name());
				targetWord=(words.size()==0)?target.name():words.get(words.size()-1);
			}
			final String aim=SimWorld.str(action,"aim","auto");
			final List<String> abilityArgs=CMParms.parse(SimWorld.str(action,"args","").replace("$t",targetWord));
			final String line=SimWorld.str(action,"line","").replace("$t",targetWord);

			int done=0;
			int succeeded=0;
			int damaged=0;
			int kills=0;
			int selfKills=0;
			int fumbles=0;
			long totalDamage=0;
			long manaSpent=0;
			long moveSpent=0;
			long hpLost=0;
			long healed=0;
			final int[] damages=new int[samples];
			final Map<String,int[]> targetFx=new TreeMap<String,int[]>();
			final Map<String,int[]> attackerFx=new TreeMap<String,int[]>();
			final Map<String,int[]> told=new HashMap<String,int[]>();
			final long start=System.currentTimeMillis();
			for(int i=0;i<samples;i++)
			{
				if(((i&63)==0)&&((System.currentTimeMillis()-start)>MAX_RUN_MILLIS))
				{
					warnings.add("Stopped after "+done+" of "+samples+" samples: the run hit the "+(MAX_RUN_MILLIS/1000)+" second limit.");
					break;
				}
				if(simClock)
					SimTime.set(frozenAt);
				freeze(baseA,baseT,roomEffects);
				probe.active=false;
				applySetup(setup,attacker,target);
				final Set<String> fxA=effectIds(attacker);
				final Set<String> fxT=effectIds(target);
				final int mana0=attacker.curState().getMana();
				final int move0=attacker.curState().getMovement();
				final int hp0=attacker.curState().getHitPoints();
				session.clear();
				probe.reset();
				probe.active=true;
				boolean ok;
				if(type.equals("attack"))
					ok=CMLib.combat().postAttack(attacker,target,attacker.fetchWieldedItem());
				else
				if(type.equals("ability"))
				{
					Physical given=null;
					if(aim.equals("target")||(aim.equals("auto")&&(useAbility.abstractQuality()==Ability.QUALITY_MALICIOUS)))
						given=target;
					else
					if(aim.equals("self"))
						given=attacker;
					ok=useAbility.invoke(attacker,new XVector<String>(abilityArgs),given,false,0);
				}
				else
				{
					attacker.doCommand(CMParms.parse(line),0);
					ok=true;
				}
				probe.active=false;
				done++;
				if(ok)
					succeeded++;
				if(probe.dmgToTarget>0)
				{
					damages[damaged++]=(int)Math.min(Integer.MAX_VALUE,probe.dmgToTarget);
					totalDamage+=probe.dmgToTarget;
				}
				if(probe.targetKilled||(target.curState().getHitPoints()<=0))
					kills++;
				if(probe.attackerKilled)
					selfKills++;
				if(probe.fumbled)
					fumbles++;
				manaSpent+=(mana0-attacker.curState().getMana());
				moveSpent+=(move0-attacker.curState().getMovement());
				hpLost+=(hp0-attacker.curState().getHitPoints());
				healed+=probe.healed;
				for(final String id : effectIds(target))
				{
					if(!fxT.contains(id))
						bump(targetFx,id);
				}
				for(final String id : effectIds(attacker))
				{
					if(!fxA.contains(id))
						bump(attackerFx,id);
				}
				final String heard=tidy(session.heard(),attacker,target);
				bump(told,(heard.length()==0)?"(nothing)":heard);
			}
			final long elapsed=System.currentTimeMillis()-start;
			freeze(baseA,baseT,roomEffects);
			warnings.addAll(baseA.warned);
			warnings.addAll(baseT.warned);
			for(final Baseline B : new Baseline[]{baseA,baseT})
			{
				for(final Map.Entry<String,int[]> e : B.lost.entrySet())
				{
					warnings.add(B.mob.Name()+"'s "+e.getKey()+" was destroyed in "+pct(e.getValue()[0],Math.max(1,done))+"% of samples. "
						+"The rest of that one went on without it; the next started with a fresh copy.");
				}
			}
			final String after=fingerprint(attacker);
			if(!after.equals(before))
				warnings.add("The attacker did not return to its starting state. Before: "+before+". After: "+after+".");
			if(targetIsChar&&(!fingerprint(target).equals(beforeT)))
				warnings.add("The target did not return to its starting state.");

			final MiniJSON.JSONObject out=SimWorld.obj();
			out.put("samples",Integer.valueOf(done));
			out.put("elapsedMs",Long.valueOf(elapsed));
			out.put("setAside",Integer.valueOf(setAside));
			out.put("clock",simClock?"simulated":"real");
			out.put("attacker",attacker.Name());
			out.put("attackerSheet",attackerSheet);
			out.put("target",targetDesc);
			out.put("actionType",type);
			if(type.equals("attack"))
				out.put("actionLabel","Attack with "+attackerSheet.get("wielding"));
			else
			if(type.equals("ability"))
				out.put("actionLabel",useAbility.name());
			else
				out.put("actionLabel",line);
			out.put("successPct",pct(succeeded,done));
			out.put("successMeaning",type.equals("attack")?"hit":(type.equals("ability")?"skill reported success":"not measured for typed commands"));
			out.put("damagedPct",pct(damaged,done));
			out.put("killPct",pct(kills,done));
			out.put("classFumblePct",pct(fumbles,done));
			out.put("selfKillPct",pct(selfKills,done));
			out.put("expected",round1((done==0)?0.0:(totalDamage/(double)done)));
			out.put("damage",distribution(Arrays.copyOf(damages,damaged)));
			final MiniJSON.JSONObject cost=SimWorld.obj();
			cost.put("mana",round1((done==0)?0.0:(manaSpent/(double)done)));
			cost.put("move",round1((done==0)?0.0:(moveSpent/(double)done)));
			cost.put("hp",round1((done==0)?0.0:(hpLost/(double)done)));
			out.put("cost",cost);
			out.put("healed",round1((done==0)?0.0:(healed/(double)done)));
			final List<Object> tools=new ArrayList<Object>();
			for(final Map.Entry<String,long[]> e : probe.tools.entrySet())
			{
				final MiniJSON.JSONObject t=SimWorld.obj();
				t.put("source",e.getKey());
				t.put("hits",Long.valueOf(e.getValue()[0]));
				t.put("total",Long.valueOf(e.getValue()[1]));
				t.put("mean",round1(e.getValue()[1]/(double)Math.max(1,e.getValue()[0])));
				t.put("share",pct(e.getValue()[1],totalDamage));
				tools.add(t);
			}
			out.put("sources",SimWorld.arr(tools));
			out.put("targetEffects",topCounts(targetFx,done,12,"id"));
			out.put("attackerEffects",topCounts(attackerFx,done,12,"id"));
			out.put("told",topCounts(told,done,8,"text"));
			out.put("warnings",SimWorld.arr(warnings));
			return out;
		}
		finally
		{
			if(simClock)
			{
				SimTime.set(frozenAt);
				SimTime.stop();
			}
			probe.active=false;
			arena.delBehavior(probe);
			attacker.setSession(null);
			if(tempAbility!=null)
			{
				attacker.delAbility(tempAbility);
				final Ability E=attacker.fetchEffect(tempAbility.ID());
				if(E!=null)
				{
					E.unInvoke();
					attacker.delEffect(E);
				}
			}
			attacker.makePeace(true);
			if(baseA!=null)
				stashA.follow(baseA.replaced);
			if(baseT!=null)
				stashT.follow(baseT.replaced);
			stashA.giveBack();
			stashT.giveBack();
			world.lobby().bringMobHere(attacker,false);
			if(targetIsChar)
			{
				target.makePeace(true);
				world.lobby().bringMobHere(target,false);
				SimWorld.recover(target);
				target.resetToMaxState();
			}
			else
				target.destroy();
			SimWorld.recover(attacker);
			attacker.resetToMaxState();
		}
	}
}
