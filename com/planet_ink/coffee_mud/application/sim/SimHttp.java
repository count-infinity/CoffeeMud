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
import com.planet_ink.coffee_mud.application.sim.SimWorld.SimException;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;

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
 * The combat simulator's local web interface: a handful of JSON endpoints
 * and the static page that calls them.
 *
 * It listens on the loopback address only.  Every request is handled on one
 * thread that belongs to the MUD host's thread group, which both gives the
 * handlers the right CMLib singletons and keeps two requests from ever
 * touching the simulated world at the same time.
 *
 * @author Count Infinity
 */
public class SimHttp implements HttpHandler
{
	/** Directory, relative to the working directory, holding the page. */
	public static final String UI_DIR = "sim/ui";

	protected final SimWorld	world;
	protected final SimSampler	sampler;
	protected final SimFight	fighter;
	protected final SimForge	forge;
	protected final SimCensus	census;
	protected final SimScript	script;
	protected final SimParty	party;
	protected HttpServer		server	= null;
	protected boolean			lan		= false;
	protected final Set<String>	myNames	= new HashSet<String>();

	public SimHttp(final SimWorld world)
	{
		this.world=world;
		this.sampler=new SimSampler(world);
		this.fighter=new SimFight(world);
		this.forge=new SimForge(world,sampler,fighter);
		this.census=new SimCensus(world);
		this.party=new SimParty(world);
		this.script=new SimScript(world);
	}

	/**
	 * Starts listening.
	 * @param bind the address to listen on: loopback for this computer only,
	 *        0.0.0.0 for every network interface
	 * @param port the port to listen on
	 * @param group the MUD host's thread group
	 * @throws IOException if the port can't be bound
	 */
	public void start(final InetAddress bind, final int port, final ThreadGroup group) throws IOException
	{
		lan=!bind.isLoopbackAddress();
		myNames.add("localhost");
		try
		{
			final String name=InetAddress.getLocalHost().getHostName().toLowerCase();
			myNames.add(name);
			final int dot=name.indexOf('.');
			final String shortName=(dot>0)?name.substring(0,dot):name;
			myNames.add(shortName);
			myNames.add(shortName+".local");
			myNames.add(shortName+".lan");
		}
		catch(final IOException e)
		{
		}
		server=HttpServer.create(new InetSocketAddress(bind,port),16);
		server.setExecutor(Executors.newSingleThreadExecutor(new ThreadFactory()
		{
			@Override
			public Thread newThread(final Runnable r)
			{
				return new Thread(group,r,"SimHttp");
			}
		}));
		server.createContext("/",this);
		server.start();
	}

	/**
	 * Whether a request's Host header names this computer.  This is what stops
	 * a web page on some other site from reaching the sim through your
	 * browser by pointing its own domain name at this address (DNS
	 * rebinding).  On loopback only localhost names pass; on the network,
	 * plain IP addresses and this computer's own name do too.
	 * @param header the Host header
	 * @return true if the request may proceed
	 */
	protected boolean hostAllowed(final String header)
	{
		if(header==null)
			return false;
		String host=header.trim().toLowerCase();
		if(host.startsWith("["))
		{
			final int end=host.indexOf(']');
			if(end<0)
				return false;
			host=host.substring(1,end);
			return lan||host.equals("::1");
		}
		final int colon=host.lastIndexOf(':');
		if(colon>=0)
			host=host.substring(0,colon);
		if(host.equals("localhost")||host.startsWith("127."))
			return true;
		if(!lan)
			return false;
		if(host.matches("\\d{1,3}(\\.\\d{1,3}){3}"))
			return true;
		return myNames.contains(host);
	}

	protected static String readBody(final HttpExchange ex) throws IOException
	{
		final InputStream in=ex.getRequestBody();
		final ByteArrayOutputStream bout=new ByteArrayOutputStream();
		final byte[] buf=new byte[8192];
		int n;
		while((n=in.read(buf))>0)
		{
			bout.write(buf,0,n);
			if(bout.size()>(4*1024*1024))
				throw new IOException("Request too large.");
		}
		return new String(bout.toByteArray(),StandardCharsets.UTF_8);
	}

	protected static void send(final HttpExchange ex, final int status, final String contentType, final byte[] body) throws IOException
	{
		ex.getResponseHeaders().set("Content-Type",contentType);
		ex.getResponseHeaders().set("Cache-Control","no-store");
		ex.sendResponseHeaders(status,body.length);
		final OutputStream out=ex.getResponseBody();
		try
		{
			out.write(body);
		}
		finally
		{
			out.close();
		}
	}

	protected static void sendJson(final HttpExchange ex, final int status, final MiniJSON.JSONObject o) throws IOException
	{
		send(ex,status,"application/json; charset=utf-8",o.toString().getBytes(StandardCharsets.UTF_8));
	}

	protected static void sendError(final HttpExchange ex, final int status, final String msg) throws IOException
	{
		final MiniJSON.JSONObject o=SimWorld.obj();
		o.put("error",msg);
		sendJson(ex,status,o);
	}

	protected static Map<String,String> query(final HttpExchange ex)
	{
		final Map<String,String> q=new HashMap<String,String>();
		final String raw=ex.getRequestURI().getRawQuery();
		if(raw==null)
			return q;
		for(final String pair : raw.split("&"))
		{
			final int x=pair.indexOf('=');
			try
			{
				if(x>0)
					q.put(URLDecoder.decode(pair.substring(0,x),"UTF-8"),URLDecoder.decode(pair.substring(x+1),"UTF-8"));
			}
			catch(final Exception e)
			{
			}
		}
		return q;
	}

