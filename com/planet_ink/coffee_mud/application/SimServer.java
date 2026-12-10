package com.planet_ink.coffee_mud.application;
import com.planet_ink.coffee_mud.core.interfaces.*;
import com.planet_ink.coffee_mud.core.*;
import com.planet_ink.coffee_mud.core.collections.*;
import com.planet_ink.coffee_mud.application.sim.SimHttp;
import com.planet_ink.coffee_mud.application.sim.SimWorld;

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
 * Entry point for the combat simulator.
 *
 * Boots the real engine with no map (the same trick RebuildRefDocs uses),
 * then serves a local web page for loading characters and sampling single
 * combat actions against a frozen context.  It takes the same arguments as
 * MUD, plus SIMPORT=n for the page's port.  Use sim.sh to launch it, which
 * also points the engine at a private database and turns off the network
 * services a real MUD would start.
 *
 * @author Count Infinity
 */
public class SimServer
{
	protected static final int	DEFAULT_PORT		= 8765;
	protected static final long	BOOT_TIMEOUT_MILLIS	= 5L * 60L * 1000L;

	public static void main(final String[] args) throws Exception
	{
		int port=DEFAULT_PORT;
		for(final String arg : args)
		{
			if(arg.toUpperCase().startsWith("SIMPORT=")&&CMath.isInteger(arg.substring(8)))
				port=CMath.s_int(arg.substring(8));
		}
		MUD.skipMapLoads=true;
		final ThreadGroup group=new ThreadGroup(MudHost.MAIN_HOST+"-SIM");
		final Thread boot=new Thread(group,new Runnable()
		{
			@Override
			public void run()
			{
				MUD.main(args);
			}
		},"SimBoot");
		boot.setDaemon(true);
		boot.start();
		final long bootStart=System.currentTimeMillis();
		while((CMProps.instance(MudHost.MAIN_HOST)==null)
		||(!CMProps.instance(MudHost.MAIN_HOST)._isState(CMProps.HostState.RUNNING)))
		{
			if(((System.currentTimeMillis()-bootStart)>BOOT_TIMEOUT_MILLIS)||(!boot.isAlive()))
			{
				System.err.println("The engine did not start. See the log for the reason.");
				System.exit(2);
			}
			Thread.sleep(100);
		}
		final SimWorld world=new SimWorld();
		final Throwable[] failure=new Throwable[1];
		final Thread init=new Thread(group,new Runnable()
		{
			@Override
			public void run()
			{
				try
				{
					world.init();
				}
				catch(final Throwable t)
				{
					failure[0]=t;
				}
			}
		},"SimInit");
		init.start();
		init.join();
		if(failure[0]!=null)
		{
			failure[0].printStackTrace();
			System.exit(3);
		}
		try
		{
			new SimHttp(world).start(port,group);
		}
		catch(final java.io.IOException e)
		{
			System.err.println("Can't listen on port "+port+" ("+e.getMessage()+"). Is the sim already running? Try: sh sim.sh "+(port+1));
			Runtime.getRuntime().halt(4);
		}
		// The sim has nothing worth an orderly MUD shutdown -- no players, no map --
		// and that shutdown can take minutes, so Ctrl-C just stops.
		Runtime.getRuntime().addShutdownHook(new Thread(group,new Runnable()
		{
			@Override
			public void run()
			{
				Runtime.getRuntime().halt(0);
			}
		},"SimStop"));
		System.out.println();
		System.out.println("Combat sim ready in "+((System.currentTimeMillis()-bootStart)/1000)+"s: http://127.0.0.1:"+port+"/");
		System.out.println("Press Ctrl-C to stop.");
	}
}
