package jx.verifier.typecheck;

import jx.verifier.VerifyException;
import java.util.ArrayList;
import java.util.Enumeration;
import jx.classfile.ClassData;
import jx.classstore.ClassFinder;

public class TCInterfaceTypes extends TCTypes {
    private ArrayList interfaces = new ArrayList(1); //vector of all interfaces that are implemented
    public ArrayList getInterfaces() {return interfaces;}
    
    private static ClassFinder classFinder = null;
    public static void setClassFinder(ClassFinder classFinder) {
	TCInterfaceTypes.classFinder = classFinder;
    }
    
    private TCInterfaceTypes(ArrayList interfaces) {
	super(INTERFACE_REF);
	this.interfaces=interfaces;
    }
    
    public TCInterfaceTypes(String intName) {
	super(INTERFACE_REF);
	if (intName.charAt(0)=='[') {
	    throw new Error("Internal Error: Trying to create a TCInterfaceTypes object for an array!\nType: " + intName);
	}
	interfaces = getSuperInterfaces(intName);
	interfaces.add(intName);
    }
    public TCInterfaceTypes(String[] intNames) {
	super(INTERFACE_REF);
        for (String intName : intNames) {
            addUnique(interfaces, intName);
            addUnique(interfaces, getSuperInterfaces(intName));
        }
    }
    /** adds element to target (ArrayList of Strings), if target does not already contain that string.
     */
    private void addUnique(ArrayList target, String element) {
	for (Object o : target) {
	    if (((String)o).equals(element))
		return; // element found --> dont add again
	}
	target.add(element);
    }
    /** adds each element of source to target, if not already contained (both ArrayLists of String)
     */
    private void addUnique(ArrayList target, ArrayList source) {
	for (Object o : source)
	    addUnique(target, (String)o);
    }

    @Override
    public String toString() {
	StringBuilder ret = new StringBuilder("");
	for (Object o : interfaces) {
	    ret.append(o.toString()).append("*");
	}
	return ret.toString();
    }

    /* FOUND.consistentWith(EXPECTED) */
    public void consistentWith(TCInterfaceTypes other) throws VerifyException {
	//expected oInt, found this --> this must implement all interfaces that oInt implements!
    OUTER_FOR: 
	for (Object o : other.getInterfaces()) {
		String actOI = (String) o;
		for (Object t : interfaces) {
			String actTI = (String) t;
			if (actOI.equals(actTI)){
				continue OUTER_FOR;
			}
		}
		//if this point is reached, no appropriate interface was fount in this --> error
		throw  new VerifyException("  Inconsistent Types: Found " + 
					   this + 
					   ", Expected " + 
					       other);
	}
    }

    // useless for normal Types. Necessary for Object Types
    public TCInterfaceTypes merge(TCInterfaceTypes other) throws VerifyException {
	    ArrayList result = new ArrayList(2);
	    //merge into result
	    //add all interfaces to result that are int both interfaces
	    for (Object t : interfaces) {
		String actTInt = (String) t;
		for (Object o : other.getInterfaces()) {
		    if (actTInt.equals((String)o)) {
			result.add(actTInt);
			break;
		    }
		}
	    }

	    return new TCInterfaceTypes(result);

    }
	
    //get all interfaces and superinterfaces 
    public ArrayList getSuperInterfaces(String iFace) {
	ArrayList ret = new ArrayList(2);
	ClassData cData = classFinder.findClass(iFace);
	String[] ints = cData.getInterfaceNames();
        for (String inf : ints) {
            ret.add(inf);
            for (Object o : getSuperInterfaces(inf)) {
                ret.add(o);
            }
        }
	return ret;
	
    }
    @Override
    public boolean equals(TCTypes other) {
	if (other == null) {
            return interfaces.isEmpty();
	} else 	return other instanceof TCInterfaceTypes;
    }
}
