package jCPU.RiscV;

/**
 * RV32C: expands a 16-bit compressed instruction into the 32-bit RV32I
 * instruction it stands for, so the CPU can execute it on its normal paths.
 * The caller must still advance the PC by 2 and use pc + 2 as the link
 * address for C.JAL / C.JALR.
 *
 * <p>Floating-point forms (C.FLW, C.FSW, C.FLD, C.FSD, C.FLWSP, ...) are not
 * part of the ESP32-C3 (RV32IMC) and expand to {@link #ILLEGAL}, as do the
 * reserved encodings and the all-zero halfword.
 */
public final class Rvc {
    private Rvc() {}

    /** Returned for an illegal or unsupported compressed instruction. */
    public static final int ILLEGAL = 0;

    private static final int OP_IMM = 0x13, LOAD = 0x03, STORE = 0x23, OP = 0x33,
            LUI = 0x37, BRANCH = 0x63, JALR = 0x67, JAL = 0x6F;
    private static final int EBREAK = 0x00100073;

    /** True if the low two bits mark a 16-bit instruction. */
    public static boolean isCompressed(int halfword) {
        return (halfword & 3) != 3;
    }

    public static int expand(int c) {
        c &= 0xFFFF;
        int funct3 = (c >> 13) & 7;
        int rdFull = (c >> 7) & 0x1F;          // rd / rs1 in CI, CR forms
        int rs2Full = (c >> 2) & 0x1F;         // rs2 in CR, CSS forms
        int rdP = 8 + ((c >> 2) & 7);          // rd' / rs2' (bits 4:2)
        int rs1P = 8 + ((c >> 7) & 7);         // rs1' / rd' (bits 9:7)
        int imm6 = sext(((c >> 7) & 0x20) | ((c >> 2) & 0x1F), 6);

        switch (c & 3) {
        case 0: // quadrant 0
            switch (funct3) {
            case 0: { // C.ADDI4SPN
                int nzuimm = ((c >> 7) & 0x30) | ((c >> 1) & 0x3C0) | ((c >> 4) & 0x4) | ((c >> 2) & 0x8);
                return nzuimm == 0 ? ILLEGAL : iType(nzuimm, 2, 0, rdP, OP_IMM);
            }
            case 2: // C.LW
                return iType(lwOffset(c), rs1P, 2, rdP, LOAD);
            case 6: // C.SW
                return sType(lwOffset(c), rdP, rs1P, 2);
            default: // C.FLD, C.FLW, C.FSD, C.FSW, reserved
                return ILLEGAL;
            }

        case 1: // quadrant 1
            switch (funct3) {
            case 0: // C.ADDI (C.NOP when rd = 0)
                return iType(imm6, rdFull, 0, rdFull, OP_IMM);
            case 1: // C.JAL
                return jType(cjOffset(c), 1);
            case 2: // C.LI
                return iType(imm6, 0, 0, rdFull, OP_IMM);
            case 3:
                if (rdFull == 2) { // C.ADDI16SP
                    int nzimm = sext(((c >> 3) & 0x200) | ((c >> 2) & 0x10) | ((c << 1) & 0x40)
                            | ((c << 4) & 0x180) | ((c << 3) & 0x20), 10);
                    return nzimm == 0 ? ILLEGAL : iType(nzimm, 2, 0, 2, OP_IMM);
                }
                // C.LUI
                return imm6 == 0 ? ILLEGAL : ((imm6 << 12) | (rdFull << 7) | LUI);
            case 4: {
                int funct2 = (c >> 10) & 3;
                int shamt = ((c >> 7) & 0x20) | ((c >> 2) & 0x1F);
                switch (funct2) {
                case 0: // C.SRLI
                    return shamt >= 32 ? ILLEGAL : iType(shamt, rs1P, 5, rs1P, OP_IMM);
                case 1: // C.SRAI
                    return shamt >= 32 ? ILLEGAL : iType(0x400 | shamt, rs1P, 5, rs1P, OP_IMM);
                case 2: // C.ANDI
                    return iType(imm6, rs1P, 7, rs1P, OP_IMM);
                default:
                    if ((c & 0x1000) != 0) {
                        return ILLEGAL; // C.SUBW / C.ADDW are RV64 only
                    }
                    switch ((c >> 5) & 3) {
                    case 0: return rType(0x20, rdP, rs1P, 0, rs1P); // C.SUB
                    case 1: return rType(0, rdP, rs1P, 4, rs1P);    // C.XOR
                    case 2: return rType(0, rdP, rs1P, 6, rs1P);    // C.OR
                    default: return rType(0, rdP, rs1P, 7, rs1P);   // C.AND
                    }
                }
            }
            case 5: // C.J
                return jType(cjOffset(c), 0);
            case 6: // C.BEQZ
                return bType(cbOffset(c), 0, rs1P, 0);
            default: // C.BNEZ
                return bType(cbOffset(c), 0, rs1P, 1);
            }

        case 2: // quadrant 2
            switch (funct3) {
            case 0: { // C.SLLI
                int shamt = ((c >> 7) & 0x20) | ((c >> 2) & 0x1F);
                return shamt >= 32 ? ILLEGAL : iType(shamt, rdFull, 1, rdFull, OP_IMM);
            }
            case 2: { // C.LWSP
                int off = ((c >> 7) & 0x20) | ((c >> 2) & 0x1C) | ((c << 4) & 0xC0);
                return rdFull == 0 ? ILLEGAL : iType(off, 2, 2, rdFull, LOAD);
            }
            case 4:
                if ((c & 0x1000) == 0) {
                    if (rs2Full == 0) { // C.JR
                        return rdFull == 0 ? ILLEGAL : iType(0, rdFull, 0, 0, JALR);
                    }
                    return rType(0, rs2Full, 0, 0, rdFull); // C.MV
                }
                if (rs2Full == 0) {
                    if (rdFull == 0) {
                        return EBREAK; // C.EBREAK
                    }
                    return iType(0, rdFull, 0, 1, JALR); // C.JALR
                }
                return rType(0, rs2Full, rdFull, 0, rdFull); // C.ADD
            case 6: { // C.SWSP
                int off = ((c >> 7) & 0x3C) | ((c >> 1) & 0xC0);
                return sType(off, rs2Full, 2, 2);
            }
            default: // C.FLDSP, C.FLWSP, C.FSDSP, C.FSWSP
                return ILLEGAL;
            }

        default:
            return ILLEGAL; // not a compressed instruction
        }
    }

