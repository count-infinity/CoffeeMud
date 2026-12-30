package com.planet_ink.coffee_mud.application.sim;
import com.planet_ink.coffee_mud.core.interfaces.*;
import com.planet_ink.coffee_mud.core.*;
import com.planet_ink.coffee_mud.core.collections.*;
import com.planet_ink.coffee_mud.Abilities.interfaces.*;
import com.planet_ink.coffee_mud.Common.interfaces.*;
import com.planet_ink.coffee_mud.Items.interfaces.*;
import com.planet_ink.coffee_mud.Locales.interfaces.*;
import com.planet_ink.coffee_mud.MOBS.interfaces.*;
import com.planet_ink.coffee_mud.application.sim.SimSampler.Ear;
import com.planet_ink.coffee_mud.application.sim.SimWorld.SimException;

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
 * Runs a list of in-game commands, one character at a time, with every
 * character standing in the arena, and reports what each one was told and
 * how their effects, memorized spells, wands, mana and experience changed
 * after every step.
 *
 * Each character gets a listening session that does not count as fake, so
 * the engine treats them as players (Spell_Permanency, for one, refuses
 * monsters).  Nothing is rewound afterwards: the characters keep whatever the
 * script did to them.
 *
 * Steps: {who, cmd} runs a command ("$word" is the magic word of a wand the
 * character carries); {who, give, name, level} puts a new item of that class
 * in their inventory; {who, xp} sets experience (-1: just short of the next level); {who, rest:true} refills hit
 * points, mana and movement; {spawn:targetSpec} puts a foe (as /api/fight builds
 * one) in the arena; {tick:n} ticks everyone in the arena n times.  "$pet" in a
 * command is the character's first follower.  After each step "room" lists
 * everyone in the arena: hit points, whom they fight, range, leader, autoassist.
 *
 * @author Count Infinity
 */
public class SimScript
{
	private final SimWorld world;

	public SimScript(final SimWorld world)
	{
		this.world=world;
	}

