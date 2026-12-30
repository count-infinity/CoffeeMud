package com.planet_ink.coffee_mud.application.sim;
import com.planet_ink.coffee_mud.core.interfaces.*;
import com.planet_ink.coffee_mud.core.*;
import com.planet_ink.coffee_mud.core.collections.*;
import com.planet_ink.coffee_mud.Abilities.interfaces.*;
import com.planet_ink.coffee_mud.Areas.interfaces.*;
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

import java.io.File;
import java.io.IOException;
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
 * The combat simulator's little private world: two rooms that are on no map,
 * the characters loaded into them, and everything needed to load, describe,
 * edit and save those characters.
 *
 * Nothing here ticks.  The thread engine is suspended at init, and every mob
 * is taken off the tick list as soon as it is brought to life, so state only
 * changes when a caller changes it.
 *
 * All methods must be called from a thread belonging to the MUD host's
 * thread group (see SimHttp), since CMLib and CMClass are keyed by it.
 *
 * @author Count Infinity
 */
public class SimWorld
{
	/** Directory, relative to the working directory, where characters are saved. */
	public static final String	CHAR_DIR		= "sim/characters";
	/** The number added to an attack bonus before it is shown as combat prowess. */
	public static final int		PROWESS_OFFSET	= 50;

	protected Area						area		= null;
	protected Room						lobby		= null;
	protected Room						arena		= null;
	protected final Map<String, MOB>	chars		= new LinkedHashMap<String, MOB>();
	protected final Map<String, String>	sources		= new HashMap<String, String>();
	protected final Map<String, List<String>> notes	= new HashMap<String, List<String>>();
	protected int						nextId		= 1;

	/**
	 * An error that should be reported to the user as-is.
	 */
	public static class SimException extends Exception
	{
		private static final long serialVersionUID = 1L;

		public SimException(final String msg)
		{
			super(msg);
		}
	}

	/**
	 * Freezes the engine clock and builds the two private rooms.
	 */
	public void init()
	{
		CMLib.threads().suspendAll(null);
		area=CMClass.getAreaType("StdArea");
		area.setName("SimArea");
		lobby=makeRoom("SimArea#lobby","StoneRoom");
		// some skills need the right ground: there's no dirt to kick in a stone room
		final String ground=System.getenv("SIMARENA");
		arena=makeRoom("SimArea#arena",((ground==null)||(CMClass.getLocale(ground)==null))?"StoneRoom":ground);
	}

	protected Room makeRoom(final String roomID, final String locale)
	{
		final Room R=CMClass.getLocale(locale);
		R.setRoomID(roomID);
		R.setArea(area);
		final Ability light=CMClass.getAbility("Spell_Light");
		if(light!=null)
			R.addNonUninvokableEffect(light);
		R.recoverPhyStats();
		return R;
	}

	/**
	 * The room in which samples are run.  It only ever holds the two mobs
	 * taking part in the current run.
	 * @return the arena room
	 */
	public Room arena()
	{
		return arena;
	}

	/**
	 * The room where loaded characters wait between runs.
	 * @return the lobby room
	 */
	public Room lobby()
	{
		return lobby;
	}

	public MOB getChar(final String id) throws SimException
	{
		final MOB M=chars.get(id);
		if(M==null)
			throw new SimException("No loaded character with id '"+id+"'.");
		return M;
	}

	public static void recover(final MOB mob)
	{
		mob.recoverCharStats();
		mob.recoverPhyStats();
		mob.recoverMaxState();
	}

	/* ------------------------------------------------------------------ */
	/* json helpers                                                         */
	/* ------------------------------------------------------------------ */

	public static MiniJSON.JSONObject obj()
	{
		return new MiniJSON.JSONObject();
	}

	public static Object[] arr(final List<?> list)
	{
		return list.toArray(new Object[list.size()]);
	}

	public static String str(final MiniJSON.JSONObject o, final String key, final String def)
	{
		final Object v=(o==null)?null:o.get(key);
		if((v==null)||(v==MiniJSON.NULL))
			return def;
		return v.toString();
	}

	public static double dbl(final MiniJSON.JSONObject o, final String key, final double def)
	{
		final Object v=(o==null)?null:o.get(key);
		if(v instanceof Number)
			return ((Number)v).doubleValue();
		if((v instanceof String)&&(CMath.isNumber(((String)v).trim())))
			return CMath.s_double(((String)v).trim());
		return def;
	}

	public static int num(final MiniJSON.JSONObject o, final String key, final int def)
	{
		return (int)Math.round(dbl(o,key,def));
	}

	public static boolean has(final MiniJSON.JSONObject o, final String key)
	{
		if(o==null)
			return false;
		final Object v=o.get(key);
		if((v==null)||(v==MiniJSON.NULL))
			return false;
		if((v instanceof String)&&(((String)v).trim().length()==0))
			return false;
		return true;
	}

	public static boolean bool(final MiniJSON.JSONObject o, final String key, final boolean def)
	{
		final Object v=(o==null)?null:o.get(key);
		if(v instanceof Boolean)
			return ((Boolean)v).booleanValue();
		if(v instanceof String)
			return CMath.s_bool((String)v);
		return def;
	}

	public static MiniJSON.JSONObject sub(final MiniJSON.JSONObject o, final String key)
	{
		final Object v=(o==null)?null:o.get(key);
		if(v instanceof MiniJSON.JSONObject)
			return (MiniJSON.JSONObject)v;
		return null;
	}

	public static Object[] list(final MiniJSON.JSONObject o, final String key)
	{
		final Object v=(o==null)?null:o.get(key);
		if(v instanceof Object[])
			return (Object[])v;
		return new Object[0];
	}

	public static String plain(final String s)
	{
		if(s==null)
			return "";
		return CMStrings.removeColors(s);
	}

	/* ------------------------------------------------------------------ */
	/* files                                                                */
	/* ------------------------------------------------------------------ */

	/**
	 * Resolves a user-supplied path, refusing anything outside the working directory.
	 * @param path the path as given
	 * @return the file
	 * @throws SimException if the path escapes the working directory
	 */
	protected File safeFile(final String path) throws SimException
	{
		try
		{
			final File root=new File(".").getCanonicalFile();
			final File F=new File(path).getCanonicalFile();
			if(!F.getPath().startsWith(root.getPath()+File.separator))
				throw new SimException("'"+path+"' is outside the CoffeeMud directory.");
			return F;
		}
		catch(final IOException e)
		{
			throw new SimException("Bad path '"+path+"': "+e.getMessage());
		}
	}

	/**
	 * Lists the character files that can be loaded: anything saved by the sim,
	 * plus any .cmare in the working directory that holds a player.
	 * @return a json array of {path,name,saved}
	 */
	public Object[] listFiles()
	{
		final List<Object> found=new ArrayList<Object>();
		final String[] dirs={CHAR_DIR,"."};
		for(final String dir : dirs)
		{
			final File D=new File(dir);
			final File[] files=D.listFiles();
			if(files==null)
				continue;
			Arrays.sort(files);
			for(final File F : files)
			{
				if((!F.isFile())||(!F.getName().toLowerCase().endsWith(".cmare")))
					continue;
				if(dir.equals(".")&&(!looksLikePlayerFile(F)))
					continue;
				final MiniJSON.JSONObject o=obj();
				o.put("path",dir.equals(".")?F.getName():(dir+"/"+F.getName()));
				o.put("name",F.getName().substring(0,F.getName().length()-6));
				o.put("saved",Boolean.valueOf(!dir.equals(".")));
				found.add(o);
			}
		}
		return arr(found);
	}

	protected boolean looksLikePlayerFile(final File F)
	{
		try
		{
			final byte[] head=new byte[64];
			final java.io.FileInputStream in=new java.io.FileInputStream(F);
			try
			{
				final int n=in.read(head);
				if(n<=0)
					return false;
				final String s=new String(head,0,n,StandardCharsets.ISO_8859_1);
				return (s.indexOf("<PLAYER")>=0)||(s.indexOf("<ACCOUNTS>")>=0);
			}
			finally
			{
				in.close();
			}
		}
		catch(final IOException e)
		{
			return false;
		}
	}

	/* ------------------------------------------------------------------ */
	/* loading                                                              */
	/* ------------------------------------------------------------------ */

	/**
	 * Stops the engine treating a loaded character's gear as a monster's
	 * random loot.  A mob with nobody logged in counts as a monster, and the
	 * first time a monster ticks the engine rolls its "variable equipment":
	 * among items that carry a mob's drop chance it keeps one per wear slot
	 * and destroys the rest.  Player gear keeps the drop chance of the mob it
	 * came from, so without this a character's first fight deletes some of
	 * its gear.  The engine only rolls when its last-ticked time is negative.
	 * @param mob the character
	 */
	public static void settleEquipment(final MOB mob)
	{
		for(Class<?> c=mob.getClass();(c!=null)&&(c!=Object.class);c=c.getSuperclass())
		{
			try
			{
				final java.lang.reflect.Field f=c.getDeclaredField("lastTickedTime");
				f.setAccessible(true);
				if(f.getLong(mob)<0)
					f.setLong(mob,System.currentTimeMillis());
				return;
			}
			catch(final NoSuchFieldException e)
			{
			}
			catch(final Exception e)
			{
				return;
			}
		}
	}

