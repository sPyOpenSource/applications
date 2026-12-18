package jx.disass;

import jCPU.iCPU;

public class x86 implements iCPU {
    static String[] sreg_mod01_rm32   = {"DS", "DS", "DS", "DS", "??", "SS", "DS", "DS"};
    static String[] sreg_mod10_rm32   = {"DS", "DS", "DS", "DS", "??", "SS", "DS", "DS"};
    static String[] sreg_mod00_base32 = {"DS", "DS", "DS", "DS", "SS", "DS", "DS", "DS"};
    static String[] sreg_mod01_base32 = {"DS", "DS", "DS", "DS", "SS", "SS", "DS", "DS"};
    static String[] sreg_mod10_base32 = {"DS", "DS", "DS", "DS", "SS", "SS", "DS", "DS"};
    static String[] sreg_mod00_rm16   = {"DS", "SS", "SS", "DS", "DS", "DS", "DS"};
    static String[] sreg_mod01_rm16   = {"DS", "DS", "SS", "SS", "DS", "DS", "DS", "DS"};
    static String[] sreg_mod10_rm16   = {"DS", "DS", "SS", "SS", "DS", "DS", "SS", "DS"};
    static String[] segment_name      = {"ES", "CS", "SS", "DS", "FS", "GS", "??", "??"};
    static String[] general_8bit_reg_name  = { "AL",  "CL",  "DL",  "BL",  "AH",  "CH",  "DH",  "BH"};
    static String[] general_16bit_reg_name = { "AX",  "CX",  "DX",  "BX",  "SP",  "BP",  "SI",  "DI"};
    static String[] general_32bit_reg_name = {"EAX", "ECX", "EDX", "EBX", "ESP", "EBP", "ESI", "EDI"};
    static String[] base_name16  = { "BX",  "BX",  "BP",  "BP",  "??",  "??",  "BP",  "BX"};
    static String[] index_name16 = { "SI",  "DI",  "SI",  "DI",  "SI",  "DI",  "??",  "??"};
    static String[] index_name32 = {"EAX", "ECX", "EDX", "EBX", "???", "EBP", "ESI", "EDI"};

    static final int BX_SEGMENT_REG       = 10;
    static final int BX_GENERAL_8BIT_REG  = 11;
    static final int BX_GENERAL_16BIT_REG = 12;
    static final int BX_GENERAL_32BIT_REG = 13;
    static final int BX_NO_REG_TYPE       = 14;
    
    public static final int EAX = 0;
    public static final int ECX = 1;
    public static final int EDX = 2;
    public static final int EBX = 3;
    public static final int ESP = 4;
    public static final int EBP = 5;
    public static final int ESI = 6;
    public static final int EDI = 7;
    private Disassembler dis;
    
    public x86(){
    }
    
    /* Longest x86 instruction, so the decoder never reads past its buffer. */
    private static final int MAX_INSN_BYTES = 15;

    /* A decoder over the bytes at pc. */
    private Disassembler decoderAt(int pc){
        dis = new Disassembler(new byte[MAX_INSN_BYTES]);
        for(int i = 0; i < MAX_INSN_BYTES; i++){
            dis.code[i] = (byte)code(pc + i);
        }
        return dis;
    }

    /**
     * The decoder does not implement every opcode: those raise an Error
     * (Debug.throwError).  Such a byte is shown as "db XX" with length 1, so
     * the GUI panels that call this from the event thread keep working.
     */
    @Override
    public String getDecodeAt(int pc){
        String text;
        try {
            text = decoderAt(pc).disasmInstr();
        } catch (Throwable t) {
            text = String.format("db %02X", code(pc) & 0xFF);
        }
        return "     " + Disassembler.toHexInt(code(pc)) + text;
    }

    @Override
    public int getLengthAt(int pc){
        try {
            Disassembler d = decoderAt(pc);
            d.disasmInstr();
            return d.codePosition > 0 ? d.codePosition : 1;
        } catch (Throwable t) {
            return 1;
        }
    }

    @Override
    public int step() throws Exception {
        throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
    }

    @Override
    public void go(int i) throws Exception {
        throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
    }
}