	public MiniJSON.JSONObject run(final MiniJSON.JSONObject req) throws SimException
	{
		final List<MOB> mobs=new ArrayList<MOB>();
		for(final Object o : SimWorld.list(req,"chars"))
			mobs.add(world.getChar(o.toString()));
		if(mobs.isEmpty())
			throw new SimException("No characters given.");
		final Room arena=world.arena();
		final Map<MOB,Ear> ears=new HashMap<MOB,Ear>();
		final Map<MOB,Session> oldSessions=new HashMap<MOB,Session>();
		final List<Object> steps=new ArrayList<Object>();
		try
		{
			for(final MOB M : mobs)
			{
				final Ear E=new Ear();
				E.setStat("FAKE","false");
				oldSessions.put(M,M.session());
				E.setMob(M);
				M.setSession(E);
				ears.put(M,E);
				arena.bringMobHere(M,false);
				M.makePeace(true);
			}
			int n=0;
			for(final Object o : SimWorld.list(req,"steps"))
			{
				if(!(o instanceof MiniJSON.JSONObject))
					throw new SimException("Step "+(n+1)+" is not an object.");
				final MiniJSON.JSONObject step=(MiniJSON.JSONObject)o;
				for(final Ear E : ears.values())
					E.clear();
				final MiniJSON.JSONObject out=new MiniJSON.JSONObject();
				out.put("step",Integer.valueOf(++n));
				final int ticks=SimWorld.num(step,"tick",0);
				if(ticks>0)
				{
					for(int t=0;t<ticks;t++)
					{
						// everyone in the arena, so pets and spawned foes act too
						for(final MOB M : new XVector<MOB>(arena.inhabitants()))
						{
							if(!M.amDead())
								M.tick(M,Tickable.TICKID_MOB);
						}
					}
					out.put("did","tick x"+ticks);
				}
				else
				{
					if(SimWorld.sub(step,"spawn")!=null)
					{
						final MOB foe=world.buildTarget(SimWorld.sub(step,"spawn"));
						foe.setStartRoom(null);
						arena.bringMobHere(foe,false);
						out.put("did",foe.Name()+" (level "+foe.phyStats().level()+") appears");
						finishStep(out,mobs,ears,arena,steps);
						continue;
					}
					final MOB who=world.getChar(SimWorld.str(step,"who",""));
					if(!mobs.contains(who))
						throw new SimException("Step "+n+": "+who.Name()+" is not in the script's character list.");
					if(step.containsKey("cmd"))
					{
						String cmd=SimWorld.str(step,"cmd","").replace("$word",wandWord(who));
						if(cmd.contains("$pet"))
						{
							final MOB pet=(who.numFollowers()>0)?who.fetchFollower(0):null;
							if(pet==null)
								throw new SimException("Step "+n+": "+who.Name()+" has no follower for $pet.");
							cmd=cmd.replace("$pet","\""+pet.name()+"\"");
						}
						out.put("did",who.Name()+": "+cmd);
						who.doCommand(CMParms.parse(cmd),0);
					}
					else
					if(step.containsKey("give"))
					{
						final Item I=CMClass.getItem(SimWorld.str(step,"give",""));
						if(I==null)
							throw new SimException("Step "+n+": unknown item class '"+SimWorld.str(step,"give","")+"'.");
						if(step.containsKey("name"))
						{
							I.setName(SimWorld.str(step,"name",""));
							I.setDisplayText(I.name()+" lies here.");
						}
						I.basePhyStats().setLevel(SimWorld.num(step,"level",1));
						I.recoverPhyStats();
						who.addItem(I);
						out.put("did",who.Name()+" is given "+I.name()+" ("+I.ID()+", level "+I.basePhyStats().level()+")");
					}
					else
					if(step.containsKey("craft"))
					{
						out.put("did",who.Name()+" is given "+craft(n,step,who));
					}
					else
					if(step.containsKey("xp"))
					{
						// a negative amount means "just short of the next level", so spending experience can't cost a level
						final int xp=SimWorld.num(step,"xp",0);
						who.setExperience((xp<0)?(who.getExpNextLevel()-1):xp);
						out.put("did",who.Name()+" has "+who.getExperience()+" experience");
					}
					else
					if(SimWorld.bool(step,"rest",false))
					{
						who.recoverMaxState();
						who.resetToMaxState();
						out.put("did",who.Name()+" rests");
					}
					else
						throw new SimException("Step "+n+" has nothing to do.");
				}
				finishStep(out,mobs,ears,arena,steps);
			}
		}
		finally
		{
			for(final MOB M : mobs)
			{
				M.makePeace(true);
				M.setSession(oldSessions.get(M));
				world.lobby().bringMobHere(M,false);
			}
			// pets and spawned foes don't outlive the script
			for(final MOB M : new XVector<MOB>(arena.inhabitants()))
			{
				if(!mobs.contains(M))
				{
					M.makePeace(true);
					M.destroy();
				}
			}
		}
		final MiniJSON.JSONObject result=new MiniJSON.JSONObject();
		result.put("steps",SimWorld.arr(steps));
		return result;
	}