	/**
	 * Makes a mob look again for its wielded weapon and what it holds.  The engine remembers
	 * what a mob wields, including "nothing" after a disarm, and only forgets
	 * when the weapon is worn or removed through the game.  Putting a weapon
	 * back in a mob's hands directly leaves that memory stale.
	 * @param mob the mob
	 */
	public static void forgetWielded(final MOB mob)
	{
		for(Class<?> c=mob.getClass();(c!=null)&&(c!=Object.class);c=c.getSuperclass())
		{
			try
			{
				final java.lang.reflect.Field f=c.getDeclaredField("possWieldedItem");
				f.setAccessible(true);
				f.set(mob,null);
				// the off hand is remembered the same way
				try
				{
					final java.lang.reflect.Field h=c.getDeclaredField("possHeldItem");
					h.setAccessible(true);
					h.set(mob,null);
				}
				catch(final NoSuchFieldException e)
				{
				}
				return;
			}
			catch(final NoSuchFieldException e)
			{
			}
			catch(final Exception e)
			{
				return;
			}
		}
	}

	protected String admit(final MOB mob, final String source, final List<String> warnings)
	{
		mob.bringToLife(lobby,true);
		CMLib.threads().deleteTick(mob,Tickable.TICKID_MOB);
		settleEquipment(mob);
		recover(mob);
		mob.resetToMaxState();
		final String id="c"+(nextId++);
		chars.put(id,mob);
		sources.put(id,source);
		notes.put(id,warnings);
		return id;
	}

	/**
	 * Loads every player found in a .cmare export.  Handles a bare PLAYER
	 * tag, a PLAYERS list, or an ACCOUNTS list, with or without a trailing
	 * CUSTOM section of generic abilities, races and classes.
	 * @param path the file to read, relative to the working directory
	 * @return the ids of the characters loaded
	 * @throws SimException if the file can't be read or parsed
	 */
	public List<String> load(final String path) throws SimException
	{
		final File F=safeFile(path);
		String xml;
		try
		{
			xml=new String(Files.readAllBytes(F.toPath()),StandardCharsets.UTF_8);
		}
		catch(final IOException e)
		{
			throw new SimException("Can't read '"+path+"': "+e.getMessage());
		}
		final List<String> warnings=new ArrayList<String>();
		final int cx=xml.indexOf("<CUSTOM>");
		final int cy=xml.lastIndexOf("</CUSTOM>");
		if((cx>=0)&&(cy>cx))
		{
			final String custom=xml.substring(cx,cy+9);
			xml=xml.substring(0,cx)+xml.substring(cy+9);
			final List<CMObject> objs=new ArrayList<CMObject>();
			final String err=CMLib.coffeeMaker().fillCustomObjectsFromXML(custom,objs,new HashMap<String,String>());
			if((err!=null)&&(err.length()>0))
				warnings.add("Custom objects in the file could not be read: "+err);
			else
			if(objs.size()>0)
			{
				try
				{
					CMLib.coffeeMaker().importCustomObjects(null,objs,new HashSet<String>(),true);
				}
				catch(final IOException e)
				{
					warnings.add("Custom objects in the file could not be imported: "+e.getMessage());
				}
			}
		}
		// a player export can carry the script files of its items after the player
		// (CoffeeMaker.fillFileSet): not needed to fight, and not a player block
		final int fx=xml.indexOf("<FILES>");
		final int fy=xml.lastIndexOf("</FILES>");
		if((fx>=0)&&(fy>fx))
		{
			xml=xml.substring(0,fx)+xml.substring(fy+8);
			warnings.add("Script files attached to items in the file were left out; their items load without them.");
		}
		xml=xml.trim();
		if(xml.startsWith("<PLAYER>"))
			xml="<PLAYERS>"+xml+"</PLAYERS>";
		// only what the player carries; EXTRAINV is their property lying elsewhere in the world
		int itemsInFile=0;
		final Matcher inven=Pattern.compile("<INVEN>(.*?)</INVEN>",Pattern.DOTALL).matcher(xml);
		while(inven.find())
		{
			final Matcher m=Pattern.compile("<ITEM><ICLASS>").matcher(inven.group(1));
			while(m.find())
				itemsInFile++;
		}
		final List<MOB> mobs=new ArrayList<MOB>();
		final String err=CMLib.coffeeMaker().addPlayersAndAccountsFromXML(xml,new ArrayList<PlayerAccount>(),mobs,null);
		if((err!=null)&&(err.length()>0))
			throw new SimException("Could not read a player from '"+path+"': "+err);
		if(mobs.size()==0)
			throw new SimException("No player found in '"+path+"'.");
		final List<String> ids=new ArrayList<String>();
		int itemsLoaded=0;
		for(final MOB M : mobs)
			itemsLoaded+=M.numItems();
		if(itemsLoaded<itemsInFile)
			warnings.add((itemsInFile-itemsLoaded)+" item(s) in the file did not load ("+itemsLoaded+" of "+itemsInFile+" did).");
		for(final MOB M : mobs)
			ids.add(admit(M,path,new ArrayList<String>(warnings)));
		return ids;
	}

	/**
	 * Builds a character from nothing by actually levelling it, the same way
	 * the CHARGEN command does, so hit points and class skills come from the
	 * engine and not from guesses.
	 * @param spec name, race, charClass, level, stats{}, gear, proficiency
	 * @return the new character's id
	 * @throws SimException if the race or class is unknown
	 */
	public String create(final MiniJSON.JSONObject spec) throws SimException
	{
		final String name=str(spec,"name","Newbie").trim();
		final Race R=CMClass.getRace(str(spec,"race","Human"));
		if(R==null)
			throw new SimException("Unknown race '"+str(spec,"race","")+"'.");
		final CharClass C=CMClass.getCharClass(str(spec,"charClass","Fighter"));
		if(C==null)
			throw new SimException("Unknown class '"+str(spec,"charClass","")+"'.");
		final int level=Math.max(1,Math.min(num(spec,"level",1),CMProps.getIntVar(CMProps.Int.LASTPLAYERLEVEL)));
		final MOB mob=CMClass.getMOB("StdMOB");
		mob.setName(name.length()==0?"Newbie":name);
		mob.setPlayerStats((PlayerStats)CMClass.getCommon("DefaultPlayerStats"));
		CMLib.factions().setAlignment(mob,Faction.Align.NEUTRAL);
		align(mob,spec);
		mob.baseCharStats().setMyRace(R);
		mob.baseCharStats().setStat(CharStats.STAT_GENDER,'M');
		final MiniJSON.JSONObject stats=sub(spec,"stats");
		for(final int code : CharStats.CODES.BASECODES())
			mob.baseCharStats().setStat(code,num(stats,CharStats.CODES.NAME(code),10));
		mob.baseCharStats().setCurrentClass(C);
		mob.baseCharStats().setClassLevel(C,1);
		mob.basePhyStats().setArmor(100);
		mob.basePhyStats().setLevel(1);
		mob.basePhyStats().setSensesMask(0);
		mob.baseState().setHitPoints(20);
		mob.baseState().setMovement(100);
		mob.baseState().setMana(100);
		R.startRacing(mob,false);
		recover(mob);
		C.startCharacter(mob,false,false);
		for(int lvl=1;lvl<level;lvl++)
		{
			CMLib.leveler().level(mob);
			recover(mob);
		}
		if(bool(spec,"gear",true))
			autoEquip(mob);
		final int prof=num(spec,"proficiency",100);
		for(final Enumeration<Ability> a=mob.allAbilities();a.hasMoreElements();)
			a.nextElement().setProficiency(prof);
		for(final Enumeration<Ability> a=mob.effects();a.hasMoreElements();)
			a.nextElement().setProficiency(prof);
		final List<String> warnings=new ArrayList<String>();
		if(mob.basePhyStats().level()!=level)
			warnings.add("Asked for level "+level+" but the engine stopped at "+mob.basePhyStats().level()+".");
		return admit(mob,"",warnings);
	}