	protected void serveFile(final HttpExchange ex, final String path) throws IOException
	{
		String rel=path.equals("/")?"index.html":path.substring("/ui/".length());
		if((rel.indexOf("..")>=0)||(rel.indexOf('\\')>=0)||rel.startsWith("/"))
		{
			sendError(ex,404,"Not found.");
			return;
		}
		final File F=new File(UI_DIR,rel);
		if(!F.isFile())
		{
			sendError(ex,404,"Not found: "+rel);
			return;
		}
		String type="application/octet-stream";
		rel=rel.toLowerCase();
		if(rel.endsWith(".html"))
			type="text/html; charset=utf-8";
		else
		if(rel.endsWith(".js"))
			type="text/javascript; charset=utf-8";
		else
		if(rel.endsWith(".css"))
			type="text/css; charset=utf-8";
		else
		if(rel.endsWith(".svg"))
			type="image/svg+xml";
		send(ex,200,type,Files.readAllBytes(F.toPath()));
	}

	protected MiniJSON.JSONObject api(final String path, final Map<String,String> q, final MiniJSON.JSONObject body) throws SimException
	{
		final MiniJSON.JSONObject out=SimWorld.obj();
		if(path.equals("/api/meta"))
			return world.meta();
		if(path.equals("/api/files"))
		{
			out.put("files",world.listFiles());
			return out;
		}
		if(path.equals("/api/chars"))
		{
			out.put("chars",world.listChars());
			return out;
		}
		if(path.equals("/api/char"))
			return world.describe(q.containsKey("id")?q.get("id"):"");
		if(path.equals("/api/load"))
		{
			final List<String> ids=world.load(SimWorld.str(body,"path",""));
			out.put("ids",SimWorld.arr(ids));
			out.put("chars",world.listChars());
			return out;
		}
		if(path.equals("/api/new"))
		{
			out.put("id",world.create(body));
			out.put("chars",world.listChars());
			return out;
		}
		if(path.equals("/api/op"))
			return world.edit(SimWorld.str(body,"id",""),SimWorld.list(body,"ops"));
		if(path.equals("/api/save"))
		{
			out.put("path",world.save(SimWorld.str(body,"id",""),SimWorld.str(body,"name","")));
			out.put("files",world.listFiles());
			out.put("chars",world.listChars());
			return out;
		}
		if(path.equals("/api/close"))
		{
			world.close(SimWorld.str(body,"id",""));
			out.put("chars",world.listChars());
			return out;
		}
		if(path.equals("/api/target"))
		{
			final MiniJSON.JSONObject spec=(body==null)?SimWorld.obj():body;
			if(SimWorld.str(spec,"kind","generic").equals("character"))
			{
				final MOB M=world.getChar(SimWorld.str(spec,"id",""));
				SimWorld.recover(M);
				return SimWorld.describeTarget(M);
			}
			final MOB M=world.buildTarget(spec);
			try
			{
				return SimWorld.describeTarget(M);
			}
			finally
			{
				M.destroy();
			}
		}
		if(path.equals("/api/sample"))
			return sampler.run(body);
		if(path.equals("/api/fight"))
			return fighter.fight(body);
		if(path.equals("/api/forge"))
			return forge.meta();
		if(path.equals("/api/compare"))
			return forge.compare(body);
		if(path.equals("/api/census"))
			return census.data();
		if(path.equals("/api/party"))
			return party.party(body);
		if(path.equals("/api/script"))
			return script.run(body);
		if(path.equals("/api/remort"))
			return census.remortRewards();
		if(path.equals("/api/census/status"))
			return census.status();
		if(path.equals("/api/census/start"))
			return census.start((body==null)?SimWorld.obj():body);
		if(path.equals("/api/census/step"))
			return census.step((body==null)?SimWorld.obj():body);
		throw new SimException("No such endpoint: "+path);
	}

	@Override
	public void handle(final HttpExchange ex) throws IOException
	{
		try
		{
			if(!hostAllowed(ex.getRequestHeaders().getFirst("Host")))
			{
				sendError(ex,403,lan?"Use this computer's IP address or name to reach the sim.":"Local use only.");
				return;
			}
			final String path=ex.getRequestURI().getPath();
			final String method=ex.getRequestMethod();
			if(!path.startsWith("/api/"))
			{
				if(path.equals("/")||path.startsWith("/ui/"))
					serveFile(ex,path);
				else
					sendError(ex,404,"Not found.");
				return;
			}
			MiniJSON.JSONObject body=null;
			if(method.equalsIgnoreCase("POST"))
			{
				if(ex.getRequestHeaders().getFirst("X-Sim")==null)
				{
					sendError(ex,403,"Missing X-Sim header.");
					return;
				}
				final String text=readBody(ex);
				if(text.trim().length()>0)
					body=new MiniJSON().parseObject(text);
			}
			else
			if(!method.equalsIgnoreCase("GET"))
			{
				sendError(ex,405,"Use GET or POST.");
				return;
			}
			sendJson(ex,200,api(path,query(ex),body));
		}
		catch(final SimException e)
		{
			sendError(ex,400,e.getMessage());
		}
		catch(final MiniJSON.MJSONException e)
		{
			sendError(ex,400,"Bad JSON: "+e.getMessage());
		}
		catch(final Throwable t)
		{
			Log.errOut("SimHttp",t);
			try
			{
				sendError(ex,500,t.getClass().getSimpleName()+": "+t.getMessage());
			}
			catch(final IOException e)
			{
			}
		}
		finally
		{
			ex.close();
		}
	}
}
