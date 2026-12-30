package com.planet_ink.coffee_mud.application.sim;
import com.planet_ink.coffee_mud.core.interfaces.*;
import com.planet_ink.coffee_mud.core.*;
import com.planet_ink.coffee_mud.core.collections.*;
import com.planet_ink.coffee_mud.Abilities.interfaces.*;
import com.planet_ink.coffee_mud.Common.interfaces.*;
import com.planet_ink.coffee_mud.Items.interfaces.*;
import com.planet_ink.coffee_mud.Libraries.interfaces.*;
import com.planet_ink.coffee_mud.MOBS.interfaces.*;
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
 * Makes weapons the way the game's weaponsmiths do, then compares them in a
 * character's hands.
 *
 * The weapon itself comes from the crafting skill's own build path (the same
 * one the game uses to generate crafted loot), so recipe, metal hardness and
 * the smith's attack bonus are exactly the game's.  Crafting enhancements
 * ("lethal", "counterbalanced", "superior"...) are only applied during a live
 * crafting session in the game, so their effect on a weapon is applied here
 * with the same arithmetic EnhancedCraftingSkill.enhanceItem uses.
 *
 * Each weapon is then put in the character's hands in place of whatever it
 * wields, run through the single-action sampler and a batch of fights, and
 * taken away again.
 *
 * @author Count Infinity
 */
public class SimForge
{
	/** The weaponsmithing skills whose recipes can be compared. */
	public static final String[] SKILLS = { "Weaponsmithing", "MasterWeaponsmithing", "LegendaryWeaponsmithing" };

	/**
	 * The crafting enhancements that change a weapon in a fight.  The other
	 * two a weaponsmith knows, light (Light/Supple/Agile) and quality
	 * (Fine/Beautiful/Exquisite), only change value and crafting time.
	 */
	public static final String[][] ENHANCEMENTS = {
		{ "LTHL", "X4", "damage +5%, +10%, +15% and 1" },
		{ "CNTR", "X5", "attack +3, +6, +9" },
		{ "ADVN", "LEVEL", "item level +1, +2, +3 (damage rebalanced to match)" },
		{ "RUSH", "X6", "item level -1, -2, -3 (damage rebalanced to match)" },
	};
	protected static final String[][] NO_COMBAT_EFFECT = { { "LITE", "X1" }, { "QUAL", "X3" } };

	protected final SimWorld	world;
	protected final SimSampler	sampler;
	protected final SimFight	fighter;
	protected MOB				smith	= null;

	public SimForge(final SimWorld world, final SimSampler sampler, final SimFight fighter)
	{
		this.world=world;
		this.sampler=sampler;
		this.fighter=fighter;
	}

	protected static String recipeName(final String raw)
	{
		return raw.replace('%',' ').replaceAll("\\s+"," ").trim();
	}

	protected static ItemCraftor skill(final String id) throws SimException
	{
		for(final String s : SKILLS)
		{
			if(s.equalsIgnoreCase(id))
			{
				final Ability A=CMClass.getAbility(s);
				if(A instanceof ItemCraftor)
					return (ItemCraftor)A;
			}
		}
		throw new SimException("Unknown weaponsmithing skill '"+id+"'.");
	}

	protected static String[] stageNames(final String skillID, final String flag)
	{
		final ExpertiseLibrary.XType type=ExpertiseLibrary.XType.valueOf(flag);
		final String exp=CMLib.expertises().getApplicableExpertise(skillID,type);
		if(exp==null)
			return null;
		for(final String suffix : new String[]{"I","1",""})
		{
			final ExpertiseLibrary.ExpertiseDefinition def=CMLib.expertises().getDefinition(exp+suffix);
			if((def!=null)&&(def.getStageNames()!=null)&&(def.getStageNames().length>=3))
				return def.getStageNames();
		}
		return null;
	}

