package jCPU.arm;

/**
 * Read-only disassembler for 32-bit ARM instructions, for the GUI's code panel.
 * It only formats text: unlike nl.lxtreme.arm.CPU's decoders it never touches
 * registers, flags or memory. It covers the common instruction classes; anything
 * else is shown as {@code .word}.
 */
public final class ArmDisassembler {
	private ArmDisassembler() {}

	private static final String[] COND = {"eq", "ne", "cs", "cc", "mi", "pl", "vs", "vc",
		"hi", "ls", "ge", "lt", "gt", "le", "", "nv"};
	private static final String[] DP = {"and", "eor", "sub", "rsb", "add", "adc", "sbc", "rsc",
		"tst", "teq", "cmp", "cmn", "orr", "mov", "bic", "mvn"};
	private static final String[] SHIFT = {"lsl", "lsr", "asr", "ror"};
	private static final String[] LDM_MODE = {"da", "ia", "db", "ib"};

	static String reg(int r) {
		switch (r) {
			case 13: return "sp";
			case 14: return "lr";
			case 15: return "pc";
			default: return "r" + r;
		}
	}

	/** Disassembles {@code w}, the instruction at {@code addr} (used for branch targets). */
	public static String disassemble(int w, int addr) {
		int cond = (w >>> 28) & 15;
		String c = COND[cond];
		int rn = (w >> 16) & 15, rd = (w >> 12) & 15, rs = (w >> 8) & 15, rm = w & 15;

		if (cond == 15) {
			if ((w & 0x0E000000) == 0x0A000000) {   // blx imm
				int off = ((w << 8) >> 6) | (((w >> 24) & 1) << 1);
				return String.format("blx 0x%08x", addr + 8 + off);
			}
			return word(w);
		}
		// branches
		if ((w & 0x0E000000) == 0x0A000000) {
			int off = (w << 8) >> 6;
			return String.format("b%s%s 0x%08x", (w & 0x01000000) != 0 ? "l" : "", c, addr + 8 + off);
		}
		if ((w & 0x0FFFFFFF) == 0x0160006E) return "eret" + c;
		if ((w & 0x0FFFFFF0) == 0x012FFF10) return "bx" + c + " " + reg(rm);
		if ((w & 0x0FFFFFF0) == 0x012FFF30) return "blx" + c + " " + reg(rm);
		if ((w & 0x0F000000) == 0x0F000000) return String.format("svc%s 0x%x", c, w & 0xFFFFFF);
		// multiplies
		if ((w & 0x0FC000F0) == 0x00000090) {
			boolean acc = (w & 0x00200000) != 0;
			String s = (w & 0x00100000) != 0 ? "s" : "";
			return acc ? String.format("mla%s%s %s, %s, %s, %s", c, s, reg(rn), reg(rm), reg(rs), reg(rd))
			           : String.format("mul%s%s %s, %s, %s", c, s, reg(rn), reg(rm), reg(rs));
		}
		if ((w & 0x0F8000F0) == 0x00800090) {
			String[] names = {"umull", "umlal", "smull", "smlal"};
			return String.format("%s%s%s %s, %s, %s, %s", names[(w >> 21) & 3], c,
					(w & 0x00100000) != 0 ? "s" : "", reg(rd), reg(rn), reg(rm), reg(rs));
		}
		// psr transfers
		if ((w & 0x0FBF0FFF) == 0x010F0000) return String.format("mrs%s %s, %s", c, reg(rd), (w & 0x00400000) != 0 ? "spsr" : "cpsr");
		if ((w & 0x0DB0F000) == 0x0120F000) {
			String psr = ((w & 0x00400000) != 0 ? "spsr_" : "cpsr_") + fields((w >> 16) & 15);
			return (w & 0x02000000) != 0 ? String.format("msr%s %s, #0x%x", c, psr, rotImm(w))
			                             : String.format("msr%s %s, %s", c, psr, reg(rm));
		}
		// movw / movt
		if ((w & 0x0FB00000) == 0x03000000) {
			int imm = ((w >> 4) & 0xF000) | (w & 0xFFF);
			return String.format("%s%s %s, #0x%x", (w & 0x00400000) != 0 ? "movt" : "movw", c, reg(rd), imm);
		}
		// halfword / signed transfers
		if ((w & 0x0E000090) == 0x00000090 && (w & 0x60) != 0) {
			String[] op = (w & 0x00100000) != 0 ? new String[] {"", "ldrh", "ldrsb", "ldrsh"}
			                                    : new String[] {"", "strh", "ldrd", "strd"};
			String off = (w & 0x00400000) != 0 ? String.format("#%s0x%x", (w & 0x00800000) != 0 ? "" : "-", ((w >> 4) & 0xF0) | rm)
			                                   : ((w & 0x00800000) != 0 ? "" : "-") + reg(rm);
			return op[(w >> 5) & 3] + c + " " + reg(rd) + ", " + address(w, rn, off);
		}
		// data processing
		if ((w & 0x0C000000) == 0x00000000) {
			int op = (w >> 21) & 15;
			boolean s = (w & 0x00100000) != 0;
			String op2 = (w & 0x02000000) != 0 ? String.format("#0x%x", rotImm(w)) : shifted(w);
			if (op >= 8 && op <= 11) return DP[op] + c + " " + reg(rn) + ", " + op2;
			String name = DP[op] + c + (s ? "s" : "");
			if (op == 13 || op == 15) return name + " " + reg(rd) + ", " + op2;
			return name + " " + reg(rd) + ", " + reg(rn) + ", " + op2;
		}
		// single transfers
		if ((w & 0x0C000000) == 0x04000000 && !((w & 0x02000010) == 0x02000010)) {
			String name = ((w & 0x00100000) != 0 ? "ldr" : "str") + c + ((w & 0x00400000) != 0 ? "b" : "");
			String sign = (w & 0x00800000) != 0 ? "" : "-";
			String off = (w & 0x02000000) == 0 ? String.format("#%s0x%x", sign, w & 0xFFF) : sign + shifted(w);
			if (rn == 15 && (w & 0x03200000) == 0x01000000) {   // pc-relative literal
				int target = addr + 8 + ((w & 0x00800000) != 0 ? (w & 0xFFF) : -(w & 0xFFF));
				return String.format("%s %s, [pc, %s] ; 0x%08x", name, reg(rd), off, target);
			}
			return name + " " + reg(rd) + ", " + address(w, rn, off);
		}
		// block transfers
		if ((w & 0x0E000000) == 0x08000000) {
			boolean load = (w & 0x00100000) != 0;
			String name = (load ? "ldm" : "stm") + c + LDM_MODE[(w >> 23) & 3];
			if (rn == 13 && (w & 0x00200000) != 0 && ((load && ((w >> 23) & 3) == 1) || (!load && ((w >> 23) & 3) == 2))) {
				name = (load ? "pop" : "push") + c;
				return name + " " + regList(w);
			}
			return name + " " + reg(rn) + ((w & 0x00200000) != 0 ? "!" : "") + ", " + regList(w)
					+ ((w & 0x00400000) != 0 ? "^" : "");
		}
		// coprocessor register transfers
		if ((w & 0x0F000010) == 0x0E000010) {
			return String.format("%s%s p%d, %d, %s, c%d, c%d, %d", (w & 0x00100000) != 0 ? "mrc" : "mcr", c,
					(w >> 8) & 15, (w >> 21) & 7, reg(rd), rn, rm, (w >> 5) & 7);
		}
		return word(w);
	}

