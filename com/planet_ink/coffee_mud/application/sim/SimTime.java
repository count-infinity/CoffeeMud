package com.planet_ink.coffee_mud.application.sim;

import java.lang.reflect.Method;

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
 * The simulator's handle on the simulated clock.
 *
 * The clock itself (simclock.SimClock) lives in the Java agent that sim.sh
 * builds from sim/agent and loads with -javaagent.  That agent is not part of
 * the CoffeeMud build, so it is reached by reflection here.  Without it,
 * available() is false and every method does nothing, and the simulator
 * falls back to moving cooldown timestamps by hand.
 *
 * While the clock runs, only the thread that started it sees simulated time,
 * and the simulator's own classes (this package) always see real time, so
 * run-time limits and timings stay honest.
 *
 * @author Count Infinity
 */
public final class SimTime
{
	private static Method	start		= null;
	private static Method	set			= null;
	private static Method	advance		= null;
	private static Method	stop		= null;
	private static Method	rewritten	= null;

	static
	{
		try
		{
			final Class<?> c=Class.forName("simclock.SimClock");
			start=c.getMethod("start",long.class);
			set=c.getMethod("set",long.class);
			advance=c.getMethod("advance",long.class);
			stop=c.getMethod("stop");
			rewritten=c.getMethod("rewrittenClasses");
		}
		catch(final Throwable t)
		{
			start=null;
		}
	}

	private SimTime()
	{
	}

	private static void call(final Method m, final Object... args)
	{
		if((m==null)||(start==null))
			return;
		try
		{
			m.invoke(null,args);
		}
		catch(final Exception e)
		{
		}
	}

	/**
	 * @return how many CoffeeMud classes read the simulated clock, or 0 without the agent
	 */
	public static int rewrittenClasses()
	{
		if((start==null)||(rewritten==null))
			return 0;
		try
		{
			return ((Integer)rewritten.invoke(null)).intValue();
		}
		catch(final Exception e)
		{
			return 0;
		}
	}

	/**
	 * @return true if the agent is loaded and has rewritten the engine's classes
	 */
	public static boolean available()
	{
		return rewrittenClasses()>0;
	}

	/**
	 * Starts simulated time for the calling thread.
	 * @param millis the time to start at
	 */
	public static void start(final long millis)
	{
		call(start,Long.valueOf(millis));
	}

	/**
	 * Sets simulated time.
	 * @param millis the new time
	 */
	public static void set(final long millis)
	{
		call(set,Long.valueOf(millis));
	}

	/**
	 * Moves simulated time forward.
	 * @param millis how far
	 */
	public static void advance(final long millis)
	{
		call(advance,Long.valueOf(millis));
	}

	/**
	 * Returns every thread to real time.
	 */
	public static void stop()
	{
		call(stop);
	}
}