	/**
	 * What can be compared: each skill's weapon recipes, the metals a
	 * weaponsmith works, and the enhancements with their stage names.
	 * @return json
	 */
	public MiniJSON.JSONObject meta()
	{
		final MiniJSON.JSONObject o=SimWorld.obj();
		final List<Object> skills=new ArrayList<Object>();
		for(final String id : SKILLS)
		{
			final Ability A=CMClass.getAbility(id);
			if(!(A instanceof ItemCraftor))
				continue;
			final MiniJSON.JSONObject s=SimWorld.obj();
			s.put("id",id);
			s.put("name",A.name());
			final List<Object> recipes=new ArrayList<Object>();
			for(final List<String> r : ((ItemCraftor)A).fetchRecipes())
			{
				if(r.size()<11)
					continue;
				final MiniJSON.JSONObject x=SimWorld.obj();
				x.put("name",recipeName(r.get(0)));
				x.put("level",Integer.valueOf(CMath.s_int(r.get(1))));
				x.put("wclass",r.get(6).toLowerCase());
				x.put("wtype",r.get(7).toLowerCase());
				x.put("damage",Integer.valueOf(CMath.s_int(r.get(8))));
				x.put("attack",Integer.valueOf(CMath.s_int(r.get(9))));
				x.put("hands",Integer.valueOf(CMath.s_int(r.get(10))));
				recipes.add(x);
			}
			s.put("recipes",SimWorld.arr(recipes));
			final List<Object> enh=new ArrayList<Object>();
			for(final String[] e : ENHANCEMENTS)
			{
				final String[] names=stageNames(id,e[1]);
				if(names==null)
					continue;
				final MiniJSON.JSONObject x=SimWorld.obj();
				x.put("id",e[0]);
				x.put("stages",new Object[]{names[0],names[1],names[2]});
				x.put("effect",e[2]);
				enh.add(x);
			}
			s.put("enhancements",SimWorld.arr(enh));
			final List<Object> cosmetic=new ArrayList<Object>();
			for(final String[] e : NO_COMBAT_EFFECT)
			{
				final String[] names=stageNames(id,e[1]);
				if(names!=null)
					cosmetic.add(names[0]+"/"+names[1]+"/"+names[2]);
			}
			s.put("noCombatEffect",SimWorld.arr(cosmetic));
			skills.add(s);
		}
		o.put("skills",SimWorld.arr(skills));
		final List<Object> metals=new ArrayList<Object>();
		for(final int code : RawMaterial.CODES.ALL())
		{
			final int mat=code&RawMaterial.MATERIAL_MASK;
			if((mat!=RawMaterial.MATERIAL_METAL)&&(mat!=RawMaterial.MATERIAL_MITHRIL))
				continue;
			final MiniJSON.JSONObject m=SimWorld.obj();
			m.put("code",Integer.valueOf(code));
			m.put("name",RawMaterial.CODES.NAME(code).toLowerCase());
			m.put("hardness",Integer.valueOf(RawMaterial.CODES.HARDNESS(code)));
			metals.add(m);
		}
		Collections.sort(metals,new Comparator<Object>()
		{
			@Override
			public int compare(final Object a, final Object b)
			{
				final int h=SimWorld.num((MiniJSON.JSONObject)a,"hardness",0)-SimWorld.num((MiniJSON.JSONObject)b,"hardness",0);
				return (h!=0)?h:SimWorld.str((MiniJSON.JSONObject)a,"name","").compareTo(SimWorld.str((MiniJSON.JSONObject)b,"name",""));
			}
		});
		o.put("metals",SimWorld.arr(metals));
		o.put("poisons",SimWorld.arr(poisonRecipes()));
		return o;
	}

	/**
	 * The weapon poisons an apothecary can brew: each recipe's name, level,
	 * and the poison ability and rank its vial carries.  Recipes built on the
	 * configurable UniPoison need the brewer's numbers filled in, so they are
	 * left out.
	 * @return json list
	 */
	protected static List<Object> poisonRecipes()
	{
		final List<Object> out=new ArrayList<Object>();
		final Ability A=CMClass.getAbility("Apothecary");
		if(!(A instanceof ItemCraftor))
			return out;
		for(final List<String> r : ((ItemCraftor)A).fetchRecipes())
		{
			if(r.size()<4)
				continue;
			String spec=r.get(2).trim();
			if(spec.startsWith("*"))
				spec=spec.substring(1);
			final int semi=spec.indexOf(';');
			final String id=(semi<0)?spec:spec.substring(0,semi);
			if((!id.startsWith("Poison_"))||(CMClass.getAbility(id)==null))
				continue;
			double rank=1.0;
			if(semi>=0)
				rank=CMParms.getParmDouble(spec.substring(semi+1),"rank",1.0);
			final MiniJSON.JSONObject x=SimWorld.obj();
			x.put("name",recipeName(r.get(0)));
			x.put("id",id);
			x.put("rank",Double.valueOf(rank));
			x.put("level",Integer.valueOf(CMath.s_int(r.get(3))));
			out.add(x);
		}
		Collections.sort(out,new Comparator<Object>()
		{
			@Override
			public int compare(final Object a, final Object b)
			{
				return SimWorld.num((MiniJSON.JSONObject)a,"level",0)-SimWorld.num((MiniJSON.JSONObject)b,"level",0);
			}
		});
		return out;
	}

