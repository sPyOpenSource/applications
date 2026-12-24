package jx.verifier.wcet;

import jx.verifier.bytecode.*;
import java.util.ArrayList;
import java.util.Enumeration;

public class CFGNode {
    //Types
    public static final int NORMAL = 0;
    public static final int IF = 1;
    public static final int EXCEPTION = -1;

    public int type = 0;

    public OpenIfListElement[] openIf = new OpenIfListElement[2];

    private ByteCode bCode;
    protected ArrayList oEdges = new ArrayList(1); //Outgoing edges
    protected ArrayList iEdges = new ArrayList(1); //Incoming edges
    
    public ByteCode getBCode() {return bCode;}
    //address should never change after object creation! Else CFGNodeList searching does not work!
    public CFGNode(ByteCode bCode) {
	this.bCode = bCode;
    }

    public int getAddress() {
	if (bCode == null) return -1;
	return bCode.getAddress();
    }

    public String toString() {
	String ret = Integer.toHexString(bCode.getAddress()) + " oEdges: ";
	for (Object o : oEdges) {
	    ret += o.toString()
		+ "; ";
	}
	return ret;
    }

    public void registerOEdge(CFGEdge newEdge) {
	oEdges.add(newEdge);
    }
    public void registerIEdge(CFGEdge newEdge) {
	iEdges.add(newEdge);
    }

    //replace  outgoing edge with new edge
    public void replaceOEdge(CFGEdge oldEdge, CFGEdge newEdge) {
	oEdges.removeElement(oldEdge);
	oEdges.add(newEdge);
    }
    //replace outgoing edges with new edge
    public void replaceOEdges(CFGEdge oldEdge1, CFGEdge oldEdge2, CFGEdge newEdge) {
	oEdges.removeElement(oldEdge1);
	oEdges.removeElement(oldEdge2);
	oEdges.add(newEdge);
    }
    //replace oldEdge with newEdge; oldEdge MUST be in inEdges
    public void replaceIEdge(CFGEdge oldEdge, CFGEdge newEdge) {
	iEdges.removeElement(oldEdge);
	iEdges.add(newEdge);
    }
    //replace oldEdge with newEdge; oldEdge MUST be in inEdges
    public void replaceIEdges(CFGEdge oldEdge1, CFGEdge oldEdge2, CFGEdge newEdge) {
	iEdges.removeElement(oldEdge1);
	iEdges.removeElement(oldEdge2);
	iEdges.add(newEdge);
    }
    
    //mark the if represented by this node for evaluation
    public void markIf() {
	//FEHLER debug
	//System.out.println(this + "MARKED!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!!");
	if (bCode.getTargets().length != 2) {
	    throw new Error("Internal Error: markIf called on node that is not an if!\n\t"+this);
	}
	((WCETState)bCode.beforeState).necessary = true;
	//FEHLER debug
	//System.out.println(bCode.toString() + " MARKED!");
    }
}
