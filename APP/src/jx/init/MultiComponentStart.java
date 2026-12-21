package jx.init;

import jx.zero.*;
import jx.zero.debug.*;

import java.io.*;
import java.util.Vector;
import jx.bootrc.ComponentSpec;
import jx.bootrc.NameNotFoundException;

public class MultiComponentStart {
    public static class StartInfo {
	public VMMethod method;
	public String name;
	public Object [] args;
    }

    static class MyOutputStream extends java.io.OutputStream {	
        @Override
	public void write(int b) throws IOException {
	    Debug.out.print("" + (char)b);
        }
    }
    
    public static void init (final Naming naming, String []args, Object[] objectArgs) throws Exception {
	DebugOutputStream out = new DebugOutputStream((DebugChannel) naming.lookup("DebugChannel0"));
	Debug.out = new DebugPrintStream(out);
	//System.setOut(new java.io.PrintStream(out));
	//System.setErr(System.out);
        
	final CPUManager cpuManager = (CPUManager) naming.lookup("CPUManager");
	final ComponentManager componentManager = (ComponentManager) naming.lookup("ComponentManager");

	ComponentSpec[] componentSpec = (ComponentSpec[]) objectArgs[0];
	Vector start = new Vector();

        for (ComponentSpec component : componentSpec) {
            String initLib = null;
            String startClass = null;
            try {
                initLib = component.getString("InitLib");
                startClass = component.getString("StartClass");
            } catch(NameNotFoundException e) {
                Debug.out.println("Component missing InitLib or StartClass, skipping.");
                continue;
            }
            // optional parameters
            String[] argv = new String[]{};
            String schedulerClass = null;
            try {
                argv = component.getStringArray("Args");
            } catch(NameNotFoundException e) {}
            StartInfo info = new StartInfo();
            info.name = startClass;
            info.args = new Object[]{argv};
            int componentID = componentManager.load(initLib);
            try {
                String[] cname = component.getStringArray("InheritThread");
                for (String name : cname) {
                    componentManager.setInheritThread(name);
                }
            } catch(NameNotFoundException e) {}
            // Run the static initializers of the component's library (and the
            // libraries it needs) now: compiled code runs a class's <clinit>
            // only from its own constructors and static methods, so a static
            // field read from another class (Color.black) would find null.
            try {
                cpuManager.executeClassConstructors(componentID);
            } catch (Throwable e) {
                Debug.out.println("Class initialization of " + initLib + " failed: " + e);
            }
            VMClass cl = cpuManager.getClass(startClass);
            if (cl == null) {
                throw new Error("Class " + startClass + " not found.");
            }
            final VMMethod[] methods = cl.getMethods();
            String name = "main";
            String signature = "([Ljava/lang/String;)V";
            for (VMMethod method : methods) {
                //Debug.out.println("M: "+methods[i].getName() + ", S: "+ methods[k].getSignature());
                if (name.equals(method.getName()) && signature.equals(method.getSignature())) {
                    info.method = method;
                    break;
                }
            }
            if (info.method == null) throw new Error("Method " + name + signature + " not found in class " + startClass);
            start.addElement(info);
        }

	for(int i = 0; i < start.size(); i++) {
	    final StartInfo info = (StartInfo)start.elementAt(i);
	    cpuManager.start(cpuManager.createCPUState(new ThreadEntry() {
                @Override
                public void run() {
                    //Debug.out.println("START : " + info.name);
                    cpuManager.setThreadName(info.name);
                    info.method.invoke(null, info.args);
                }
            }));
	}
    }
}