	/**
	 * Coats a weapon the way Thief_UsePoison does: the poison is invoked on the
	 * weapon at the poisoner's Use Poison level, and stays on it for 100
	 * damaging hits, trying to poison the target with each one.
	 * @param poisoner who applies it
	 * @param weapon the weapon, already in the poisoner's hands
	 * @param spec {id, rank}
	 * @return a note if something was off, else null
	 * @throws SimException if the poison is unknown
	 */
	protected static String coat(final MOB poisoner, final Item weapon, final MiniJSON.JSONObject spec) throws SimException
	{
		final String id=SimWorld.str(spec,"id","");
		final Ability P=CMClass.getAbility(id);
		if((P==null)||(!id.startsWith("Poison")))
			throw new SimException("Unknown poison '"+id+"'.");
		P.setMiscText("RANK="+SimWorld.dbl(spec,"rank",1.0));
		final Ability use=poisoner.fetchAbility("Thief_UsePoison");
		final int level=(use!=null)?use.adjustedLevel(poisoner,0):poisoner.phyStats().level();
		P.invoke(poisoner,new XVector<String>(),weapon,true,level);
		if(weapon.fetchEffect(id)==null)
			return "The poison didn't take on "+SimWorld.plain(weapon.name())+".";
		return (use==null)?poisoner.Name()+" doesn't know Use Poison; the coating was applied at character level.":null;
	}

	protected MOB smith()
	{
		if((smith==null)||smith.amDestroyed())
		{
			smith=CMClass.getMOB("StdMOB");
			smith.setName("the smith");
			smith.basePhyStats().setLevel(Integer.MAX_VALUE/2);
			smith.recoverPhyStats();
		}
		smith.setLocation(world.lobby());
		smith.resetToMaxState();
		return smith;
	}

	protected static int moreBy(int value, final double pct)
	{
		int change=(int)Math.round(value*pct);
		if(pct<0.0)
		{
			if((change==0)&&(value>1))
				change-=1;
		}
		else
		if(change==0)
			change+=1;
		value+=change;
		return value;
	}

	/** EnhancedCraftingSkill.affectLevelBy, for weapons. */
	protected static void levelBy(final Item item, final int stage)
	{
		item.basePhyStats().setLevel(item.basePhyStats().level()+stage+1);
		if(item.basePhyStats().damage()>0)
		{
			final Item copy=(Item)item.copyOf();
			final int level=CMLib.itemBuilder().timsLevelCalculator(copy);
			copy.basePhyStats().setLevel(level);
			copy.phyStats().setLevel(level);
			CMLib.itemBuilder().balanceItemByLevel(copy);
			final int oldDamage=copy.basePhyStats().damage();
			copy.basePhyStats().setLevel(level+stage+1);
			copy.phyStats().setLevel(level+stage+1);
			CMLib.itemBuilder().balanceItemByLevel(copy);
			item.basePhyStats().setDamage(item.basePhyStats().damage()+(copy.basePhyStats().damage()-oldDamage));
			copy.destroy();
		}
	}

	protected static String withWord(final String name, final String word)
	{
		final List<String> words=CMParms.parse(name);
		int at=0;
		if((words.size()>0)&&CMLib.english().isAnArticle(words.get(0)))
		{
			words.remove(0);
			return CMLib.english().startWithAorAn(word.toLowerCase()+" "+CMParms.combineQuoted(words,0));
		}
		words.add(at,word.toLowerCase());
		return CMParms.combineQuoted(words,0);
	}

