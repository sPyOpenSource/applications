package jx.verifier.wcet;

import java.util.ArrayList;
import java.util.Enumeration;

//holds a List of all Parent edges of an edge
public class CFGParentList {
    private ArrayList list = new ArrayList();
    public boolean addParentEdge(CFGEdge newEdge) {
	for (Object o : list) {
	    if (o == newEdge) 
		return false;
	}
	list.add(newEdge);
	return true;
    }
    public void markWithIf(int ifAddr) {
	for (Object o : list) {
	    ((CFGEdge)o).markWithIf(ifAddr);
	}
    }
}