	/**
	 * Gives a mob a level-balanced weapon and a level-balanced piece of armor
	 * for each ordinary wear location, in materials its class may use.
	 * @param M the mob to dress
	 */
	protected void autoEquip(final MOB M)
	{
		final int level=M.basePhyStats().level();
		final CharClass C=M.baseCharStats().getCurrentClass();
		for(final long wornCode : Wearable.CODES.ALL())
		{
			if((wornCode==Wearable.IN_INVENTORY)
			||(wornCode==Wearable.WORN_HELD)
			||(wornCode==Wearable.WORN_MOUTH)
			||(wornCode==Wearable.WORN_FLOATING_NEARBY))
				continue;
			if(wornCode==Wearable.WORN_WIELD)
			{
				final Weapon W=CMClass.getWeapon("GenWeapon");
				W.setName("a sword");
				W.setDisplayText("a sword sits here");
				W.setWeaponClassification(Weapon.CLASS_SWORD);
				W.setWeaponDamageType(Weapon.TYPE_SLASHING);
				W.setMaterial(RawMaterial.RESOURCE_STEEL);
				switch(C.allowedWeaponLevel())
				{
				case CharClass.WEAPONS_DAGGERONLY:
					W.setName("a dagger");
					W.setDisplayText("a dagger sits here");
					W.setWeaponClassification(Weapon.CLASS_DAGGER);
					W.setWeaponDamageType(Weapon.TYPE_PIERCING);
					break;
				case CharClass.WEAPONS_NATURAL:
					W.setName("a wooden sword");
					W.setMaterial(RawMaterial.RESOURCE_OAK);
					break;
				case CharClass.WEAPONS_ROCKY:
					W.setName("a stone sword");
					W.setMaterial(RawMaterial.RESOURCE_STONE);
					break;
				case CharClass.WEAPONS_GOODCLERIC:
				case CharClass.WEAPONS_MAGELIKE:
					W.setName("a staff");
					W.setDisplayText("a staff sits here");
					W.setMaterial(RawMaterial.RESOURCE_OAK);
					W.setWeaponClassification(Weapon.CLASS_STAFF);
					W.setWeaponDamageType(Weapon.TYPE_BASHING);
					break;
				case CharClass.WEAPONS_FLAILONLY:
					W.setName("a flail");
					W.setDisplayText("a flail sits here");
					W.setWeaponClassification(Weapon.CLASS_FLAILED);
					W.setWeaponDamageType(Weapon.TYPE_BASHING);
					break;
				default:
					break;
				}
				W.setRawProperLocationBitmap(Wearable.WORN_WIELD|Wearable.WORN_HELD);
				W.setRawLogicalAnd(true);
				W.basePhyStats().setLevel(level);
				W.basePhyStats().setWeight(8);
				W.recoverPhyStats();
				CMLib.itemBuilder().balanceItemByLevel(W);
				M.addItem(W);
				W.wearIfPossible(M);
			}
			else
			{
				final Armor A=CMClass.getArmor("GenArmor");
				A.setRawProperLocationBitmap(wornCode);
				A.setMaterial(RawMaterial.RESOURCE_STEEL);
				if((CharClass.ARMOR_WEARMASK & wornCode) > 0)
				{
					switch(C.allowedArmorLevel())
					{
					case CharClass.ARMOR_CLOTH:
						A.setMaterial(RawMaterial.RESOURCE_COTTON);
						break;
					case CharClass.ARMOR_LEATHER:
						A.setMaterial(RawMaterial.RESOURCE_LEATHER);
						break;
					case CharClass.ARMOR_NONMETAL:
					case CharClass.ARMOR_VEGAN:
					case CharClass.ARMOR_OREONLY:
						A.setMaterial(RawMaterial.RESOURCE_OAK);
						break;
					default:
						break;
					}
				}
				final String adj=RawMaterial.CODES.NAME(A.material()).toLowerCase();
				A.setName(CMLib.english().startWithAorAn(adj)+" "+Wearable.CODES.USUAL(wornCode).toLowerCase());
				A.setDisplayText(A.name()+" sits here");
				A.basePhyStats().setLevel(level);
				A.basePhyStats().setWeight(8);
				A.recoverPhyStats();
				CMLib.itemBuilder().balanceItemByLevel(A);
				M.addItem(A);
				A.wearIfPossible(M);
			}
		}
		recover(M);
	}

	/**
	 * Unloads a character.
	 * @param id the character id
	 * @throws SimException if there is no such character
	 */
	public void close(final String id) throws SimException
	{
		final MOB M=getChar(id);
		chars.remove(id);
		sources.remove(id);
		notes.remove(id);
		M.destroy();
	}

	/* ------------------------------------------------------------------ */
	/* saving                                                               */
	/* ------------------------------------------------------------------ */

	protected static String blankTag(final String xml, final String tag)
	{
		return xml.replaceAll("<"+tag+">[^<]*</"+tag+">","<"+tag+"></"+tag+">");
	}

	/**
	 * Saves a character as a .cmare in the sim's character directory, in the
	 * engine's own player format, with the password and email blanked.
	 * @param id the character id
	 * @param fileName the name to save under, without path or extension
	 * @return the path written
	 * @throws SimException if the character can't be exported or written
	 */
	public String save(final String id, final String fileName) throws SimException
	{
		final MOB M=getChar(id);
		final String clean=fileName.trim().replaceAll("[^A-Za-z0-9_\\-]","_");
		if(clean.length()==0)
			throw new SimException("Give the save a name.");
		final Set<CMObject> custom=new HashSet<CMObject>();
		final Set<String> files=new HashSet<String>();
		String xml=CMLib.coffeeMaker().getPlayerXML(M,custom,files);
		if((xml==null)||(xml.length()==0))
			throw new SimException("The engine could not export "+M.Name()+".");
		if(!xml.trim().startsWith("<PLAYER>"))
			xml="<PLAYER>"+xml+"</PLAYER>";
		xml=blankTag(xml,"PASS");
		xml=blankTag(xml,"EMAL");
		xml=blankTag(xml,"LSIP");
		final String extra=CMLib.coffeeMaker().getExtraCustomXML(custom,files);
		final File dir=new File(CHAR_DIR);
		if((!dir.exists())&&(!dir.mkdirs()))
			throw new SimException("Can't create "+CHAR_DIR+".");
		final File F=new File(dir,clean+".cmare");
		try
		{
			Files.write(F.toPath(),(xml+((extra==null)?"":extra)).getBytes(StandardCharsets.UTF_8));
		}
		catch(final IOException e)
		{
			throw new SimException("Can't write "+F.getPath()+": "+e.getMessage());
		}
		sources.put(id,CHAR_DIR+"/"+F.getName());
		return CHAR_DIR+"/"+F.getName();
	}

	/* ------------------------------------------------------------------ */
	/* describing                                                           */
	/* ------------------------------------------------------------------ */

	/**
	 * The numbers a player sees on their score sheet, computed by the engine.
	 * @param mob the mob
	 * @return a json object of level, hp, mana, move, defence, prowess, damage, speed
	 */
	public static MiniJSON.JSONObject sheet(final MOB mob)
	{
		final MiniJSON.JSONObject o=obj();
		o.put("level",Integer.valueOf(mob.phyStats().level()));
		o.put("hp",Integer.valueOf(mob.maxState().getHitPoints()));
		o.put("mana",Integer.valueOf(mob.maxState().getMana()));
		o.put("move",Integer.valueOf(mob.maxState().getMovement()));
		o.put("defence",Integer.valueOf(-CMLib.combat().adjustedArmor(mob)));
		o.put("prowess",Integer.valueOf(CMLib.combat().adjustedAttackBonus(mob,null)-PROWESS_OFFSET));
		o.put("damage",Integer.valueOf(mob.phyStats().damage()));
		o.put("speed",Double.valueOf(Math.round(mob.phyStats().speed()*100.0)/100.0));
		final Item W=mob.fetchWieldedItem();
		o.put("wielding",(W==null)?"nothing":plain(W.name()));
		return o;
	}

	protected static String classLine(final MOB mob)
	{
		final StringBuilder s=new StringBuilder();
		final CharStats cs=mob.baseCharStats();
		for(int i=0;i<cs.numClasses();i++)
		{
			final CharClass C=cs.getMyClass(i);
			if(C==null)
				continue;
			if(s.length()>0)
				s.append(" / ");
			s.append(C.name()).append(' ').append(cs.getClassLevel(C));
		}
		return s.toString();
	}

	public MiniJSON.JSONObject summary(final String id, final MOB mob)
	{
		final MiniJSON.JSONObject o=obj();
		o.put("id",id);
		o.put("name",mob.Name());
		o.put("race",mob.baseCharStats().getMyRace().name());
		o.put("classes",classLine(mob));
		o.put("level",Integer.valueOf(mob.basePhyStats().level()));
		o.put("source",sources.containsKey(id)?sources.get(id):"");
		return o;
	}

	public Object[] listChars()
	{
		final List<Object> all=new ArrayList<Object>();
		for(final Map.Entry<String,MOB> e : chars.entrySet())
			all.add(summary(e.getKey(),e.getValue()));
		return arr(all);
	}

	protected static String wornName(final long code)
	{
		if(code==Wearable.IN_INVENTORY)
			return "";
		final StringBuilder s=new StringBuilder();
		for(final long c : Wearable.CODES.ALL())
		{
			if((c!=Wearable.IN_INVENTORY)&&((code&c)==c))
			{
				if(s.length()>0)
					s.append(", ");
				s.append(Wearable.CODES.NAME(c));
			}
		}
		return s.toString();
	}