	/**
	 * Makes one weapon.
	 * @param spec skill, recipe, material (code), enh {LTHL:0-3, CNTR:0-3, ADVN:0-3, RUSH:0-3}, enchant
	 * @return the weapon, owned by nobody
	 * @throws SimException if the recipe or material is unknown
	 */
	public Item build(final MiniJSON.JSONObject spec) throws SimException
	{
		final String skillID=SimWorld.str(spec,"skill","MasterWeaponsmithing");
		final ItemCraftor C=skill(skillID);
		final String recipe=SimWorld.str(spec,"recipe","").trim();
		boolean known=false;
		for(final List<String> r : C.fetchRecipes())
		{
			if((r.size()>0)&&recipeName(r.get(0)).equalsIgnoreCase(recipe))
				known=true;
		}
		if(!known)
			throw new SimException(C.name()+" has no recipe called '"+recipe+"'.");
		final int material=SimWorld.num(spec,"material",-1);
		if((material<0)||(RawMaterial.CODES.NAME(material)==null))
			throw new SimException("Pick a metal for the "+recipe+".");
		// craftItem(MOB,...) lets the smith stand in the sim's own room; it is
		// public on the skill but not on the interface, and the skill's class
		// belongs to the engine's class loader, so it is called by reflection
		ItemCraftor.CraftedItem made=null;
		try
		{
			final java.lang.reflect.Method m=C.getClass().getMethod("craftItem",MOB.class,List.class,int.class,boolean.class);
			made=(ItemCraftor.CraftedItem)m.invoke(C,smith(),new XVector<String>(recipe),Integer.valueOf(material),Boolean.FALSE);
		}
		catch(final Exception ex)
		{
			throw new SimException(C.name()+" could not be asked to make '"+recipe+"': "+ex);
		}
		if((made==null)||(made.item==null))
			throw new SimException(C.name()+" could not make '"+recipe+"' from "+RawMaterial.CODES.NAME(material).toLowerCase()+".");
		final Item I=made.item;
		if(!(I instanceof Weapon))
		{
			I.destroy();
			throw new SimException("'"+recipe+"' is not a weapon.");
		}
		final MiniJSON.JSONObject enh=SimWorld.sub(spec,"enh");
		final List<String> words=new ArrayList<String>();
		// applied in the order the game lists them; each stage is 1-3, 0 for none
		final int adv=Math.max(0,Math.min(3,SimWorld.num(enh,"ADVN",0)));
		final int rush=Math.max(0,Math.min(3,SimWorld.num(enh,"RUSH",0)));
		final int lethal=Math.max(0,Math.min(3,SimWorld.num(enh,"LTHL",0)));
		final int counter=Math.max(0,Math.min(3,SimWorld.num(enh,"CNTR",0)));
		if(adv>0)
		{
			levelBy(I,adv-1);
			words.add(stageNames(skillID,"LEVEL")[adv-1]);
		}
		if(rush>0)
		{
			levelBy(I,-(rush+1));
			words.add(stageNames(skillID,"X6")[rush-1]);
		}
		if(lethal>0)
		{
			final double[] pct={0.05,0.10,0.15};
			int dmg=moreBy(I.basePhyStats().damage(),pct[lethal-1]);
			if(lethal==3)
				dmg++;
			I.basePhyStats().setDamage(dmg);
			if(lethal>1)
				I.basePhyStats().setWeight(moreBy(I.basePhyStats().weight(),0.1));
			words.add(stageNames(skillID,"X4")[lethal-1]);
		}
		if(counter>0)
		{
			I.basePhyStats().setAttackAdjustment(I.basePhyStats().attackAdjustment()+(3*counter));
			if(counter>1)
				I.basePhyStats().setWeight(moreBy(I.basePhyStats().weight(),(counter==2)?0.05:0.1));
			words.add(stageNames(skillID,"X5")[counter-1]);
		}
		final int enchant=SimWorld.num(spec,"enchant",0);
		if(enchant!=0)
			I.basePhyStats().setAbility(enchant);
		String name=I.Name();
		for(final String w : words)
			name=withWord(name,w);
		I.setName(name);
		I.recoverPhyStats();
		return I;
	}

	/**
	 * Describes a weapon's stats for the comparison table.
	 * @param I the weapon
	 * @return json
	 */
	public static MiniJSON.JSONObject describe(final Item I)
	{
		final MiniJSON.JSONObject o=SimWorld.obj();
		o.put("name",SimWorld.plain(I.name()));
		o.put("level",Integer.valueOf(I.basePhyStats().level()));
		o.put("damage",Integer.valueOf(I.phyStats().damage()));
		o.put("attack",Integer.valueOf(I.phyStats().attackAdjustment()));
		o.put("weight",Integer.valueOf(I.basePhyStats().weight()));
		o.put("twoHanded",Boolean.valueOf(I.rawLogicalAnd()));
		if(I instanceof Weapon)
		{
			final int wc=((Weapon)I).weaponClassification();
			o.put("wclass",((wc>=0)&&(wc<Weapon.CLASS_DESCS.length))?Weapon.CLASS_DESCS[wc].toLowerCase():"");
		}
		return o;
	}