	protected void finishStep(final MiniJSON.JSONObject out, final List<MOB> mobs, final Map<MOB,Ear> ears, final Room arena, final List<Object> steps)
	{
		final MiniJSON.JSONObject heard=new MiniJSON.JSONObject();
		final MiniJSON.JSONObject snap=new MiniJSON.JSONObject();
		for(final MOB M : mobs)
		{
			final String h=ears.get(M).heard().trim();
			if(h.length()>0)
				heard.put(M.Name(),h);
			snap.put(M.Name(),snapshot(M));
		}
		out.put("heard",heard);
		out.put("state",snap);
		final List<Object> room=new ArrayList<Object>();
		for(final Enumeration<MOB> m=arena.inhabitants();m.hasMoreElements();)
		{
			final MOB M=m.nextElement();
			final MiniJSON.JSONObject r=new MiniJSON.JSONObject();
			r.put("name",M.Name());
			r.put("level",Integer.valueOf(M.phyStats().level()));
			r.put("hp",M.curState().getHitPoints()+"/"+M.maxState().getHitPoints());
			r.put("fighting",(M.getVictim()==null)?"-":M.getVictim().Name());
			r.put("range",Integer.valueOf(M.rangeToTarget()));
			r.put("follows",(M.amFollowing()==null)?"-":M.amFollowing().Name());
			r.put("autoassist",Boolean.valueOf(!M.isAttributeSet(MOB.Attrib.AUTOASSIST)));
			room.add(r);
		}
		out.put("room",SimWorld.arr(room));
		steps.add(out);
	}

	protected String wandWord(final MOB M)
	{
		for(final Enumeration<Item> i=M.items();i.hasMoreElements();)
		{
			final Item I=i.nextElement();
			if(I instanceof Wand)
				return ((Wand)I).magicWord();
		}
		return "";
	}

	/**
	 * Has a crafting skill make one item, the way SimForge does, and hands it
	 * to a character: step {who, craft: skill id, recipe: name without the %,
	 * material: resource name, enchant: +N}.
	 */
	protected String craft(final int n, final MiniJSON.JSONObject step, final MOB who) throws SimException
	{
		final Ability A=CMClass.getAbility(SimWorld.str(step,"craft",""));
		if(!(A instanceof ItemCraftor))
			throw new SimException("Step "+n+": '"+SimWorld.str(step,"craft","")+"' is not a crafting skill.");
		final int material=RawMaterial.CODES.FIND_IgnoreCase(SimWorld.str(step,"material",""));
		if(material<0)
			throw new SimException("Step "+n+": unknown material '"+SimWorld.str(step,"material","")+"'.");
		final String recipe=SimWorld.str(step,"recipe","");
		if((crafter==null)||crafter.amDestroyed())
		{
			crafter=CMClass.getMOB("StdMOB");
			crafter.setName("the crafter");
			crafter.basePhyStats().setLevel(Integer.MAX_VALUE/2);
			crafter.recoverPhyStats();
		}
		crafter.setLocation(world.lobby());
		crafter.resetToMaxState();
		ItemCraftor.CraftedItem made=null;
		try
		{
			// public on the skill but not on the interface; see SimForge.build
			final java.lang.reflect.Method m=A.getClass().getMethod("craftItem",MOB.class,List.class,int.class,boolean.class);
			made=(ItemCraftor.CraftedItem)m.invoke(A,crafter,new XVector<String>(recipe),Integer.valueOf(material),Boolean.FALSE);
		}
		catch(final Exception ex)
		{
			throw new SimException("Step "+n+": "+A.ID()+" could not be asked to make '"+recipe+"': "+ex);
		}
		if((made==null)||(made.item==null))
			throw new SimException("Step "+n+": "+A.ID()+" could not make '"+recipe+"'.");
		final Item I=made.item;
		if(made.key!=null)
			made.key.destroy();
		if(step.containsKey("enchant"))
			I.basePhyStats().setAbility(SimWorld.num(step,"enchant",0));
		I.recoverPhyStats();
		final String before=(I instanceof Armor)?("armor "+I.basePhyStats().armor())
			:("damage "+I.basePhyStats().damage()+", attack "+I.basePhyStats().attackAdjustment());
		who.addItem(I);
		return I.name()+" ("+RawMaterial.CODES.NAME(I.material()).toLowerCase()+", level "+I.basePhyStats().level()+", as made: "+before+")";
	}

	protected MOB crafter=null;