	protected static MiniJSON.JSONObject describeItem(final int index, final Item I)
	{
		final MiniJSON.JSONObject o=obj();
		o.put("i",Integer.valueOf(index));
		o.put("name",plain(I.name()));
		o.put("cls",I.ID());
		o.put("level",Integer.valueOf(I.basePhyStats().level()));
		o.put("worn",wornName(I.rawWornCode()));
		o.put("fits",wornName(I.rawProperLocationBitmap()));
		o.put("enchant",Integer.valueOf(I.basePhyStats().ability()));
		o.put("uses",Integer.valueOf(I.usesRemaining()));
		o.put("weight",Integer.valueOf(I.basePhyStats().weight()));
		o.put("material",RawMaterial.CODES.NAME(I.material()));
		o.put("allAtOnce",Boolean.valueOf(I.rawLogicalAnd()));
		try
		{
			o.put("identity",plain(I.secretIdentity()).replace("\r",""));
		}
		catch(final Exception e)
		{
			o.put("identity","");
		}
		if(I.container()!=null)
			o.put("inside",plain(I.container().name()));
		if(I instanceof Weapon)
		{
			final Weapon W=(Weapon)I;
			o.put("kind","weapon");
			o.put("attack",Integer.valueOf(I.basePhyStats().attackAdjustment()));
			o.put("damage",Integer.valueOf(I.basePhyStats().damage()));
			final int wc=W.weaponClassification();
			final int wt=W.weaponDamageType();
			o.put("wclass",((wc>=0)&&(wc<Weapon.CLASS_DESCS.length))?Weapon.CLASS_DESCS[wc]:(""+wc));
			o.put("wtype",((wt>=0)&&(wt<Weapon.TYPE_DESCS.length))?Weapon.TYPE_DESCS[wt]:(""+wt));
		}
		else
		if(I instanceof Armor)
		{
			o.put("kind","armor");
			o.put("armor",Integer.valueOf(I.basePhyStats().armor()));
			final Armor A=(Armor)I;
			o.put("layer",Integer.valueOf(A.getClothingLayer()));
			o.put("seeThrough",Boolean.valueOf((A.getLayerAttributes()&Armor.LAYERMASK_SEETHROUGH)!=0));
			o.put("multiWear",Boolean.valueOf((A.getLayerAttributes()&Armor.LAYERMASK_MULTIWEAR)!=0));
		}
		else
			o.put("kind","other");
		final List<Object> fx=new ArrayList<Object>();
		for(final Enumeration<Ability> a=I.effects();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if(A==null)
				continue;
			final MiniJSON.JSONObject f=obj();
			f.put("id",A.ID());
			f.put("name",A.name());
			f.put("text",A.text());
			String says="";
			try
			{
				says=plain(A.accountForYourself());
			}
			catch(final Exception e)
			{
			}
			f.put("says",says);
			fx.add(f);
		}
		o.put("props",arr(fx));
		return o;
	}

	/**
	 * Everything the UI shows and edits about one character.
	 * @param id the character id
	 * @return the character as json
	 * @throws SimException if there is no such character
	 */
	public MiniJSON.JSONObject describe(final String id) throws SimException
	{
		final MOB mob=getChar(id);
		recover(mob);
		mob.resetToMaxState();
		final MiniJSON.JSONObject o=summary(id,mob);
		o.put("raceId",mob.baseCharStats().getMyRace().ID());
		o.put("isPlayer",Boolean.valueOf(mob.isPlayer()));
		o.put("sheet",sheet(mob));

		final List<Object> classes=new ArrayList<Object>();
		final CharStats bcs=mob.baseCharStats();
		for(int i=0;i<bcs.numClasses();i++)
		{
			final CharClass C=bcs.getMyClass(i);
			if(C==null)
				continue;
			final MiniJSON.JSONObject c=obj();
			c.put("id",C.ID());
			c.put("name",C.name());
			c.put("level",Integer.valueOf(bcs.getClassLevel(C)));
			c.put("current",Boolean.valueOf(C==bcs.getCurrentClass()));
			classes.add(c);
		}
		o.put("classList",arr(classes));

		final List<Object> stats=new ArrayList<Object>();
		for(final int code : CharStats.CODES.BASECODES())
		{
			final MiniJSON.JSONObject s=obj();
			s.put("id",CharStats.CODES.NAME(code));
			s.put("base",Integer.valueOf(bcs.getStat(code)));
			s.put("now",Integer.valueOf(mob.charStats().getStat(code)));
			s.put("max",Integer.valueOf(mob.charStats().getMaxStat(code)));
			stats.add(s);
		}
		o.put("stats",arr(stats));

		final MiniJSON.JSONObject base=obj();
		base.put("hp",Integer.valueOf(mob.baseState().getHitPoints()));
		base.put("mana",Integer.valueOf(mob.baseState().getMana()));
		base.put("move",Integer.valueOf(mob.baseState().getMovement()));
		base.put("attack",Integer.valueOf(mob.basePhyStats().attackAdjustment()));
		base.put("armor",Integer.valueOf(mob.basePhyStats().armor()));
		base.put("damage",Integer.valueOf(mob.basePhyStats().damage()));
		base.put("speed",Double.valueOf(mob.basePhyStats().speed()));
		o.put("base",base);

		final List<Object> saves=new ArrayList<Object>();
		for(final int code : CharStats.CODES.SAVING_THROWS())
		{
			final MiniJSON.JSONObject s=obj();
			s.put("id",CharStats.CODES.NAME(code));
			s.put("base",Integer.valueOf(bcs.getStat(code)));
			s.put("now",Integer.valueOf(mob.charStats().getSave(code)));
			saves.add(s);
		}
		o.put("saves",arr(saves));

		final List<Object> abilities=new ArrayList<Object>();
		for(final Enumeration<Ability> a=mob.abilities();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if(A==null)
				continue;
			final MiniJSON.JSONObject b=obj();
			b.put("id",A.ID());
			b.put("name",A.name());
			b.put("type",Ability.ACODE.DESCS.get(A.classificationCode()&Ability.ALL_ACODES));
			b.put("prof",Integer.valueOf(A.proficiency()));
			b.put("auto",Boolean.valueOf(A.isAutoInvoked()));
			b.put("quality",Ability.QUALITY_DESCS[A.abstractQuality()]);
			abilities.add(b);
		}
		o.put("abilities",arr(abilities));

		final List<Object> exps=new ArrayList<Object>();
		for(final Enumeration<String> e=mob.expertises();e.hasMoreElements();)
			exps.add(e.nextElement());
		o.put("expertises",arr(exps));

		final List<Object> effects=new ArrayList<Object>();
		for(final Enumeration<Ability> a=mob.effects();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if(A==null)
				continue;
			final MiniJSON.JSONObject f=obj();
			f.put("id",A.ID());
			f.put("name",A.name());
			f.put("text",A.text());
			f.put("fromSkill",Boolean.valueOf(mob.fetchAbility(A.ID())!=null));
			effects.add(f);
		}
		o.put("effects",arr(effects));

		final List<Object> items=new ArrayList<Object>();
		for(int i=0;i<mob.numItems();i++)
		{
			final Item I=mob.getItem(i);
			if(I!=null)
				items.add(describeItem(i,I));
		}
		o.put("items",arr(items));

		final List<String> w=notes.get(id);
		o.put("warnings",(w==null)?new Object[0]:arr(w));
		final CharClass cur=mob.charStats().getCurrentClass();
		o.put("armorRule",(cur==null)?"":cur.getArmorLimitDesc());
		o.put("armorMisfits",arr(armorMisfits(mob)));
		if(cur!=null)
			o.put("armorFumbleStat",CharStats.CODES.DESC(cur.getAttackAttribute()).toLowerCase());
		return o;
	}

	/* ------------------------------------------------------------------ */
	/* editing                                                              */
	/* ------------------------------------------------------------------ */

	protected Item itemAt(final MOB mob, final MiniJSON.JSONObject op) throws SimException
	{
		final int i=bool(op,"last",false)?(mob.numItems()-1):num(op,"i",-1);
		final Item I=((i>=0)&&(i<mob.numItems()))?mob.getItem(i):null;
		if(I==null)
			throw new SimException("No item at position "+i+".");
		return I;
	}

	protected static long slotCode(final String slot) throws SimException
	{
		for(final long c : Wearable.CODES.ALL())
		{
			if((c!=Wearable.IN_INVENTORY)&&(Wearable.CODES.NAME(c).equalsIgnoreCase(slot.trim())))
				return c;
		}
		throw new SimException("Unknown wear location '"+slot+"'.");
	}

	private static java.lang.reflect.Method findMethod(Class<?> c, final String name, final Class<?>... args)
	{
		for(;c!=null;c=c.getSuperclass())
		{
			try
			{
				final java.lang.reflect.Method m=c.getDeclaredMethod(name,args);
				m.setAccessible(true);
				return m;
			}
			catch(final Exception e)
			{
			}
		}
		return null;
	}