	/**
	 * Puts a weapon in a character's hands, displacing whatever it wields or
	 * holds there, and returns what was displaced so it can be put back.
	 */
	protected static Map<Item,Long> arm(final MOB M, final Item weapon, final Item offhand)
	{
		final Map<Item,Long> displaced=new IdentityHashMap<Item,Long>();
		final long hands=weapon.rawLogicalAnd()?(Wearable.WORN_WIELD|Wearable.WORN_HELD):Wearable.WORN_WIELD;
		final long freed=(offhand!=null)?(Wearable.WORN_WIELD|Wearable.WORN_HELD):hands;
		for(int i=0;i<M.numItems();i++)
		{
			final Item I=M.getItem(i);
			if((I!=null)&&(I!=weapon)&&(I!=offhand)&&((I.rawWornCode()&freed)!=0))
				displaced.put(I,Long.valueOf(I.rawWornCode()));
		}
		for(final Item I : displaced.keySet())
			I.setRawWornCode(Wearable.IN_INVENTORY);
		M.addItem(weapon);
		weapon.setRawWornCode(hands);
		if(offhand!=null)
		{
			M.addItem(offhand);
			offhand.setRawWornCode(Wearable.WORN_HELD);
		}
		SimWorld.forgetWielded(M);
		SimWorld.recover(M);
		M.resetToMaxState();
		return displaced;
	}

	protected static void disarm(final MOB M, final Item weapon, final Item offhand, final Map<Item,Long> displaced)
	{
		for(final Item I : new Item[]{weapon,offhand})
		{
			if(I!=null)
			{
				I.setRawWornCode(Wearable.IN_INVENTORY);
				M.delItem(I);
				I.destroy();
			}
		}
		for(final Map.Entry<Item,Long> e : displaced.entrySet())
			e.getKey().setRawWornCode(e.getValue().longValue());
		SimWorld.forgetWielded(M);
		SimWorld.recover(M);
		M.resetToMaxState();
	}