    private static int lwOffset(int c) {
        return ((c >> 7) & 0x38) | ((c >> 4) & 0x4) | ((c << 1) & 0x40);
    }

    private static int cjOffset(int c) {
        return sext(((c >> 1) & 0x800) | ((c >> 7) & 0x10) | ((c >> 1) & 0x300) | ((c << 2) & 0x400)
                | ((c >> 1) & 0x40) | ((c << 1) & 0x80) | ((c >> 2) & 0xE) | ((c << 3) & 0x20), 12);
    }

    private static int cbOffset(int c) {
        return sext(((c >> 4) & 0x100) | ((c >> 7) & 0x18) | ((c << 1) & 0xC0)
                | ((c >> 2) & 0x6) | ((c << 3) & 0x20), 9);
    }

    private static int sext(int value, int bits) {
        int shift = 32 - bits;
        return (value << shift) >> shift;
    }

    private static int iType(int imm, int rs1, int funct3, int rd, int opcode) {
        return ((imm & 0xFFF) << 20) | (rs1 << 15) | (funct3 << 12) | (rd << 7) | opcode;
    }

    private static int sType(int imm, int rs2, int rs1, int funct3) {
        return (((imm >> 5) & 0x7F) << 25) | (rs2 << 20) | (rs1 << 15) | (funct3 << 12)
                | ((imm & 0x1F) << 7) | STORE;
    }

    private static int rType(int funct7, int rs2, int rs1, int funct3, int rd) {
        return (funct7 << 25) | (rs2 << 20) | (rs1 << 15) | (funct3 << 12) | (rd << 7) | OP;
    }

    private static int bType(int imm, int rs2, int rs1, int funct3) {
        return (((imm >> 12) & 1) << 31) | (((imm >> 5) & 0x3F) << 25) | (rs2 << 20) | (rs1 << 15)
                | (funct3 << 12) | (((imm >> 1) & 0xF) << 8) | (((imm >> 11) & 1) << 7) | BRANCH;
    }

    private static int jType(int imm, int rd) {
        return (((imm >> 20) & 1) << 31) | (((imm >> 1) & 0x3FF) << 21) | (((imm >> 11) & 1) << 20)
                | (((imm >> 12) & 0xFF) << 12) | (rd << 7) | JAL;
    }
}