	/**
	 * Applies a player's class restrictions to one of the character's own
	 * messages, the way StdCharClass.okMessage does.  The engine runs that only
	 * for characters with a session (players), and simulated characters have
	 * none, so without this a thief in metal armor or a monk with a sword would
	 * never fumble.  It calls the class's own armorCheck and weaponCheck, so the
	 * rules and the roll (the class's attack stat x2 to get away with it) are
	 * the engine's.
	 * @param mob the simulated player character
	 * @param msg a message being previewed
	 * @return false if the class makes the character fumble it
	 */
	public static boolean classAllows(final MOB mob, final CMMsg msg)
	{
		if((mob==null)||(msg.source()!=mob)||(msg.tool()==null)||(mob.location()==null))
			return true;
		final CharClass C=mob.charStats().getCurrentClass();
		if(C==null)
			return true;
		try
		{
			final java.lang.reflect.Method armor=findMethod(C.getClass(),"armorCheck",MOB.class,int.class,Environmental.class);
			if((armor!=null)&&(!((Boolean)armor.invoke(C,mob,Integer.valueOf(msg.sourceCode()),msg.tool())).booleanValue()))
			{
				final java.lang.reflect.Method fail=findMethod(C.getClass(),"armorFailMessage");
				final String text=(fail!=null)?(String)fail.invoke(C):"<S-NAME> fumble(s) <S-HIS-HER> <SKILL> due to <S-HIS-HER> armor!";
				mob.location().show(mob,null,CMMsg.MSG_OK_VISUAL,CMStrings.replaceAll(text,"<SKILL>",msg.tool().name()+" attempt"));
				return false;
			}
			final java.lang.reflect.Method weapon=findMethod(C.getClass(),"weaponCheck",MOB.class,int.class,Environmental.class);
			if((weapon!=null)&&(!((Boolean)weapon.invoke(C,mob,Integer.valueOf(msg.sourceCode()),msg.tool())).booleanValue()))
				return false;
		}
		catch(final Exception e)
		{
		}
		return true;
	}

	/**
	 * A Healer's prayers heal double, but Healer.executeMsg only does that for
	 * a player, and a character in the sim has no session.  This does the same
	 * to a healing message on its way through.  Undead are left alone: they turn
	 * healing into damage before the class sees it (Races/Undead.okMessage).
	 * Another character is only healed double when the Healer stands before it
	 * in the room, which is the order the engine hands the message out in.
	 * @param msg the message being previewed
	 */
	public static void classHeals(final CMMsg msg)
	{
		if((msg.targetMinor()!=CMMsg.TYP_HEALING)
		||(msg.value()<=0)
		||(!(msg.target() instanceof MOB))
		||(!(msg.tool() instanceof Ability))
		||((((Ability)msg.tool()).classificationCode()&Ability.ALL_ACODES)!=Ability.ACODE_PRAYER))
			return;
		final MOB healer=msg.source();
		final MOB target=(MOB)msg.target();
		if((healer==null)
		||(healer.playerStats()==null)
		||(!healer.isMonster())
		||(!healer.isMine(msg.tool()))
		||(CMLib.ableMapper().getQualifyingLevel("Healer",true,msg.tool().ID())<=0)
		||(CMLib.flags().isUndead(target)))
			return;
		boolean isHealer=false;
		for(int c=0;c<healer.charStats().numClasses();c++)
			isHealer=isHealer||healer.charStats().getMyClass(c).ID().equals("Healer");
		if(!isHealer)
			return;
		if((healer!=target)&&(healer.location()!=null))
		{
			for(final Enumeration<MOB> m=healer.location().inhabitants();m.hasMoreElements();)
			{
				final MOB M=m.nextElement();
				if(M==target)
					return;
				if(M==healer)
					break;
			}
		}
		msg.setValue(msg.value()*2);
	}

	/**
	 * Reads "align": good, neutral or evil, and gives it to a mob.
	 * @param M the mob
	 * @param spec the description it may be in
	 * @throws SimException if it's none of the three
	 */
	protected static void align(final MOB M, final MiniJSON.JSONObject spec) throws SimException
	{
		final String s=str(spec,"align","").trim().toUpperCase();
		if(s.length()==0)
			return;
		if(!s.equals("GOOD")&&!s.equals("NEUTRAL")&&!s.equals("EVIL"))
			throw new SimException("align is good, neutral or evil, not '"+s+"'.");
		CMLib.factions().setAlignment(M,Faction.Align.valueOf(s));
	}

	/**
	 * Says which of a character's worn items break its current class's armor rule.
	 * @param mob the character
	 * @return the offending items' names, empty if none
	 */
	public static List<String> armorMisfits(final MOB mob)
	{
		final List<String> out=new ArrayList<String>();
		final CharClass C=mob.charStats().getCurrentClass();
		if((C==null)||(C.allowedArmorLevel()==CharClass.ARMOR_ANY))
			return out;
		for(int i=0;i<mob.numItems();i++)
		{
			final Item I=mob.getItem(i);
			if((I!=null)
			&&(!I.amWearingAt(Wearable.IN_INVENTORY))
			&&((I.rawWornCode()&CharClass.ARMOR_WEARMASK)>0)
			&&(!CMLib.utensils().armorCheck(mob,I,C.allowedArmorLevel())))
				out.add(plain(I.name()));
		}
		return out;
	}

	protected static int descCode(final String[] descs, final String name, final String what) throws SimException
	{
		for(int c=0;c<descs.length;c++)
		{
			if(descs[c].equalsIgnoreCase(name.trim()))
				return c;
		}
		throw new SimException("Unknown "+what+" '"+name+"'.");
	}

	protected static int statCode(final String name) throws SimException
	{
		final int code=CharStats.CODES.findWhole(name,true);
		if(code<0)
			throw new SimException("Unknown stat '"+name+"'.");
		return code;
	}

