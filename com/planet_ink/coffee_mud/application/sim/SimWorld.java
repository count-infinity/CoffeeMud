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
		lobby=makeRoom("SimArea#lobby");
		arena=makeRoom("SimArea#arena");
	}

	protected Room makeRoom(final String roomID)
	{
		final Room R=CMClass.getLocale("StoneRoom");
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

	protected String admit(final MOB mob, final String source, final List<String> warnings)
	{
		mob.bringToLife(lobby,true);
		CMLib.threads().deleteTick(mob,Tickable.TICKID_MOB);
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
			f.put("text",A.text());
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
		return o;
	}

	/* ------------------------------------------------------------------ */
	/* editing                                                              */
	/* ------------------------------------------------------------------ */

	protected Item itemAt(final MOB mob, final MiniJSON.JSONObject op) throws SimException
	{
		final int i=num(op,"i",-1);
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
			mob.addNonUninvokableEffect(A);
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
				final Item already=mob.fetchFirstWornItem(code);
				if((already!=null)&&(already!=I))
					already.unWear();
				I.unWear();
				I.wearAt(code);
			}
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
