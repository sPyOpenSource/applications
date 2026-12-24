package jx.verifier.wcet;

import jx.verifier.bytecode.*;
import java.util.ArrayList;
import java.util.Enumeration;

public class BasicBlockList {
    private ArrayList list = new ArrayList();
    
    //get BB that starts at bytecode "start"
    public BasicBlock getBBlock(ByteCode start) {
	for (Object o : list) {
	    BasicBlock act = (BasicBlock) o;
	    if (act.getBegin() == start) return act;
	}
	return new BasicBlock(start);
    }
}