	/**
	 * Applies one edit to a character.  Each edit changes base values through
	 * the same engine calls the game uses; the caller recovers and re-describes
	 * the character afterwards.
	 * @param mob the character
	 * @param op the edit, as {op:name, ...}
	 * @throws SimException if the edit makes no sense
	 */
	protected void applyOp(final MOB mob, final MiniJSON.JSONObject op) throws SimException
	{
		final String what=str(op,"op","");
		if(what.equals("name"))
		{
			final String n=str(op,"value","").trim();
			if(n.length()>0)
				mob.setName(n);
		}
		else
		if(what.equals("race"))
		{
			final Race R=CMClass.getRace(str(op,"value",""));
			if(R==null)
				throw new SimException("Unknown race '"+str(op,"value","")+"'.");
			mob.baseCharStats().setMyRace(R);
			recover(mob);
			R.startRacing(mob,false);
		}
		else
		if(what.equals("stat"))
			mob.baseCharStats().setStat(statCode(str(op,"id","")),num(op,"value",10));
		else
		if(what.equals("base"))
		{
			final String id=str(op,"id","");
			if(id.equals("hp"))
				mob.baseState().setHitPoints(Math.max(1,num(op,"value",1)));
			else
			if(id.equals("mana"))
				mob.baseState().setMana(Math.max(0,num(op,"value",0)));
			else
			if(id.equals("move"))
				mob.baseState().setMovement(Math.max(0,num(op,"value",0)));
			else
			if(id.equals("attack"))
				mob.basePhyStats().setAttackAdjustment(num(op,"value",0));
			else
			if(id.equals("armor"))
				mob.basePhyStats().setArmor(num(op,"value",100));
			else
			if(id.equals("damage"))
				mob.basePhyStats().setDamage(num(op,"value",0));
			else
			if(id.equals("speed"))
				mob.basePhyStats().setSpeed(Math.max(0.1,dbl(op,"value",1.0)));
			else
			if(id.equals("xp"))
			{
				// -1: halfway through his current level, so an XP cost takes from it as in the game
				// (the game de-levels below getLevelExperience(level-2); the next level is at level-1)
				final int v=num(op,"value",-1);
				final int lvl=mob.basePhyStats().level();
				final int low=CMLib.leveler().getLevelExperience(mob,lvl-2);
				final int high=CMLib.leveler().getLevelExperience(mob,lvl-1);
				mob.setExperience((v<0)?(low+(high-low)/2):v);
			}
			else
				throw new SimException("Unknown base value '"+id+"'.");
		}
		else
		if(what.equals("classLevel"))
		{
			final CharClass C=CMClass.getCharClass(str(op,"id",""));
			if(C==null)
				throw new SimException("Unknown class '"+str(op,"id","")+"'.");
			final CharStats bcs=mob.baseCharStats();
			final CharClass current=bcs.getCurrentClass();
			bcs.setClassLevel(C,Math.max(0,num(op,"value",1)));
			if(current!=null)
				bcs.setCurrentClass(current);
			int total=0;
			for(int i=0;i<bcs.numClasses();i++)
				total+=Math.max(0,bcs.getClassLevel(bcs.getMyClass(i)));
			mob.basePhyStats().setLevel(Math.max(1,total));
		}
		else
		if(what.equals("currentClass"))
		{
			final CharClass C=CMClass.getCharClass(str(op,"id",""));
			if(C==null)
				throw new SimException("Unknown class '"+str(op,"id","")+"'.");
			mob.baseCharStats().setCurrentClass(C);
		}
		else
		if(what.equals("levelUp"))
			CMLib.leveler().level(mob);
		else
		if(what.equals("levelDown"))
		{
			if(mob.basePhyStats().level()>1)
				CMLib.leveler().unLevel(mob,false);
		}
		else
		if(what.equals("addAbility"))
		{
			final String id=str(op,"id","");
			if(mob.fetchAbility(id)!=null)
				throw new SimException(mob.Name()+" already knows "+id+".");
			final Ability A=CMClass.getAbility(id);
			if(A==null)
				throw new SimException("Unknown ability '"+id+"'.");
			A.setProficiency(Math.max(0,Math.min(100,num(op,"value",100))));
			mob.addAbility(A);
			A.autoInvocation(mob,false);
		}
		else
		if(what.equals("forget"))
		{
			// drops the known skill but leaves any effect of it, as a remort does
			final Ability A=mob.fetchAbility(str(op,"id",""));
			if(A!=null)
				mob.delAbility(A);
		}
		else
		if(what.equals("delAbility"))
		{
			final Ability A=mob.fetchAbility(str(op,"id",""));
			if(A!=null)
			{
				mob.delAbility(A);
				final Ability E=mob.fetchEffect(A.ID());
				if(E!=null)
				{
					E.unInvoke();
					mob.delEffect(E);
				}
			}
		}
		else
		if(what.equals("prof"))
		{
			final Ability A=mob.fetchAbility(str(op,"id",""));
			if(A==null)
				throw new SimException(mob.Name()+" doesn't know "+str(op,"id","")+".");
			final int p=Math.max(0,Math.min(100,num(op,"value",100)));
			A.setProficiency(p);
			final Ability E=mob.fetchEffect(A.ID());
			if(E!=null)
				E.setProficiency(p);
		}
		else
		if(what.equals("addExpertise"))
		{
			final String code=str(op,"id","").trim().toUpperCase();
			if(CMLib.expertises().getDefinition(code)==null)
				throw new SimException("Unknown expertise '"+code+"'.");
			mob.addExpertise(code);
		}
		else
		if(what.equals("delExpertise"))
			mob.delExpertise(str(op,"id","").trim().toUpperCase());
		else
		if(what.equals("addEffect"))
		{
			final Ability A=CMClass.getAbility(str(op,"id",""));
			if(A==null)
				throw new SimException("Unknown ability '"+str(op,"id","")+"'.");
			A.setMiscText(str(op,"text",""));
			// a spell made permanent keeps the proficiency it was cast with (100 from a wand or scroll)
			if(op.containsKey("prof"))
				A.setProficiency(num(op,"prof",100));
			mob.addNonUninvokableEffect(A);
		}
		else
		if(what.equals("password"))
		{
			// so that he can log in, once saved into the database of a real test server
			if(mob.playerStats()==null)
				throw new SimException(mob.Name()+" has no player record.");
			mob.playerStats().setPassword(str(op,"value","sim-remort"));
		}
		else
		if(what.equals("dbReload"))
		{
			// what a reboot does to his effects: saved as the game saves a player, read back
			// as it reads one at login, and the effects that came back replace the ones he had
			final String name=mob.Name();
			if(CMLib.players().getPlayer(name)!=null)
				throw new SimException(name+" is also a loaded player; the reload would only find that one.");
			if(CMLib.database().DBUserSearch(name)==null)
				CMLib.database().DBCreateCharacter(mob);
			CMLib.database().DBUpdatePlayer(mob);
			final MOB loaded=CMLib.database().DBReadPlayer(name);
			if(loaded==null)
				throw new SimException("Could not read "+name+" back from the database.");
			final List<Ability> back=new ArrayList<Ability>();
			for(final Enumeration<Ability> e=loaded.personalEffects();e.hasMoreElements();)
				back.add(e.nextElement());
			CMLib.players().delPlayer(loaded);
			if(loaded.location()!=null)
				loaded.location().delInhabitant(loaded);
			for(final Ability A : back)
				loaded.delEffect(A);
			mob.delAllEffects(false);
			for(final Ability A : back)
			{
				if(A.canBeUninvoked())
					mob.addEffect(A);
				else
					mob.addNonUninvokableEffect(A);
			}
			recover(mob);
		}
		else
		if(what.equals("remort"))
		{
			// the game's own REMORT command, answered as a player would: a session that
			// counts as real, a password to re-enter, and a start room for it to send him to
			// (the sim's area joins the map only while it runs).  What it prompts for besides
			// the password is whatever REMORTRETAIN doesn't keep, so run a sim that keeps
			// race, gender, stats and class, or the prompts get empty answers.
			if(mob.playerStats()==null)
				throw new SimException(mob.Name()+" has no player record.");
			final Session oldSession=mob.session();
			final SimSampler.Ear E=new SimSampler.Ear();
			E.setStat("FAKE","false");
			E.setMob(mob);
			mob.setSession(E);
			final String pass="sim-remort";
			mob.playerStats().setPassword(pass);
			E.setFakeInput(pass);
			CMLib.map().addArea(area);
			try
			{
				mob.doCommand(new XVector<String>("REMORT"),0);
			}
			finally
			{
				CMLib.map().delArea(area);
				mob.setSession(oldSession);
			}
			Log.sysOut("SimWorld","remort of "+mob.Name()+": "+E.heard());
			if(mob.fetchEffect("RemoteFailSafe")!=null)
				throw new SimException("The remort did not finish: "+E.heard());
			recover(mob);
		}
		else
		if(what.equals("cast"))
		{
			// one spell cast for real on another loaded character (or on himself), full of mana
			// and with a session that counts as real, which Permanency asks for.
			// auto: the way a wand or a potion does it.
			final MOB onM=op.containsKey("target")?getChar(str(op,"target","")):mob;
			final boolean auto=bool(op,"auto",false);
			final Ability A=auto?CMClass.getAbility(str(op,"id","")):mob.fetchAbility(str(op,"id",""));
			if(A==null)
				throw new SimException(mob.Name()+" doesn't know '"+str(op,"id","")+"'.");
			final Session oldSession=mob.session();
			final SimSampler.Ear E=new SimSampler.Ear();
			E.setStat("FAKE","false");
			E.setMob(mob);
			mob.setSession(E);
			boolean worked=false;
			try
			{
				recover(mob);
				mob.resetToMaxState();
				worked=A.invoke(mob,new XVector<String>(onM.Name()),onM,auto,auto?mob.phyStats().level():0);
			}
			finally
			{
				mob.setSession(oldSession);
			}
			recover(onM);
			if(!worked)
				throw new SimException(A.ID()+" failed: "+E.heard());
		}
		else
		if(what.equals("delEffect"))
		{
			final Ability E=mob.fetchEffect(str(op,"id",""));
			if(E!=null)
			{
				E.unInvoke();
				mob.delEffect(E);
			}
		}
		else
		if(what.equals("wear"))
		{
			final Item I=itemAt(mob,op);
			final String slot=str(op,"slot","");
			if(I.container()!=null)
				I.setContainer(null);
			if(slot.length()==0)
				I.unWear();
			else
			{
				final long code=slotCode(slot);
				I.unWear();
				if(!I.canWear(mob,code))
				{
					// take off only what blocks it there, as WEAR would: anything on a layer
					// above it or within one of its own, so properly layered clothing stays on
					final short layer=(I instanceof Armor)?((Armor)I).getClothingLayer():0;
					final short attrs=(I instanceof Armor)?((Armor)I).getLayerAttributes():0;
					for(final Item blocker : mob.fetchWornItems(code,layer,attrs))
					{
						if(blocker!=I)
							blocker.unWear();
					}
				}
				I.wearAt(code);
			}
			// the mob caches what it wields; a weapon put on or taken off here must be seen
			forgetWielded(mob);
		}
		else
		if(what.equals("item"))
		{
			final Item I=itemAt(mob,op);
			if(has(op,"name"))
				I.setName(str(op,"name",I.name()));
			if(has(op,"level"))
				I.basePhyStats().setLevel(num(op,"level",1));
			if(has(op,"enchant"))
				I.basePhyStats().setAbility(num(op,"enchant",0));
			if(has(op,"attack"))
				I.basePhyStats().setAttackAdjustment(num(op,"attack",0));
			if(has(op,"damage"))
				I.basePhyStats().setDamage(num(op,"damage",0));
			if(has(op,"armor"))
				I.basePhyStats().setArmor(num(op,"armor",0));
			if(has(op,"uses"))
				I.setUsesRemaining(Math.max(0,num(op,"uses",100)));
			if(has(op,"weight"))
				I.basePhyStats().setWeight(Math.max(0,num(op,"weight",1)));
			if(has(op,"material"))
			{
				final int code=RawMaterial.CODES.FIND_IgnoreCase(str(op,"material",""));
				if(code<0)
					throw new SimException("Unknown material '"+str(op,"material","")+"'.");
				I.setMaterial(code);
			}
			if(has(op,"wclass")||has(op,"wtype"))
			{
				if(!(I instanceof Weapon))
					throw new SimException(plain(I.name())+" is not a weapon.");
				final Weapon W=(Weapon)I;
				if(has(op,"wclass"))
					W.setWeaponClassification(descCode(Weapon.CLASS_DESCS,str(op,"wclass",""),"weapon class"));
				if(has(op,"wtype"))
					W.setWeaponDamageType(descCode(Weapon.TYPE_DESCS,str(op,"wtype",""),"damage type"));
			}
			if(has(op,"fits"))
			{
				long bits=0;
				for(final Object o : list(op,"fits"))
					bits|=slotCode(String.valueOf(o));
				if(bits==0)
					throw new SimException("Pick at least one place the item can be worn.");
				final boolean wasWorn=!I.amWearingAt(Wearable.IN_INVENTORY);
				I.unWear();
				I.setRawProperLocationBitmap(bits);
				if(wasWorn)
					I.wearIfPossible(mob);
			}
			if(has(op,"layer")||has(op,"seeThrough")||has(op,"multiWear"))
			{
				if(!(I instanceof Armor))
					throw new SimException(plain(I.name())+" is not armor or clothing, so it has no layer.");
				final Armor A=(Armor)I;
				final boolean wasWorn=!I.amWearingAt(Wearable.IN_INVENTORY);
				final long where=I.rawWornCode();
				I.unWear();
				if(has(op,"layer"))
					A.setClothingLayer((short)num(op,"layer",0));
				short attrs=A.getLayerAttributes();
				if(has(op,"seeThrough"))
					attrs=(short)(bool(op,"seeThrough",false)?(attrs|Armor.LAYERMASK_SEETHROUGH):(attrs&~Armor.LAYERMASK_SEETHROUGH));
				if(has(op,"multiWear"))
					attrs=(short)(bool(op,"multiWear",false)?(attrs|Armor.LAYERMASK_MULTIWEAR):(attrs&~Armor.LAYERMASK_MULTIWEAR));
				A.setLayerAttributes(attrs);
				if(wasWorn&&(!I.canWear(mob,where)))
					throw new SimException("With that layer, "+plain(I.name())+" clashes with something already worn there, so it was taken off.");
				if(wasWorn)
					I.wearAt(where);
			}
			if(has(op,"allAtOnce"))
			{
				final boolean wasWorn=!I.amWearingAt(Wearable.IN_INVENTORY);
				I.unWear();
				I.setRawLogicalAnd(bool(op,"allAtOnce",false));
				if(wasWorn)
					I.wearIfPossible(mob);
			}
			I.recoverPhyStats();
		}
		else
		if(what.equals("itemProp"))
		{
			final Item I=itemAt(mob,op);
			final String pid=str(op,"id","");
			final Ability old=I.fetchEffect(pid);
			if(old!=null)
				I.delEffect(old);
			if(!bool(op,"remove",false))
			{
				final Ability A=CMClass.getAbility(pid);
				if(A==null)
					throw new SimException("Unknown property '"+pid+"'.");
				A.setMiscText(str(op,"text",""));
				I.addNonUninvokableEffect(A);
			}
			I.recoverPhyStats();
		}
		else
		if(what.equals("delItem"))
		{
			final Item I=itemAt(mob,op);
			I.unWear();
			I.destroy();
		}
		else
		if(what.equals("addItem"))
		{
			final String kind=str(op,"kind","weapon");
			final Item I=kind.equals("armor")?(Item)CMClass.getArmor("GenArmor"):(Item)CMClass.getWeapon("GenWeapon");
			I.setName(str(op,"name",kind.equals("armor")?"a piece of armor":"a weapon"));
			I.setDisplayText(I.name()+" sits here");
			I.basePhyStats().setLevel(Math.max(1,num(op,"level",mob.basePhyStats().level())));
			I.basePhyStats().setWeight(8);
			if(I instanceof Weapon)
			{
				final Weapon W=(Weapon)I;
				W.setWeaponClassification(Weapon.CLASS_SWORD);
				W.setWeaponDamageType(Weapon.TYPE_SLASHING);
				W.setMaterial(RawMaterial.RESOURCE_STEEL);
				W.setRawProperLocationBitmap(Wearable.WORN_WIELD|Wearable.WORN_HELD);
				W.setRawLogicalAnd(false);
			}
			else
			{
				I.setMaterial(RawMaterial.RESOURCE_STEEL);
				I.setRawProperLocationBitmap(slotCode(str(op,"slot","TORSO")));
			}
			I.recoverPhyStats();
			CMLib.itemBuilder().balanceItemByLevel(I);
			mob.addItem(I);
		}
		else
			throw new SimException("Unknown edit '"+what+"'.");
	}

