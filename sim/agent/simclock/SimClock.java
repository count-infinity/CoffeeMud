package simclock;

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
 * The combat simulator's clock.
 *
 * SimClockAgent rewrites every System.currentTimeMillis() and
 * System.nanoTime() call in CoffeeMud's classes to call the methods here
 * instead.  Nothing changes until a simulation run starts the clock: from
 * then on, the thread that started it sees simulated time, while every other
 * thread keeps real time.
 *
 * Simulated time behaves the way time does on a live server: it jumps when
 * the simulation moves to the next round, and between jumps it runs at real
 * speed.  So code inside a round sees time pass exactly as it would in the
 * game (a loop that waits on the clock waits for real), and each jump
 * starts the next round at exactly the time the simulation asked for, so
 * the few real milliseconds a round takes never add up.
 *
 * @author Count Infinity
 */
public final class SimClock
{
	private static volatile Thread	owner		= null;
	/** the simulated time at the last jump */
	private static long				base		= 0;
	/** the real time, in nanoseconds, at the last jump */
	private static long				since		= 0;
	private static volatile int		rewritten	= 0;

	private SimClock()
	{
	}

	/**
	 * Stands in for System.currentTimeMillis().
	 * @return simulated time on the simulating thread, real time elsewhere
	 */
	public static long currentTimeMillis()
	{
		if((owner!=null)&&(Thread.currentThread()==owner))
			return base+((System.nanoTime()-since)/1000000L);
		return System.currentTimeMillis();
	}

	/**
	 * Stands in for System.nanoTime().
	 * @return simulated time in nanoseconds on the simulating thread, real time elsewhere
	 */
	public static long nanoTime()
	{
		if((owner!=null)&&(Thread.currentThread()==owner))
			return (base*1000000L)+(System.nanoTime()-since);
		return System.nanoTime();
	}

	/**
	 * Stands in for Thread.sleep(long).  On the simulating thread the pause
	 * isn't waited out: simulated time moves on by it instead, until the next
	 * jump.  (Monster Summoning pauses a millisecond for every kind of mob it
	 * looks at, which is hours over a few thousand fights.)
	 * @param millis how long to pause
	 * @throws InterruptedException as Thread.sleep does
	 */
	public static void sleep(final long millis) throws InterruptedException
	{
		if((owner!=null)&&(Thread.currentThread()==owner))
			since-=millis*1000000L;
		else
			Thread.sleep(millis);
	}

	/**
	 * Starts simulated time for the calling thread.
	 * @param millis the time to start at
	 */
	public static void start(final long millis)
	{
		set(millis);
		owner=Thread.currentThread();
	}

	/**
	 * Jumps simulated time to the given moment.
	 * @param millis the new time
	 */
	public static void set(final long millis)
	{
		base=millis;
		since=System.nanoTime();
	}

	/**
	 * Jumps simulated time forward from the last jump, ignoring the real time
	 * spent since then, so that rounds are exactly as long as asked.
	 * @param millis how far
	 */
	public static void advance(final long millis)
	{
		set(base+millis);
	}

	/**
	 * Returns every thread to real time.
	 */
	public static void stop()
	{
		owner=null;
	}

	/**
	 * @return how many classes the agent rewrote to use this clock
	 */
	public static int rewrittenClasses()
	{
		return rewritten;
	}

	static void countRewrite()
	{
		rewritten++;
	}
}