	protected MiniJSON.JSONObject snapshot(final MOB M)
	{
		final MiniJSON.JSONObject o=new MiniJSON.JSONObject();
		final List<Object> fx=new ArrayList<Object>();
		for(final Enumeration<Ability> a=M.personalEffects();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if((A==null)||A.isAutoInvoked()||(!A.ID().startsWith("Spell_")))
				continue;
			final MiniJSON.JSONObject e=new MiniJSON.JSONObject();
			e.put("id",A.ID());
			e.put("caster",(A.invoker()==null)?"(none)":A.invoker().Name());
			e.put("permanent",Boolean.valueOf(!A.canBeUninvoked()));
			e.put("saved",Boolean.valueOf(A.isSavable()));
			e.put("prof",Integer.valueOf(A.proficiency()));
			fx.add(e);
		}
		o.put("effects",SimWorld.arr(fx));
		final List<Object> mem=new ArrayList<Object>();
		for(final Enumeration<Ability> a=M.abilities();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if((A!=null)&&(!A.isSavable())&&((A.classificationCode()&Ability.ALL_ACODES)==Ability.ACODE_SPELL))
				mem.add(A.ID()+" "+A.proficiency()+"%");
		}
		if(mem.size()>0)
			o.put("memorized",SimWorld.arr(mem));
		final List<Object> wands=new ArrayList<Object>();
		for(final Enumeration<Item> i=M.items();i.hasMoreElements();)
		{
			final Item I=i.nextElement();
			if(I instanceof Wand)
			{
				final Wand W=(Wand)I;
				final MiniJSON.JSONObject w=new MiniJSON.JSONObject();
				w.put("name",W.name());
				w.put("spell",(W.getSpell()==null)?"(none)":W.getSpell().ID());
				w.put("charges",Integer.valueOf(W.usesRemaining()));
				w.put("level",Integer.valueOf(W.basePhyStats().level()));
				w.put("held",Boolean.valueOf(!W.amWearingAt(Wearable.IN_INVENTORY)));
				wands.add(w);
			}
		}
		if(wands.size()>0)
			o.put("wands",SimWorld.arr(wands));
		final List<Object> gear=new ArrayList<Object>();
		for(final Enumeration<Item> i=M.items();i.hasMoreElements();)
		{
			final Item I=i.nextElement();
			if((I instanceof Armor)||((I instanceof Weapon)&&(!(I instanceof Wand))))
			{
				final MiniJSON.JSONObject g=new MiniJSON.JSONObject();
				g.put("name",I.name());
				g.put("material",RawMaterial.CODES.NAME(I.material()).toLowerCase());
				g.put("level",Integer.valueOf(I.phyStats().level()));
				g.put("worn",Boolean.valueOf(!I.amWearingAt(Wearable.IN_INVENTORY)));
				if(I instanceof Armor)
					g.put("armor",I.basePhyStats().armor()+" (now "+I.phyStats().armor()+")");
				else
				{
					g.put("damage",I.basePhyStats().damage()+" (now "+I.phyStats().damage()+")");
					g.put("attack",I.basePhyStats().attackAdjustment()+" (now "+I.phyStats().attackAdjustment()+")");
				}
				g.put("ability",Integer.valueOf(I.basePhyStats().ability()));
				g.put("weight",Integer.valueOf(I.basePhyStats().weight()));
				final List<Object> props=new ArrayList<Object>();
				for(final Enumeration<Ability> a=I.effects();a.hasMoreElements();)
				{
					final Ability A=a.nextElement();
					if(A!=null)
						props.add(A.ID()+" "+A.text());
				}
				if(props.size()>0)
					g.put("props",SimWorld.arr(props));
				gear.add(g);
			}
		}
		if(gear.size()>0)
			o.put("gear",SimWorld.arr(gear));
		o.put("armor",Integer.valueOf(M.phyStats().armor()));
		o.put("mana",M.curState().getMana()+"/"+M.maxState().getMana()+" (base "+M.baseState().getMana()+")");
		o.put("xp",Integer.valueOf(M.getExperience()));
		return o;
	}
}