	/**
	 * Applies a list of edits to a character and returns it re-described.
	 * @param id the character id
	 * @param ops the edits
	 * @return the character as json
	 * @throws SimException if an edit fails; edits before it stay applied
	 */
	public MiniJSON.JSONObject edit(final String id, final Object[] ops) throws SimException
	{
		final MOB mob=getChar(id);
		try
		{
			for(final Object o : ops)
			{
				if(o instanceof MiniJSON.JSONObject)
					applyOp(mob,(MiniJSON.JSONObject)o);
			}
		}
		finally
		{
			recover(mob);
			mob.resetToMaxState();
		}
		return describe(id);
	}

	/* ------------------------------------------------------------------ */
	/* targets                                                              */
	/* ------------------------------------------------------------------ */

	/**
	 * Gives a target its skills, before its sheet is matched to what was seen.
	 *
	 * "charClass" makes it that class and hands it what the class teaches by
	 * itself up to its level, the way CombatAbilities.newCharacter does it for
	 * a live mob.  "abilities" are ability IDs it knows besides.  They are only
	 * used in a fight run with foeAI, except those that work by themselves
	 * (Parry, Dodge).  "armed" puts a weapon in its hand that adds nothing to
	 * its attack or damage: Disarm can't be tried without one, and can't be
	 * tried on it without one either.  One that knows Shield Bash gets a shield.
	 * @param M the target
	 * @param spec the target description
	 * @throws SimException if a class or ability doesn't exist
	 */
	protected void teachTarget(final MOB M, final MiniJSON.JSONObject spec) throws SimException
	{
		final String className=str(spec,"charClass","").trim();
		if(className.length()>0)
		{
			final CharClass C=CMClass.findCharClass(className);
			if(C==null)
				throw new SimException("Unknown class '"+className+"'.");
			M.baseCharStats().setCurrentClass(C);
			M.baseCharStats().setClassLevel(C,M.basePhyStats().level());
			M.recoverCharStats();
			C.startCharacter(M,true,false);
		}
		for(final Object o : list(spec,"abilities"))
		{
			final Ability A=CMClass.getAbility(o.toString().trim());
			if(A==null)
				throw new SimException("Unknown ability '"+o+"' in the target's abilities.");
			if(M.fetchAbility(A.ID())!=null)
				continue;
			// what CombatAbilities uses for a skill the mob's class doesn't teach
			A.setProficiency(75);
			M.addAbility(A);
			A.autoInvocation(M,false);
		}
		if(bool(spec,"armed",false))
		{
			final Weapon W=CMClass.getWeapon("GenWeapon");
			W.setName("a plain blade");
			W.setDisplayText("a plain blade sits here");
			W.setWeaponClassification(Weapon.CLASS_SWORD);
			W.setWeaponDamageType(Weapon.TYPE_SLASHING);
			W.setMaterial(RawMaterial.RESOURCE_STEEL);
			W.setRawProperLocationBitmap(Wearable.WORN_WIELD);
			W.basePhyStats().setLevel(1);
			W.basePhyStats().setDamage(0);
			W.basePhyStats().setAttackAdjustment(0);
			W.recoverPhyStats();
			M.addItem(W);
			W.wearAt(Wearable.WORN_WIELD);
			if(M.fetchAbility("Skill_Bash")!=null)
			{
				final Item S=CMClass.getArmor("GenShield");
				S.setName("a plain shield");
				S.setDisplayText("a plain shield sits here");
				S.basePhyStats().setLevel(1);
				S.basePhyStats().setArmor(0);
				S.recoverPhyStats();
				M.addItem(S);
				S.wearAt(Wearable.WORN_HELD);
			}
			forgetWielded(M);
		}
	}