	private static String word(int w) {
		return String.format(".word 0x%08x", w);
	}

	private static int rotImm(int w) {
		return Integer.rotateRight(w & 0xFF, ((w >> 8) & 15) * 2);
	}

	private static String shifted(int w) {
		String rm = reg(w & 15);
		int type = (w >> 5) & 3;
		if ((w & 0x10) != 0) return rm + ", " + SHIFT[type] + " " + reg((w >> 8) & 15);
		int amount = (w >> 7) & 31;
		if (amount == 0) {
			if (type == 0) return rm;
			if (type == 3) return rm + ", rrx";
			amount = 32;
		}
		return rm + ", " + SHIFT[type] + " #" + amount;
	}

	private static String address(int w, int rn, String off) {
		boolean pre = (w & 0x01000000) != 0, wb = (w & 0x00200000) != 0;
		return pre ? "[" + reg(rn) + ", " + off + "]" + (wb ? "!" : "") : "[" + reg(rn) + "], " + off;
	}

	private static String regList(int w) {
		StringBuilder s = new StringBuilder("{");
		for (int r = 0; r < 16; r++) {
			if ((w & (1 << r)) != 0) {
				if (s.length() > 1) s.append(", ");
				s.append(reg(r));
			}
		}
		return s.append('}').toString();
	}

	private static String fields(int mask) {
		StringBuilder s = new StringBuilder();
		if ((mask & 8) != 0) s.append('f');
		if ((mask & 4) != 0) s.append('s');
		if ((mask & 2) != 0) s.append('x');
		if ((mask & 1) != 0) s.append('c');
		return s.toString();
	}
}
