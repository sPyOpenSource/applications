package jx.verifier.checkInstruction;

import java.util.ArrayList;
import jx.verifier.VerifyException;
import jx.verifier.bytecode.BCLinkList;
import jx.verifier.bytecode.ByteCode;
import jx.classfile.constantpool.ConstantPool;
import jx.classfile.MethodSource;
import jx.classfile.VerifyResult;

public class checkInstruction {

    //check if instructions in opCodes is used in method
    static public void  verifyMethod(MethodSource method, 
				     ConstantPool cPool,
				     int[] opCodes) throws VerifyException {

	if (opCodes.length == 0)
	    return;

	BCLinkList code = new BCLinkList(method, cPool);

	ArrayList result = new ArrayList(opCodes.length);

	for (int i = 0; i < opCodes.length; i++) {
	    for (ByteCode actBc = code.getFirst(); 
		 actBc != null; 
		 actBc = actBc.next) {
		if (actBc.getOpCode() == opCodes[i]){
		    result.add(opCodes[i]);
		}
	    }
	}
	method.setVerifyResult(new cInstrResult(opCodes ,result));

    }

    //check if method uses new instruction
    static public boolean usesNewInstruction(MethodSource method,
					     ConstantPool cPool) throws VerifyException{
	cInstrResult res = (cInstrResult)method.getVerifyResult(VerifyResult.CINSTR_RESULT);
	if (res == null || res.instructionUsed(ByteCode.NEW) == 0) {
	    int tmp[] = {ByteCode.NEW};
	    verifyMethod(method, cPool, tmp);
	    res = (cInstrResult)method.getVerifyResult(VerifyResult.CINSTR_RESULT);
	}
        return res.instructionUsed(ByteCode.NEW) == 1;
    }
    
}