	/**
	 * Builds a throwaway opponent in the arena.
	 *
	 * kind "generic" is the engine's standard mob for a level.  kind
	 * "observed" starts from that and then moves base values until the
	 * computed sheet reads what the user saw in game (hit points, armored
	 * defence, combat prowess, damage, stats, saves), since those are the
	 * numbers skills like Analyze Mark reveal.
	 * @param spec the target description
	 * @return the mob, standing in the arena and not ticking
	 * @throws SimException if the description is unusable
	 */
	public MOB buildTarget(final MiniJSON.JSONObject spec) throws SimException
	{
		final int level=Math.max(1,num(spec,"level",1));
		final MOB M=CMClass.getMOB("StdMOB");
		final Race R=CMClass.getRace(str(spec,"race","Human"));
		if(R==null)
			throw new SimException("Unknown race '"+str(spec,"race","")+"'.");
		M.baseCharStats().setMyRace(R);
		M.basePhyStats().setLevel(level);
		M.setName(str(spec,"name","the target").trim().length()==0?"the target":str(spec,"name","the target").trim());
		M.basePhyStats().setAbility(CMProps.getMobHPBase());
		recover(M);
		M.bringToLife(arena,true);
		CMLib.threads().deleteTick(M,Tickable.TICKID_MOB);
		CMLib.leveler().fillOutMOB(M,level);
		M.setWimpHitPoint(0);
		align(M,spec);
		teachTarget(M,spec);
		recover(M);
		if(str(spec,"kind","generic").equals("observed"))
		{
			final MiniJSON.JSONObject stats=sub(spec,"stats");
			if(stats!=null)
			{
				for(final int code : CharStats.CODES.BASECODES())
				{
					if(has(stats,CharStats.CODES.NAME(code)))
					{
						final int want=num(stats,CharStats.CODES.NAME(code),10);
						M.baseCharStats().setStat(code,M.baseCharStats().getStat(code)+(want-M.charStats().getStat(code)));
					}
				}
			}
			final MiniJSON.JSONObject saves=sub(spec,"saves");
			if(saves!=null)
			{
				for(final int code : CharStats.CODES.SAVING_THROWS())
				{
					if(has(saves,CharStats.CODES.NAME(code)))
					{
						final int want=num(saves,CharStats.CODES.NAME(code),0);
						M.baseCharStats().setStat(code,M.baseCharStats().getStat(code)+(want-M.charStats().getSave(code)));
					}
				}
			}
			recover(M);
			// two passes, since stats feed the armor and attack formulas
			for(int pass=0;pass<2;pass++)
			{
				if(has(spec,"defence"))
				{
					final int now=-CMLib.combat().adjustedArmor(M);
					M.basePhyStats().setArmor(M.basePhyStats().armor()-(num(spec,"defence",now)-now));
				}
				if(has(spec,"prowess"))
				{
					final int now=CMLib.combat().adjustedAttackBonus(M,null)-PROWESS_OFFSET;
					M.basePhyStats().setAttackAdjustment(M.basePhyStats().attackAdjustment()+(num(spec,"prowess",now)-now));
				}
				if(has(spec,"damage"))
				{
					final int now=M.phyStats().damage();
					M.basePhyStats().setDamage(Math.max(0,M.basePhyStats().damage()+(num(spec,"damage",now)-now)));
				}
				if(has(spec,"hp"))
				{
					final int now=M.maxState().getHitPoints();
					M.baseState().setHitPoints(Math.max(1,M.baseState().getHitPoints()+(num(spec,"hp",now)-now)));
				}
				recover(M);
			}
		}
		for(final Object o : list(spec,"effects"))
		{
			final Ability A=CMClass.getAbility(o.toString().trim());
			if(A==null)
				throw new SimException("Unknown ability '"+o+"' in the target's effects.");
			M.addNonUninvokableEffect(A);
		}
		recover(M);
		M.resetToMaxState();
		return M;
	}

	/**
	 * Describes a target the way the UI previews it.
	 * @param M the target mob
	 * @return its sheet, stats and non-zero saves
	 */
	public static MiniJSON.JSONObject describeTarget(final MOB M)
	{
		final MiniJSON.JSONObject o=obj();
		o.put("name",M.Name());
		o.put("race",M.charStats().getMyRace().name());
		o.put("sheet",sheet(M));
		final MiniJSON.JSONObject stats=obj();
		for(final int code : CharStats.CODES.BASECODES())
			stats.put(CharStats.CODES.NAME(code),Integer.valueOf(M.charStats().getStat(code)));
		o.put("stats",stats);
		final MiniJSON.JSONObject saves=obj();
		for(final int code : CharStats.CODES.SAVING_THROWS())
		{
			if(M.charStats().getSave(code)!=0)
				saves.put(CharStats.CODES.NAME(code),Integer.valueOf(M.charStats().getSave(code)));
		}
		o.put("saves",saves);
		final List<Object> fx=new ArrayList<Object>();
		for(final Enumeration<Ability> a=M.effects();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if(A!=null)
				fx.add(A.ID());
		}
		o.put("effects",arr(fx));
		final List<Object> skills=new ArrayList<Object>();
		for(final Enumeration<Ability> a=M.allAbilities();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if(A!=null)
				skills.add(A.ID());
		}
		o.put("abilities",arr(skills));
		return o;
	}

	/* ------------------------------------------------------------------ */
	/* reference lists for the UI                                           */
	/* ------------------------------------------------------------------ */

	/**
	 * The pick-lists the UI needs: races, classes, abilities, expertises,
	 * stats, saves and wear locations.
	 * @return the lists as json
	 */
	public MiniJSON.JSONObject meta()
	{
		final MiniJSON.JSONObject o=obj();
		o.put("version",CMProps.getVar(CMProps.Str.MUDVER));

		final List<Object> races=new ArrayList<Object>();
		for(final Enumeration<Race> r=CMClass.races();r.hasMoreElements();)
		{
			final Race R=r.nextElement();
			final MiniJSON.JSONObject x=obj();
			x.put("id",R.ID());
			x.put("name",R.name());
			x.put("playable",Boolean.valueOf(CMLib.login().isAvailableRace(R)));
			races.add(x);
		}
		o.put("races",arr(races));

		final List<Object> classes=new ArrayList<Object>();
		for(final Enumeration<CharClass> c=CMClass.charClasses();c.hasMoreElements();)
		{
			final CharClass C=c.nextElement();
			final MiniJSON.JSONObject x=obj();
			x.put("id",C.ID());
			x.put("name",C.name());
			x.put("base",C.baseClass());
			x.put("playable",Boolean.valueOf(CMLib.login().isAvailableCharClass(C)));
			classes.add(x);
		}
		o.put("classes",arr(classes));

		final List<Object> abilities=new ArrayList<Object>();
		for(final Enumeration<Ability> a=CMClass.abilities();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			final int type=A.classificationCode()&Ability.ALL_ACODES;
			if(type==Ability.ACODE_PROPERTY)
				continue;
			final MiniJSON.JSONObject x=obj();
			x.put("id",A.ID());
			x.put("name",A.name());
			x.put("type",Ability.ACODE.DESCS.get(type));
			abilities.add(x);
		}
		o.put("abilities",arr(abilities));

		final List<Object> props=new ArrayList<Object>();
		for(final Enumeration<Ability> a=CMClass.abilities();a.hasMoreElements();)
		{
			final Ability A=a.nextElement();
			if((A.classificationCode()&Ability.ALL_ACODES)!=Ability.ACODE_PROPERTY)
				continue;
			final MiniJSON.JSONObject x=obj();
			x.put("id",A.ID());
			x.put("name",A.name());
			props.add(x);
		}
		o.put("properties",arr(props));
		o.put("weaponClasses",arr(Arrays.asList((Object[])Weapon.CLASS_DESCS)));
		o.put("damageTypes",arr(Arrays.asList((Object[])Weapon.TYPE_DESCS)));
		o.put("materials",arr(Arrays.asList((Object[])RawMaterial.CODES.NAMES())));

		final List<Object> exps=new ArrayList<Object>();
		for(final Enumeration<ExpertiseLibrary.ExpertiseDefinition> e=CMLib.expertises().definitions();e.hasMoreElements();)
		{
			final ExpertiseLibrary.ExpertiseDefinition D=e.nextElement();
			final MiniJSON.JSONObject x=obj();
			x.put("id",D.ID());
			x.put("name",D.name());
			exps.add(x);
		}
		o.put("expertises",arr(exps));

		final List<Object> stats=new ArrayList<Object>();
		for(final int code : CharStats.CODES.BASECODES())
			stats.add(CharStats.CODES.NAME(code));
		o.put("stats",arr(stats));
		final List<Object> saves=new ArrayList<Object>();
		for(final int code : CharStats.CODES.SAVING_THROWS())
			saves.add(CharStats.CODES.NAME(code));
		o.put("saves",arr(saves));
		final List<Object> slots=new ArrayList<Object>();
		for(final long c : Wearable.CODES.ALL())
		{
			if(c!=Wearable.IN_INVENTORY)
				slots.add(Wearable.CODES.NAME(c));
		}
		o.put("slots",arr(slots));
		return o;
	}
}
