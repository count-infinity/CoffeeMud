package simclock;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.charset.StandardCharsets;
import java.security.ProtectionDomain;

import jdk.internal.org.objectweb.asm.ClassReader;
import jdk.internal.org.objectweb.asm.ClassVisitor;
import jdk.internal.org.objectweb.asm.ClassWriter;
import jdk.internal.org.objectweb.asm.MethodVisitor;
import jdk.internal.org.objectweb.asm.Opcodes;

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
 * A Java agent that points CoffeeMud's clock reads at SimClock.
 *
 * As each class loads, every call to System.currentTimeMillis(),
 * System.nanoTime() or Thread.sleep(long) in it becomes a call to the
 * SimClock method of the same name and signature.  Nothing else in the class changes, so the stack and
 * frames stay valid and no recomputation is needed.
 *
 * Only CoffeeMud's own classes are rewritten.  The application package is
 * left alone: the simulator measures its own run times there, and the server
 * entry points have no reason to see simulated time.
 *
 * It uses the copy of ASM bundled inside the JDK, so sim.sh compiles and
 * runs it with java.base's jdk.internal.org.objectweb.asm package exported.
 *
 * @author Count Infinity
 */
public final class SimClockAgent implements ClassFileTransformer
{
	private static final String	CLOCK		= "simclock/SimClock";
	private static final byte[]	MILLIS		= "currentTimeMillis".getBytes(StandardCharsets.US_ASCII);
	private static final byte[]	NANOS		= "nanoTime".getBytes(StandardCharsets.US_ASCII);
	private static final byte[]	SLEEP		= "sleep".getBytes(StandardCharsets.US_ASCII);

	public static void premain(final String args, final Instrumentation inst)
	{
		inst.addTransformer(new SimClockAgent());
	}

	static boolean wanted(final String name)
	{
		return (name!=null)
			&&name.startsWith("com/planet_ink/")
			&&(!name.startsWith("com/planet_ink/coffee_mud/application/"));
	}

	static boolean contains(final byte[] hay, final byte[] needle)
	{
		outer:
		for(int i=0;i<=hay.length-needle.length;i++)
		{
			for(int j=0;j<needle.length;j++)
			{
				if(hay[i+j]!=needle[j])
					continue outer;
			}
			return true;
		}
		return false;
	}

	@Override
	public byte[] transform(final ClassLoader loader, final String className, final Class<?> classBeingRedefined,
							final ProtectionDomain domain, final byte[] bytes)
	{
		if((!wanted(className))||(bytes==null))
			return null;
		if((!contains(bytes,MILLIS))&&(!contains(bytes,NANOS))&&(!contains(bytes,SLEEP)))
			return null;
		try
		{
			final ClassReader reader=new ClassReader(bytes);
			final ClassWriter writer=new ClassWriter(reader,0);
			final boolean[] changed=new boolean[1];
			reader.accept(new ClassVisitor(Opcodes.ASM8,writer)
			{
				@Override
				public MethodVisitor visitMethod(final int access, final String name, final String desc, final String sig, final String[] ex)
				{
					return new MethodVisitor(Opcodes.ASM8,super.visitMethod(access,name,desc,sig,ex))
					{
						@Override
						public void visitMethodInsn(final int op, final String owner, final String mname, final String mdesc, final boolean itf)
						{
							if((op==Opcodes.INVOKESTATIC)
							&&((owner.equals("java/lang/System")
								&&mdesc.equals("()J")
								&&(mname.equals("currentTimeMillis")||mname.equals("nanoTime")))
							||(owner.equals("java/lang/Thread")
								&&mdesc.equals("(J)V")
								&&mname.equals("sleep"))))
							{
								changed[0]=true;
								super.visitMethodInsn(op,CLOCK,mname,mdesc,false);
							}
							else
								super.visitMethodInsn(op,owner,mname,mdesc,itf);
						}
					};
				}
			},0);
			if(!changed[0])
				return null;
			SimClock.countRewrite();
			return writer.toByteArray();
		}
		catch(final Throwable t)
		{
			System.err.println("SimClockAgent: left "+className+" unchanged: "+t);
			return null;
		}
	}
}