	/**
	 * Compares weapons in one character's hands against one target.
	 * @param req attacker, target, weapons[], samples, fights, maxRounds, tactics, setup, includeCurrent
	 * @return one row per weapon
	 * @throws SimException if a weapon can't be made or a run fails
	 */
	public MiniJSON.JSONObject compare(final MiniJSON.JSONObject req) throws SimException
	{
		final String heroID=SimWorld.str(req,"attacker","");
		final MOB hero=world.getChar(heroID);
		final Object[] specs=SimWorld.list(req,"weapons");
		if((specs.length==0)&&(!SimWorld.bool(req,"includeCurrent",true)))
			throw new SimException("Add at least one weapon to compare.");
		if(specs.length>40)
			throw new SimException("Compare at most 40 weapons at a time.");
		final int samples=Math.max(100,Math.min(SimWorld.num(req,"samples",2000),20000));
		final int fights=Math.max(0,Math.min(SimWorld.num(req,"fights",200),2000));
		final long roundMillis=CMProps.getTickMillis();
		// every weapon has to face the same opponent: roll a standard mob's hit
		// points once, then pin them for every row
		MiniJSON.JSONObject target=SimWorld.sub(req,"target");
		if(target==null)
			throw new SimException("No target given.");
		if(!SimWorld.str(target,"kind","generic").equals("character"))
		{
			target=target.copyOf();
			if(SimWorld.str(target,"kind","generic").equals("generic"))
				target.put("kind","observed");
			if(!SimWorld.has(target,"hp"))
			{
				final MOB probe=world.buildTarget(target);
				target.put("hp",Integer.valueOf(probe.maxState().getHitPoints()));
				probe.destroy();
			}
			req.put("target",target);
		}
		final List<Object> rows=new ArrayList<Object>();
		final List<Object> warnings=new ArrayList<Object>();
		final long start=System.currentTimeMillis();
		final List<Object> entries=new ArrayList<Object>();
		if(SimWorld.bool(req,"includeCurrent",true))
			entries.add(null);
		entries.addAll(Arrays.asList(specs));
		for(final Object e : entries)
		{
			final MiniJSON.JSONObject spec=(e instanceof MiniJSON.JSONObject)?(MiniJSON.JSONObject)e:null;
			Item weapon=null;
			Item offhand=null;
			Map<Item,Long> displaced=new IdentityHashMap<Item,Long>();
			final MiniJSON.JSONObject row=SimWorld.obj();
			try
			{
				if(spec!=null)
				{
					weapon=build(spec);
					final MiniJSON.JSONObject offSpec=SimWorld.sub(spec,"offhand");
					if(offSpec!=null)
					{
						if(weapon.rawLogicalAnd())
							throw new SimException(SimWorld.plain(weapon.name())+" takes both hands, so nothing can go in the off hand.");
						offhand=build(offSpec);
						if(offhand.rawLogicalAnd())
							throw new SimException(SimWorld.plain(offhand.name())+" takes both hands and can't be held in the off hand.");
					}
					displaced=arm(hero,weapon,offhand);
					// any number of coatings: "poisons" is a list, "poison" a single one
					final List<MiniJSON.JSONObject> coats=new ArrayList<MiniJSON.JSONObject>();
					if(SimWorld.sub(spec,"poison")!=null)
						coats.add(SimWorld.sub(spec,"poison"));
					for(final Object o : SimWorld.list(spec,"poisons"))
					{
						if(o instanceof MiniJSON.JSONObject)
							coats.add((MiniJSON.JSONObject)o);
					}
					for(final MiniJSON.JSONObject poison : coats)
					{
						for(final Item I : new Item[]{weapon,offhand})
						{
							if(I==null)
								continue;
							final String note=coat(hero,I,poison);
							if((note!=null)&&(!warnings.contains(note)))
								warnings.add(note);
						}
					}
				}
				final Item held=hero.fetchWieldedItem();
				if(held==null)
				{
					row.put("weapon",SimWorld.obj());
					((MiniJSON.JSONObject)row.get("weapon")).put("name","bare hands");
				}
				else
				{
					final MiniJSON.JSONObject w=describe(held);
					// the game won't let a character wield a weapon above its own level
					if(held.phyStats().level()>hero.phyStats().level())
						w.put("tooAdvanced",Boolean.TRUE);
					if(offhand!=null)
					{
						final MiniJSON.JSONObject o=describe(offhand);
						if(offhand.phyStats().level()>hero.phyStats().level())
							o.put("tooAdvanced",Boolean.TRUE);
						w.put("offhand",o);
						w.put("dual",Boolean.valueOf(SimWorld.plain(offhand.name()).equals(SimWorld.plain(held.name()))));
						if(!SimWorld.plain(offhand.name()).equals(SimWorld.plain(held.name())))
							w.put("name",SimWorld.plain(held.name())+" + "+SimWorld.plain(offhand.name()));
						if(o.containsKey("tooAdvanced"))
							w.put("tooAdvanced",Boolean.TRUE);
					}
					row.put("weapon",w);
				}
				row.put("current",Boolean.valueOf(spec==null));
				if((spec!=null)&&(SimWorld.sub(spec,"poison")!=null))
					row.put("poison",SimWorld.sub(spec,"poison"));
				if((spec!=null)&&(SimWorld.list(spec,"poisons").length>0))
					row.put("poisons",SimWorld.list(spec,"poisons"));
				row.put("spec",(spec==null)?MiniJSON.NULL:spec);
				row.put("prowess",SimWorld.sheet(hero).get("prowess"));
				row.put("mobDamage",SimWorld.sheet(hero).get("damage"));

				final MiniJSON.JSONObject sreq=SimWorld.obj();
				sreq.put("attacker",heroID);
				sreq.put("target",SimWorld.sub(req,"target"));
				final MiniJSON.JSONObject act=SimWorld.obj();
				act.put("type","attack");
				sreq.put("action",act);
				sreq.put("samples",Integer.valueOf(samples));
				final MiniJSON.JSONObject setup=SimWorld.obj();
				setup.put("inCombat",Boolean.TRUE);
				sreq.put("setup",setup);
				final MiniJSON.JSONObject one=sampler.run(sreq);
				row.put("hitPct",one.get("damagedPct"));
				final MiniJSON.JSONObject dist=SimWorld.sub(one,"damage");
				row.put("meanHit",SimWorld.has(dist,"mean")?dist.get("mean"):Double.valueOf(0));
				row.put("perSwing",one.get("expected"));
				for(final Object w : SimWorld.list(one,"warnings"))
					warnings.add(SimWorld.plain(row.get("weapon") instanceof MiniJSON.JSONObject?SimWorld.str((MiniJSON.JSONObject)row.get("weapon"),"name",""):"")+": "+w);

				if(fights>0)
				{
					final MiniJSON.JSONObject freq=SimWorld.obj();
					freq.put("attacker",heroID);
					freq.put("target",SimWorld.sub(req,"target"));
					freq.put("trials",Integer.valueOf(fights));
					freq.put("maxRounds",Integer.valueOf(SimWorld.num(req,"maxRounds",100)));
					freq.put("foeAI",Boolean.valueOf(SimWorld.bool(req,"foeAI",false)));
					final MiniJSON.JSONObject tactics=SimWorld.sub(req,"tactics");
					freq.put("tactics",(tactics==null)?SimWorld.obj():tactics);
					final MiniJSON.JSONObject fsetup=SimWorld.sub(req,"setup");
					freq.put("setup",(fsetup==null)?setup:fsetup);
					final MiniJSON.JSONObject many=fighter.fight(freq);
					row.put("winPct",many.get("winPct"));
					row.put("winPctMargin",many.get("winPctMargin"));
					row.put("meanWinRounds",many.get("meanWinRounds"));
					row.put("meanWinRoundsMargin",many.get("meanWinRoundsMargin"));
					row.put("dealtPerRound",many.get("dealtPerRound"));
					row.put("dps",SimSampler.round1(SimWorld.dbl(many,"dealtPerRound",0)/(roundMillis/1000.0)));
					row.put("dpsMargin",SimSampler.round1(SimWorld.dbl(many,"dealtPerRoundMargin",0)/(roundMillis/1000.0)));
					row.put("takenPerRound",many.get("takenPerRound"));
					row.put("hpLeftOnWinPct",many.get("hpLeftOnWinPct"));
					row.put("swingsPerRound",many.get("heroSwingsPerRound"));
					row.put("fightHitPct",many.get("heroHitPct"));
					double poisonDmg=0;
					double allDmg=0;
					for(final Object o : SimWorld.list(many,"dealtBy"))
					{
						final MiniJSON.JSONObject t=(MiniJSON.JSONObject)o;
						allDmg+=SimWorld.dbl(t,"perFight",0);
						if(SimWorld.str(t,"source","").startsWith("Poison"))
							poisonDmg+=SimWorld.dbl(t,"perFight",0);
					}
					row.put("poisonShare",SimSampler.round1((allDmg<=0)?0:100.0*poisonDmg/allDmg));
					final List<Object> byPoison=new ArrayList<Object>();
					for(final Object o : SimWorld.list(many,"dealtBy"))
					{
						final MiniJSON.JSONObject t=(MiniJSON.JSONObject)o;
						if(SimWorld.str(t,"source","").startsWith("Poison"))
						{
							final MiniJSON.JSONObject b=SimWorld.obj();
							b.put("id",SimWorld.str(t,"source",""));
							b.put("perFight",t.get("perFight"));
							b.put("share",SimSampler.round1((allDmg<=0)?0:100.0*SimWorld.dbl(t,"perFight",0)/allDmg));
							byPoison.add(b);
						}
					}
					row.put("poisonDamage",SimWorld.arr(byPoison));
					row.put("poisonDps",SimSampler.round1(SimWorld.dbl(many,"dealtPerRound",0)*((allDmg<=0)?0:poisonDmg/allDmg)/(roundMillis/1000.0)));
					for(final Object w : SimWorld.list(many,"warnings"))
						warnings.add(SimWorld.str((MiniJSON.JSONObject)row.get("weapon"),"name","")+": "+w);
				}
			}
			finally
			{
				if(spec!=null)
					disarm(hero,weapon,offhand,displaced);
			}
			rows.add(row);
		}
		final MiniJSON.JSONObject out=SimWorld.obj();
		out.put("kind","weapons");
		out.put("attacker",hero.Name());
		out.put("rows",SimWorld.arr(rows));
		out.put("target",target);
		out.put("samples",Integer.valueOf(samples));
		out.put("fights",Integer.valueOf(fights));
		out.put("roundSeconds",Double.valueOf(roundMillis/1000.0));
		out.put("elapsedMs",Long.valueOf(System.currentTimeMillis()-start));
		out.put("warnings",SimWorld.arr(warnings));
		return out;
	}
}
