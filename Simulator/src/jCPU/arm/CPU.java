package jCPU.arm;

import j51.swing.VgaPeripheral;
import static jCPU.arm.Pi2.HIGH_VECTOR_BASE;
import static jCPU.arm.Pi2.HIGH_VECTOR_SIZE;
import static jCPU.arm.Pi2.PAGE_OFFSET;
import static jCPU.arm.Pi2.PAGE_OFFSET_3G;
import static jCPU.arm.Pi2.findRam;
import static jCPU.arm.Pi2.wireTimer;
import java.io.PrintStream;
import java.util.HashMap;
import java.util.TreeSet;

public final class CPU extends nl.lxtreme.arm.CPU implements ARMConstants {
	/*** CONSTANTS ***/
	/* processor modes; HYP is PL2, USER is PL0, all others are PL1 (B1-1139) */
	public static enum ProcessorMode {
		USER(16, 0, 0, false, true),
		SYSTEM(31, 0, 0, true, true),
		HYP(26, 1, 0, true, false), /* need Virtualization Extensions */
		FIQ(17, 2, 1, true, true),
		IRQ(18, 3, 2, true, true),
		SUPERVISOR(19, 4, 3, true, true),
		MONITOR(22, 5, 4, true, false), /* need Security Extensions */
		ABORT(23, 6, 5, true, true),
		UNDEFINED(27, 7, 6, true, true);
		private static final HashMap<Integer, ProcessorMode> modeMap = new HashMap<>();
		public final int modeRepresentation;
		public final int spIndex, spsrIndex, lrIndex;
		public final boolean privileged, supported;
		ProcessorMode(int modeRepresentation, int spIndex, int lrIndex, boolean privileged, boolean supported) {
			this.modeRepresentation = modeRepresentation;
			this.spIndex = spIndex;
			this.spsrIndex = spIndex - 1;
			this.lrIndex = lrIndex;
			this.privileged = privileged;
			this.supported = supported;
		}
		private static ProcessorMode getModeFromRepresentation(int rep) {
			return modeMap.get(rep);
		}
		static {
			for(ProcessorMode mode : ProcessorMode.values()) {
				modeMap.put(Integer.valueOf(mode.modeRepresentation), mode);
			}
		}
	}
	
	/*** REGISTERS ***/
	private int gpr[] = new int[13];
	private int gprFIQ[] = new int[5];
	private int sp[] = new int[8];
	private int lr[] = new int[7];
	private int cur_sp, cur_lr;
	private int pc;
	
	private final Debugger debugger;
	
	public int readGPR(int r) {
		if(mode == ProcessorMode.FIQ && r >= 8) return gprFIQ[r-8];
		else return gpr[r];
	}
	public void writeGPR(int r, int new_value) {
		if(mode == ProcessorMode.FIQ && r >= 8) gprFIQ[r-8] = new_value;
		else gpr[r] = new_value;
	}
	public int readSP() { return sp[mode.spIndex]; }
	public void writeSP(int new_value) { sp[mode.spIndex] = new_value; }
	public int readLR() { return lr[mode.lrIndex]; }
	public void writeLR(int new_value) { lr[mode.lrIndex] = new_value; }
	public int readPC() { return isThumb() ? pc + 2 : pc + 4; }
	public int readCurrentPC() { return pc; }
	public void interworkingBranch(int new_pc) {
		if((new_pc & 1) != 0) {
			/* THUMB jump */
			cpsr |= 1<<CPSR_BIT_T;
			pc = new_pc & ~1;
		} else {
			/* ARM jump */
			cpsr &= ~(1<<CPSR_BIT_T);
			pc = new_pc & ~3;
		}
	}
	public void branch(int new_pc) {
		if(isThumb()) pc = new_pc & ~1;
		else pc = new_pc & ~3;
	}
	public void loadPC(int new_pc) {
		interworkingBranch(new_pc);
	}
	public void writePC(int new_pc) {
		if(isThumb()) pc = new_pc & ~1;
		else interworkingBranch(new_pc);
	}
	public int readRegister(int r) {
            switch(r) {
		case 13: return readSP();
		case 14: return readLR();
		case 15: return readPC();
		default: return readGPR(r);
            }
	}
        @Override
        public int r(int r)
	{
		return readRegister(r);
	}
        @Override
        public int sp()
	{
		return readSP();
	}
        @Override
	public void sp(int value)
	{
		writeSP(value);
	}
        @Override
	public int pc()
	{
		return readPC() & ~3;
	}
        @Override
	public void pc(int value)
	{
		writePC(value);
	}
	public int readRegisterAlignPC(int r) {
            switch(r) {
		case 13: return readSP();
		case 14: return readLR();
		case 15: return readPC() & ~3;
		default: return readGPR(r);
            }
	}
	public void writeRegister(int r, int new_value) {
            switch(r) {
		case 13: writeSP(new_value); break;
		case 14: writeLR(new_value); break;
		case 15: writePC(new_value); break;
		default: writeGPR(r, new_value); break;
            }
	}
        @Override
        public void r(int r, int value)
	{
		writeRegister(r, value);
	}
	/*** CPSR/APSR ***/
	private int cpsr;
	private int spsr[] = new int[7];
	private ProcessorMode mode;
	public ProcessorMode getProcessorMode() { return mode; }
	/* does not sanity-check the operation! */
	private void setProcessorMode(ProcessorMode newMode) {
		cpsr = (cpsr & ~CPSR_MASK_M) | newMode.modeRepresentation;
		cur_sp = newMode.spIndex;
		cur_lr = newMode.lrIndex;
		mode = newMode;
	}
	private void setProcessorMode(int newModeRep) throws UndefinedException {
		ProcessorMode newMode = ProcessorMode.getModeFromRepresentation(newModeRep);
		if(newMode == null) throw new UndefinedException();
		setProcessorMode(newMode);
	}
	private void enterProcessorModeByException(ProcessorMode newMode) {
		if(newMode.spsrIndex >= 0)
			spsr[newMode.spsrIndex] = cpsr;
		setProcessorMode(newMode);
	}
	private void returnFromProcessorMode() {
		if(mode.spsrIndex >= 0) {
			ProcessorMode newMode = ProcessorMode.getModeFromRepresentation(spsr[mode.spsrIndex] & CPSR_MASK_M);
			assert(newMode != null);
			cpsr = spsr[mode.spsrIndex];
			cur_sp = newMode.spIndex;
			cur_lr = newMode.lrIndex;
			mode = newMode;
		}
	}
	public boolean conditionN() { return (cpsr & (1 << CPSR_BIT_N)) != 0; }
	public boolean conditionZ() { return (cpsr & (1 << CPSR_BIT_Z)) != 0; }
	public boolean conditionC() { return (cpsr & (1 << CPSR_BIT_C)) != 0; }
	public boolean conditionV() { return (cpsr & (1 << CPSR_BIT_V)) != 0; }
	public boolean conditionQ() { return (cpsr & (1 << CPSR_BIT_Q)) != 0; }
	public void setConditionN(boolean nu) { if(nu) cpsr |= (1 << CPSR_BIT_N); else cpsr &= ~(1 << CPSR_BIT_N); }
	public void setConditionZ(boolean nu) { if(nu) cpsr |= (1 << CPSR_BIT_Z); else cpsr &= ~(1 << CPSR_BIT_Z); }
	public void setConditionC(boolean nu) { if(nu) cpsr |= (1 << CPSR_BIT_C); else cpsr &= ~(1 << CPSR_BIT_C); }
	public void setConditionV(boolean nu) { if(nu) cpsr |= (1 << CPSR_BIT_V); else cpsr &= ~(1 << CPSR_BIT_V); }
	public void setConditionQ(boolean nu) { if(nu) cpsr |= (1 << CPSR_BIT_Q); else cpsr &= ~(1 << CPSR_BIT_Q); }
	public void setConditions(int cc) { cpsr = (cpsr & 0x0FFFFFFF) | (cc << 28); }
	public boolean isThumb() { return (cpsr & (1 << CPSR_BIT_T)) != 0; }
	public boolean isARM() { return (cpsr & (1 << CPSR_BIT_T)) == 0; }
	public boolean isLittleEndian() { return (cpsr & (1 << CPSR_BIT_E)) == 0; }
	public boolean isBigEndian() { return (cpsr & (1 << CPSR_BIT_E)) != 0; }
	public boolean isPrivileged() { return mode.privileged; }
	public boolean usingStrictAlignment() { return (cpsr & (1 << CPSR_BIT_A)) != 0; }
	public boolean areIRQsEnabled() { return (cpsr & (1 << CPSR_BIT_I)) != 0; }
	public boolean areFIQsEnabled() { return (cpsr & (1 << CPSR_BIT_F)) != 0; }
	public int getMode() { return cpsr & 31; }
	public void writeCPSR(int value) { cpsr = value; }
	public int readCPSR() { return cpsr; }
	private void instrWriteCurCPSR(int value, int mask, boolean isExceptionReturn) throws UndefinedException {
		/* (B1-1153) */
		int writeMask = 0;
		if((mask & 8) != 0) {
			/* N,Z,C,V,Q, and also IT<1:0>/J if exception return */
			if(isExceptionReturn) writeMask |= 0xFF;
			else writeMask |= 0xF8;
		}
		if((mask & 4) != 0) {
			/* GE<3:0> */
			writeMask |= 0x000F0000;
		}
		if((mask & 2) != 0) {
			/* E bit, also A mask if privileged, and IT<7:2> if exception return */
			if(isExceptionReturn) writeMask |= 0x0000FF00;
			else writeMask |= 0x00000300;
		}
		if((mask & 1) != 0) {
			/* I bit, F bit (unless NMFI), M bits, and also T if exception return */
			if(isExceptionReturn) writeMask |= 0x000000BF;
			else writeMask |= 0x0000009F;
			if((cp15.SCTLR&(1<<CP15.SCTLR_BIT_NMFI)) == 0) writeMask |= 0x00000040;
		}
		if(!isPrivileged()) writeMask &= APSR_WRITE_MASK;
		// System.out.printf("Value: %08X, mask:%1X = %08X\n", value, mask, writeMask);
		cpsr = (cpsr & ~writeMask) | (value & writeMask);
		if((writeMask & 31) == 31) setProcessorMode(value & 31);
	}
	private void instrWriteCurSPSR(int value, int mask) throws UndefinedException {
		/* (B1-1154) */
		if(mode.spsrIndex < 0) throw new UndefinedException();
		int writeMask = 0;
		if((mask & 8) != 0) {
			/* N,Z,C,V,Q, IT<1:0>,J */
			writeMask |= 0xFF;
		}
		if((mask & 4) != 0) {
			/* GE<3:0> */
			writeMask |= 0x000F0000;
		}
		if((mask & 2) != 0) {
			/* E,A,IT<7:2> */
			writeMask |= 0x0000FF00;
		}
		if((mask & 1) != 0) {
			/* I,F,T,M */
			writeMask |= 0x000000FF;
		}
		spsr[mode.spsrIndex] = (spsr[mode.spsrIndex] & ~writeMask) | (value & writeMask);
	}
	/*** MEMORY MODEL ***/
	private final PhysicalMemorySpace mem = new PhysicalMemorySpace();
        private final SparseRamRegion ram = new SparseRamRegion(0x40000000L);
        @Override
	public SparseRamRegion getMemorySpace() { return ram; }

	@Override
	public int getCodeSize() {
		return (int) getMemorySpace().getRegionSize();
	}

	@Override
	public int code(int i) {
		return getMemorySpace().backingReadByte(i) & 0xFF;
	}

	@Override
	public void code(int i, int code) {
		getMemorySpace().backingWriteByte(i, (byte) code);
	}

	@Override
	public int getLengthAt(int pc) {
		return 4;
	}

	@Override
	public String getDecodeAt(int pc) {
		// Read instruction bytes from the emulated RAM (getMemorySpace()) instead
		// of the empty nl.lxtreme.arm.CPU.code Memory, so the disassembly panel
		// shows the loaded code instead of printing "Ignoring read from invalid
		// address".  Reads from unwritten pages simply return 0.
		int b0 = getMemorySpace().backingReadByte(pc) & 0xFF;
		int b1 = getMemorySpace().backingReadByte(pc + 1) & 0xFF;
		int b2 = getMemorySpace().backingReadByte(pc + 2) & 0xFF;
		int b3 = getMemorySpace().backingReadByte(pc + 3) & 0xFF;
		// ARM code is little-endian, as the CPU fetches it
		int word = (b3<<24)|(b2<<16)|(b1<<8)|b0;
		// A read-only disassembler: the parent's decoders execute what they decode
		return String.format("     %08x   ", word) + ArmDisassembler.disassemble(word, pc);
	}
	private final VirtualMemorySpace vm;
	public VirtualMemorySpace getVirtualMemorySpace() { return vm; }
	public int instructionReadWord(int address, boolean privileged) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		return vm.readInt(address, inStrictAlignMode(), isBigEndian());
	}
	public void instructionWriteWord(int address, int value, boolean privileged) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		vm.writeInt(address,value, inStrictAlignMode(), isBigEndian());
	}
	public byte instructionReadByte(int address, boolean privileged) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		return (byte)vm.read(address);
	}
	public void instructionWriteByte(int address, byte value, boolean privileged) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		vm.write(address, value);
	}
	public short instructionReadHalfword(int address, boolean privileged) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		return vm.readShort(address, inStrictAlignMode(), isBigEndian());
	}
	public void instructionWriteHalfword(int address, short value, boolean privileged) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		vm.writeShort(address, value, inStrictAlignMode(), isBigEndian());
	}
	public int instructionReadWord(int address) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		return instructionReadWord(address, isPrivileged());
	}
	public void instructionWriteWord(int address, int value) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		instructionWriteWord(address, value, isPrivileged());
	}
	public byte instructionReadByte(int address) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		return instructionReadByte(address, isPrivileged());
	}
	public void instructionWriteByte(int address, byte value) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		instructionWriteByte(address, value, isPrivileged());
	}
	public short instructionReadHalfword(int address) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		return instructionReadHalfword(address, isPrivileged());
	}
	public void instructionWriteHalfword(int address, short value) throws BusErrorException, AlignmentException, EscapeRetryException, EscapeCompleteException {
		instructionWriteHalfword(address, value, isPrivileged());
	}
	/*** COPROCESSORS ***/
	private Coprocessor[] coprocessors = new Coprocessor[16];
	public void mapCoprocessor(int name, Coprocessor cop) {
		if(name >= 16 || name < 0) throw new ArrayIndexOutOfBoundsException(name);
		if(name >= 8) throw new ReservedCoprocessorNameException();
		coprocessors[name] = cop;
	}
	/*** INTERRUPT VECTORS ***/
	public int getInterruptVector(int interrupt) {
		/* B1-1165: SCTLR.V selects high vectors (0xFFFF0000). On ARMv7,
		 * VBAR gives the vector base address when V is clear. Linux programs
		 * VBAR with a physical address, which is always mapped in jCPU. */
		int offset = interrupt * 4;
		if((cp15.SCTLR & (1<<CP15.SCTLR_BIT_V)) != 0) return offset | 0xFFFF0000;
		if(cp15.VBAR != 0) return cp15.VBAR + offset;
		return offset;
	}
	/*** SYSTEM CONTROL REGISTERS ***/
	/* debug (C6), ThumbEE (A2-95), Jazelle (A2-97) */
	private static class CP14 extends Coprocessor {
		/* CP14 (debug, Jazelle, performance monitors) is not modelled.
		 * Linux reads/writes debug and PMU registers during early boot;
		 * ignoring them keeps the kernel alive. */
		CP14(CPU cpu) {}
		@Override
		public void executeInstruction(boolean unconditional, int iword) throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {}
		@Override
		public void reset() {}
	}
	CP14 cp14;
	CP15 cp15;
	public boolean inStrictAlignMode() { return (cp15.SCTLR & (1<<CP15.SCTLR_BIT_A)) != 0; }
	/*** INITIALIZATION ***/
	public CPU() { this(null, true); }
	public CPU(Debugger debugger) { this(debugger, true); }
	public CPU(boolean enableUart) { this(null, enableUart); }
	public CPU(Debugger debugger, boolean enableUart) {
		this.debugger = debugger;
		vm = new VirtualMemorySpace(mem, debugger, this);
		if(enableUart) {
			/* A Pi 2 kernel can reach the PL011 through several aliases: the
			 * ARM physical base, the VC bus alias used during early boot
			 * (0x20201000), and the kernel virtual addresses after the MMU
			 * configuration (2G/2G and 3G/1G PAGE_OFFSET). Register the same
			 * instance across the whole register page at each alias so the
			 * flag/control offsets are handled too. */
			UartPeripheral uart = new UartPeripheral();
			vm.registerPeripheral(Pi2MemoryMap.UART_BASE, Pi2MemoryMap.UART_SIZE, uart);
			vm.registerPeripheral(Pi2MemoryMap.UART_BUS_ALIAS_BASE, Pi2MemoryMap.UART_SIZE, uart);
			vm.registerPeripheral(Pi2MemoryMap.UART_VIRT_BASE_2G, Pi2MemoryMap.UART_SIZE, uart);
			vm.registerPeripheral(Pi2MemoryMap.UART_VIRT_BASE_3G, Pi2MemoryMap.UART_SIZE, uart);
			/* earlycon runs through the ARM fixmap before the real console. */
			vm.registerPeripheral(Pi2MemoryMap.UART_EARLYCON_FIXMAP_BASE, Pi2MemoryMap.UART_SIZE, uart);
		}
		vm.registerPeripheral(VgaPeripheral.VGA_BASE, new VgaPeripheral());
                mem.mapRegion(Pi2MemoryMap.RAM_BASE, new ByteArrayRegion(0x100000)); /* 1MB RAM at 0x0 */
		/* A real Pi 2 has 1 GiB of RAM (0x0–0x3FFFFFFF). Map it lazily so
		 * both large kernel images and runtime writes far beyond the image
		 * are handled. The 3G alias (0xC0000000) must cover kernel virtual
		 * addresses up to ~0xFF000000, so the region needs the full 1 GiB. */
                mem.unmapRegion(Pi2MemoryMap.RAM_BASE, findRam(mem));
		mem.mapRegion(Pi2MemoryMap.RAM_BASE, ram);
		mem.mapRegion(PAGE_OFFSET, ram);
		mem.mapRegion(PAGE_OFFSET_3G, ram);

		/* With SCTLR.V set, exceptions vector through 0xFFFF0000. That page
		 * must be backed or the abort handler cannot be reached. */
		mem.mapRegion(HIGH_VECTOR_BASE, new ByteArrayRegion(HIGH_VECTOR_SIZE));
                Pi2BootParams.install(this);

		wireTimer(this);
		coprocessors[10] = new FPU(this);
		coprocessors[11] = coprocessors[10];
		coprocessors[14] = cp14 = new CP14(this);
		coprocessors[15] = cp15 = new CP15(this);
	}
        
	/*** EXECUTION ***/
	private boolean haveReset = false;
	private int cycleBudget = 0;
	private long totalCycles = 0;
	private SystemTimer systemTimer = null;
        
	/**
	 * @return true if the cycle budget is fully spent, false if there are some unspent cycles left.
	 */
	public boolean budgetFullySpent() { return cycleBudget <= 0; }

	/**
	 * @return total number of instructions executed since CPU construction.
	 */
	public long getTotalCycles() { return totalCycles; }

	/**
	 * Wires a SystemTimer to this CPU so the timer is ticked on each instruction.
	 * @param t the SystemTimer, or null to unwire
	 */
	public void setSystemTimer(SystemTimer t) { this.systemTimer = t; }

	public void setWaitingForInterrupt(boolean waiting) {
		this.waitingForInterrupt = waiting;
	}

	/**
	 * Spends any cycles that still remain in the budget.
	 * @param soft If true, only zero the budget if there are unspent cycles. If false, also forgive debt.
	 */
	public void zeroBudget(boolean soft) {
		if(cycleBudget > 0 || !soft) cycleBudget = 0;
	}
        
	/* Set by stopSimulation() (the GUI's Pause); go() returns when it sees it. */
	private volatile boolean stopRequested;

	/** Asks a running {@link #go(int)} to return after the current instruction. */
	@Override
	public void stopSimulation() {
		stopRequested = true;
	}

	/**
	 * Runs until paused ({@link #stopSimulation()} or a thread interrupt), or for
	 * {@code limit} instructions when {@code limit} is positive.
	 */
	@Override
	public void go(int limit) throws Exception {
		stopRequested = false;
		for(long n = 0; limit <= 0 || n < limit; n++) {
			if(stopRequested || ((n & 0xFFF) == 0 && Thread.currentThread().isInterrupted())) return;
			try {
				execute();
			} catch(UndefinedException e) {
				if(exceptionDebugMode) throw e;
				generateUndefinedException();
			}
		}
	}
    
	/**
	 * Fetch and execute enough instructions to meet a given cycle budget. Will go slightly over budget, and compensate exactly for this on the next call.
	 * Throws an exception if exception debug mode is true.
	 * @param budget Number of cycles
	 * @return true if the budget was fully expended
	 */
	public boolean execute(int budget) throws BusErrorException, AlignmentException, UndefinedException {
		// TODO: Define new, user-facing exceptions subclassing RuntimeException.
		// Hack: allow self-tail-call without bursting the whole stack
		while(true) {
			cycleBudget += budget;
			int backupPC = pc;
			if(systemTimer != null) systemTimer.tickTo(totalCycles);
			if(waitingForInterrupt && (haveIRQ() || haveFIQ())) waitingForInterrupt = false;
			try {
				while(cycleBudget > 0 && !waitingForInterrupt) {
					backupPC = pc;
					execute();
					/* then settle and check the debt */
					cycleBudget -= mem.settleAccessBill();
				}
			} catch(BusErrorException | AlignmentException e) {
				if(exceptionDebugMode) throw e;
				generateDataAbortException();
				budget = 0;
				cycleBudget -= mem.settleAccessBill();
				continue;
			} catch(UndefinedException e) {
				if(exceptionDebugMode) throw e;
				generateUndefinedException();
				budget = 0;
				cycleBudget -= mem.settleAccessBill();
				continue;
			} catch(EscapeRetryException e) {
				pc = backupPC;
			}
			catch(EscapeCompleteException e) {}
			// don't hoard cycles in a low-power state
			cycleBudget -= mem.settleAccessBill();
			if(waitingForInterrupt && cycleBudget > 0 && systemTimer != null) {
				totalCycles += cycleBudget;
				systemTimer.tickTo(totalCycles);
				cycleBudget = 0;
			}
			if(waitingForInterrupt && cycleBudget > 0) cycleBudget = 0;
			return cycleBudget <= 0;
		}
	}
        
	/* Diagnostic helpers: fetch a full instruction word and log the first time
	 * execution enters each 1 MB region, which reveals the boot phase. */
	private static final java.util.Set<Integer> tracedRegions =
		java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static boolean kernelEntryTraced = false;
	private static boolean mmSwitchTraced = false;
	private int traceWord(int addr) {
		try { return vm.readInt(addr & ~3, false, false); }
		catch(Exception e) { return -1; }
	}
	private static void traceRegion(int pc) {
		int region = (pc >>> 20) & 0xFFF;
		if(tracedRegions.size() < 64 && tracedRegions.add(region)) {
			System.err.printf("[JCPU-REGION] first execution at 0x%08X%n", pc & 0xFFF00000);
		}
	}

	/* ---- Control-flow / halt diagnosis ---------------------------------
	 * A kernel can enter a terminal `b .` loop (panic/BUG) before it has
	 * initialised the console, so no UART output reveals why. Record the last
	 * real control-flow transfers and exceptions, then dump them with any
	 * strings referenced near the halt PC when a spin is detected. */
	private static final int BRANCH_TRACE_SIZE = 128;
	private final int[] branchFrom = new int[BRANCH_TRACE_SIZE];
	private final int[] branchTo = new int[BRANCH_TRACE_SIZE];
	private final int[] branchInstr = new int[BRANCH_TRACE_SIZE];
	private int branchHead = 0, branchCount = 0;
	private int lastProgressPc = -2;
	private boolean haltDumpDone = false;

	private void traceBranch(int from, int to, int iword) {
		if(from == to) return; // the spin's own self-branch carries no information
		/* Collapse consecutive identical transfers so a tight loop cannot fill
		 * the whole ring buffer and hide the call path that led into it. */
		if(branchCount > 0) {
			int last = (branchHead - 1 + BRANCH_TRACE_SIZE) % BRANCH_TRACE_SIZE;
			if(branchFrom[last] == from && branchTo[last] == to) return;
		}
		int i = branchHead;
		branchFrom[i] = from; branchTo[i] = to; branchInstr[i] = iword;
		branchHead = (branchHead + 1) % BRANCH_TRACE_SIZE;
		if(branchCount < BRANCH_TRACE_SIZE) branchCount++;
	}

	/** True for an ARM `b .` style self-branch (imm24 == -2), any condition. */
	static boolean isSelfBranch(int iword) {
		return (iword & 0x0E000000) == 0x0A000000   /* branch instruction */
			&& (iword & 0x00FFFFFF) == 0x00FFFFFE;  /* imm24 = -2 -> branch to self */
	}

	private static final int EXC_TRACE_SIZE = 32;
	private final String[] excTrace = new String[EXC_TRACE_SIZE];
	private int excHead = 0, excCount = 0;

	private void traceException(String kind, int vector, int lrValue) {
		excTrace[excHead] = String.format("%s vec=0x%04X lr=0x%08X pc=0x%08X cpsr=0x%08X cyc=%d",
				kind, vector, lrValue, pc, cpsr, totalCycles);
		excHead = (excHead + 1) % EXC_TRACE_SIZE;
		if(excCount < EXC_TRACE_SIZE) excCount++;
	}

	/** Raw word dump at an address — for when traceString sees a leading NUL. */
	private String traceHexWords(int addr, int count) {
		if(addr < 0x100) return "";
		StringBuilder s = new StringBuilder();
		for(int i = 0; i < count; i++) {
			int w = traceWord(addr + i * 4);
			s.append(String.format(" %08X", w));
		}
		return s.toString();
	}

	/** Scan a window around an address for the first printable ASCII run. */
	private String traceNearbyString(int addr, int span) {
		if(addr < 0x100) return "";
		int start = (addr - span) & ~3;
		for(int a = start; a <= addr + span; a += 4) {
			String str = traceString(a);
			if(str.length() >= 4) return String.format("@0x%08X \"%s\"", a, str);
		}
		return "";
	}

	/** Read a NUL-terminated ASCII string from guest memory (diagnostics only). */
	private String traceString(int addr) {
		/* 0xFFFFF000 is negative as a Java int, so an upper-bound check here
		 * would reject every positive RAM address. traceWord returns -1 for
		 * unmapped memory, which terminates the loop naturally. */
		if(addr < 0x100) return "";
		StringBuilder s = new StringBuilder();
		/* Use word reads (same path as instruction fetch) and split little-endian
		 * bytes; byte-wise reads through the MMIO dispatcher are unreliable here. */
		for(int off = 0; off < 200; off += 4) {
			int w = traceWord(addr + off);
			if(w == -1) break;
			for(int b = 0; b < 4; b++) {
				int ch = (w >>> (b * 8)) & 0xFF;
				if(ch == 0) return s.toString();
				s.append(ch >= 0x20 && ch < 0x7F ? (char)ch : '.');
			}
		}
		return s.toString();
	}

	/** Human-readable dump of the lead-up to a terminal spin (also used by tests). */
	String buildHaltDiagnosis(int haltPc) {
		StringBuilder s = new StringBuilder();
		s.append(String.format("[JCPU-HALT] pc=0x%08X ir=0x%08X cpsr=0x%08X lr=0x%08X cyc=%d%n",
				haltPc, traceWord(haltPc), cpsr, readRegister(14), totalCycles));
		s.append(String.format("[JCPU-HALT-REGS] r0=0x%08X r1=0x%08X r2=0x%08X r3=0x%08X r4=0x%08X r5=0x%08X r6=0x%08X r7=0x%08X%n",
				readRegister(0), readRegister(1), readRegister(2), readRegister(3),
				readRegister(4), readRegister(5), readRegister(6), readRegister(7)));
		StringBuilder code = new StringBuilder("[JCPU-HALT-CODE]");
		for(int i = -12; i <= 8; i++) {
			int a = (haltPc + i * 4) & ~3;
			code.append(String.format(" %08X:%08X", a, traceWord(a)));
		}
		s.append(code).append('\n');
		/* Dump registers that look like pointers with both a string interpretation
		 * and raw words — a leading NUL or a non-ASCII struct makes traceString
		 * return "" even when the address is valid kernel memory. */
		for(int r = 0; r <= 7; r++) {
			int v = readRegister(r);
			String str = traceString(v);
			String near = str.length() < 4 ? traceNearbyString(v, 64) : "";
			s.append(String.format("[JCPU-HALT-STR] r%d=0x%08X \"%s\"%s words:%s%n",
					r, v, str, near, traceHexWords(v, 8)));
		}
		appendMovLiteralStrings(s, haltPc);
		appendBlTargetCode(s, haltPc);
		/* Boot globals: __atags_pointer / __machine_arch_type and the DTB magic
		 * at the expected physical address. These pinpoint boot-parameter
		 * failures even when the kernel cannot print anything. */
		int atagsPtr = traceWord(0x80C69A3C);
		int machType = traceWord(0x80D04F5C);
		s.append(String.format("[JCPU-BOOT-GLOBALS] __atags_pointer=0x%08X __machine_arch_type=0x%08X dtbMagic@0x%08X=0x%08X dtbMagic@0x00000100=0x%08X%n",
				atagsPtr, machType, Pi2BootParams.DTB_ADDRESS, traceWord(Pi2BootParams.DTB_ADDRESS), traceWord(0x00000100)));
		s.append("[JCPU-HALT-BRANCHES] (last taken transfers, newest last)\n");
		int bstart = branchCount < BRANCH_TRACE_SIZE ? 0 : branchHead;
		for(int n = 0; n < branchCount; n++) {
			int i = (bstart + n) % BRANCH_TRACE_SIZE;
			s.append(String.format("  0x%08X -> 0x%08X (ir=0x%08X)%n", branchFrom[i], branchTo[i], branchInstr[i]));
		}
		s.append("[JCPU-HALT-EXCEPTIONS]\n");
		int estart = excCount < EXC_TRACE_SIZE ? 0 : excHead;
		for(int n = 0; n < excCount; n++) {
			s.append("  ").append(excTrace[(estart + n) % EXC_TRACE_SIZE]).append('\n');
		}
		return s.toString();
	}

	/* The instruction right before a `b .` is often a `bl` into the fatal
	 * handler (panic/BUG). Dump code at its target so the handler can be
	 * identified even when the strings it was passed are unreadable. */
	private void appendBlTargetCode(StringBuilder s, int haltPc) {
		for(int a = haltPc - 4; a >= haltPc - 32; a -= 4) {
			int w = traceWord(a);
			if((w & 0x0F000000) == 0x0B000000 || (w & 0xFE000000) == 0xFA000000) {
				/* ARM bl: imm24 sign-extended, target = PC+8+imm24*4.
				 * Thumb blx (0xFA/0xFB) is ignored here (ARM state only). */
				if((w & 0xFE000000) == 0xFA000000) continue;
				int imm24 = w & 0x00FFFFFF;
				if((imm24 & 0x00800000) != 0) imm24 |= 0xFF000000;
				int target = a + 8 + (imm24 << 2);
				StringBuilder code = new StringBuilder(String.format("[JCPU-HALT-BLTARGET] bl@0x%08X -> 0x%08X:", a, target));
				for(int i = 0; i < 12; i++) {
					code.append(String.format(" %08X", traceWord(target + i * 4)));
				}
				s.append(code).append('\n');
				return;
			}
		}
	}

	/* Reconstruct pointers built with movw/movt pairs around the halt and dump
	 * the strings they point at — kernels pass panic/format strings this way. */
	private void appendMovLiteralStrings(StringBuilder s, int haltPc) {
		int[] low = new int[16], high = new int[16];
		boolean[] seenW = new boolean[16], seenT = new boolean[16];
		for(int a = haltPc - 64; a <= haltPc + 64; a += 4) {
			int w = traceWord(a);
			int rd;
			if((w & 0x0FF00000) == 0x03000000) { /* movw imm16 */
				rd = (w >>> 12) & 0xF;
				low[rd] = ((w >>> 4) & 0xF000) | (w & 0xFFF);
				seenW[rd] = true;
			} else if((w & 0x0FF00000) == 0x03400000) { /* movt imm16 */
				rd = (w >>> 12) & 0xF;
				high[rd] = ((w >>> 4) & 0xF000) | (w & 0xFFF);
				seenT[rd] = true;
			} else continue;
			if(seenW[rd] && seenT[rd]) {
				int ptr = (high[rd] << 16) | low[rd];
				String str = traceString(ptr);
				String near = str.length() < 4 ? traceNearbyString(ptr, 64) : "";
				s.append(String.format("[JCPU-HALT-STR] movw/movt r%d=0x%08X \"%s\"%s words:%s%n",
						rd, ptr, str, near, traceHexWords(ptr, 8)));
			}
		}
	}

	/**
	 * Fetch and execute a single instruction
	 */
	public int execute() throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {
		if(!haveReset) throw new FatalException("execute() called without first calling reset()");
		totalCycles++;
		/* Diagnostics use a real 32-bit fetch; vm.read() returns only a byte. */
		if(totalCycles == 1) {
			System.err.printf("[JCPU-BOOT] pc=0x%08X cpsr=0x%08X r0=0x%08X r1=0x%08X r2=0x%08X ir=0x%08X dtbMagic=0x%08X%n",
					pc, cpsr, readRegister(0), readRegister(1), readRegister(2), traceWord(pc), traceWord(Pi2BootParams.DTB_ADDRESS));
			traceRegion(pc);
		}
		/* The zImage decompressor jumps back to r4 (0x8000) once inflation is
		 * done. Detect that handoff and log the boot registers it restored. */
		if(!kernelEntryTraced && totalCycles > 100000 && (pc & 0xFFFFF000) == 0x8000) {
			kernelEntryTraced = true;
			System.err.printf("[JCPU-KERNEL] decompressed kernel entry at cycle=%d pc=0x%08X r0=0x%08X r1=0x%08X r2=0x%08X dtbMagic=0x%08X%n",
					totalCycles, pc, readRegister(0), readRegister(1), readRegister(2), traceWord(Pi2BootParams.DTB_ADDRESS));
		}
		/* One-shot capture at __mmap_switched, where boot r0/r1/r2 are saved
		 * to processor_id / __machine_arch_type / __atags_pointer. */
		if(!mmSwitchTraced && pc == 0x80C002E0) {
			mmSwitchTraced = true;
			System.err.printf("[JCPU-MMSWITCH] cycle=%d pc=0x%08X r0=0x%08X r1=0x%08X r2=0x%08X dtbMagic=0x%08X%n",
					totalCycles, pc, readRegister(0), readRegister(1), readRegister(2), traceWord(Pi2BootParams.DTB_ADDRESS));
		}
		/* Progress diagnostic: shows whether the guest advances or spins. */
		if((totalCycles % 1000000) == 0) {
			traceRegion(pc);
			//System.err.printf("[JCPU-PROGRESS] cycles=%d pc=0x%08X cpsr=0x%08X mode=%s ir=0x%08X r0=0x%08X r1=0x%08X r2=0x%08X lr=0x%08X%n",
			//		totalCycles, pc, cpsr, mode, traceWord(pc), readRegister(0), readRegister(1), readRegister(2), readRegister(14));
			/* Dump the code window around PC so the stalled loop can be decoded. */
			StringBuilder code = new StringBuilder();
			for(int i = -2; i < 6; i++) {
				code.append(String.format(" %08X", traceWord((pc + i * 4) & ~3)));
			}
			//System.err.println("[JCPU-CODE] pc=0x" + String.format("%08X", pc) + ":" + code);
			/* A terminal spin is a stable PC executing a self-branch (`b .`).
			 * Requiring the self-branch avoids a false positive when a long loop
			 * (e.g. the decompressor) happens to be sampled at the same PC twice.
			 * Reset the one-shot flag if we moved on, so a later real halt is
			 * still diagnosed. */
			if(pc != lastProgressPc) haltDumpDone = false;
			if(!haltDumpDone && pc == lastProgressPc && isSelfBranch(traceWord(pc))) {
				haltDumpDone = true;
				System.err.print(buildHaltDiagnosis(pc));
			}
			lastProgressPc = pc;
		}
		if(systemTimer != null) systemTimer.tickTo(totalCycles);
		if((cpsr & (1 << CPSR_BIT_F)) == 0 && haveFIQ()) generateFIQException();
		if((cpsr & (1 << CPSR_BIT_I)) == 0 && haveIRQ()) generateIRQException();
		
		if(debugger != null) debugger.onInstruction(this, pc);
		
		if(isThumb()) parseThumb(pc);//throw new UndefinedException(); // Thumb not implemented
		else executeARM();
                return 1;
	}
	/* Fetch and execute a 32-bit ARM instruction */
	private void executeARM() throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {
		int iword;
		if((pc & 3) != 0) pc = pc & ~3;
		try { iword = vm.readInt(pc, true, false); }
		catch(BusErrorException e) {
			// TODO: ugh
			if(exceptionDebugMode) throw e;
			int faultPc = pc;
			generatePrefetchAbortException();
			try { iword = vm.readInt(pc, true, false); }
			catch(BusErrorException e2) {
				throw new FatalException(String.format(
						"Prefetch abort vector is on invalid address (faultPC=0x%08X vectorPC=0x%08X CPSR=0x%08X SCTLR=0x%08X VBAR=0x%08X)",
						faultPc, pc, cpsr, cp15.SCTLR, cp15.VBAR));
			}
		}
		// System.out.printf("\t%08X : %08X\n", pc, iword);
		pc += 4;
		int branchFromPc = pc;
		try { executeARM(iword); }
		/* if we experience an exception, restore as much state as possible to before the exception */
		catch(BusErrorException | AlignmentException e) { pc -= 4; throw e; }
		catch(UndefinedException e) {
			pc -= 4;
			if(e.getMessage() == null) {
				throw new UndefinedException(String.format(
						"Undefined ARM instruction 0x%08X at PC=0x%08X", iword, pc), e);
			}
			throw e;
		}
		/* A changed PC means a branch/call/exception-return was taken. Record it
		 * for the halt diagnosis; self-branches are filtered in traceBranch. */
		if(pc != branchFromPc) traceBranch(branchFromPc - 4, pc, iword);
	}
        
	/* used by executeDataProcessingOperation for operations that don't provide their own carry logic */
	private boolean shifterCarryOut;
        
	private int expandARMImmediate(int imm12) {
		int unrotated = imm12 & 255;
		return applyOpShift(unrotated, 3, 2*((imm12>>>8)&15));
	}
        
	private int applyOpShift(int value, int type, int amount) {
            if(amount == 0) {
                    shifterCarryOut = conditionC();
                    return value;
            }
            switch(type) {
		case 0: /* logical left */
			if(amount >= 33) shifterCarryOut = false;
			else shifterCarryOut = ((value >>> (32-amount)) & 1) != 0;
			if(amount >= 32) return 0;
			else return value << amount;
		case 1: /* logical right */
			if(amount >= 33) shifterCarryOut = false;
			else shifterCarryOut = ((value >>> amount-1) & 1) != 0;
			if(amount >= 32) return 0;
			else return value >>> amount;
		case 2: /* arithmetic right */
			if(amount > 32) {
				if(value < 0) { shifterCarryOut = true; return 0xFFFFFFFF; }
				else { shifterCarryOut = false; return 0; }
			}
			else if(amount == 32) shifterCarryOut = value < 0;
			else shifterCarryOut = ((value >> (amount-1)) & 1) != 0;
			return value >> amount;
		case 3: /* rotate right */
		{
			amount %= 32;
			int result = (value >>> amount) | (value << (32-amount));
			shifterCarryOut = (result & 0x80000000) != 0;
			return result;
		}
		default:
			throw new InternalError(); /* we technically shouldn't throw these */
            }
	}
        
	private int applyOpRRX(int value) {
		shifterCarryOut = (value & 1) != 0;
		if(conditionC())
			return (value >>> 1) | 0x80000000;
		else
			return (value >>> 1);
	}
        
	private int applyIRShift(int src, int type, int imm5) {
            /* A8-291 */
            switch(type) {
		case 0: /* logical left */
			/* optimize this particular case in a way the compiler probably won't
			 * the vast majority of instructions will use this case */
			if(imm5 == 0) { shifterCarryOut = false; return src; }
			else return applyOpShift(src, type, imm5);
		case 1: /* logical right */
		case 2: /* arithmetic right */
			if(imm5 == 0) return applyOpShift(src, type, 32);
			else return applyOpShift(src, type, imm5);
		case 3:
			if(imm5 == 0) return applyOpRRX(src);
			else return applyOpShift(src, type, imm5);
		default:
			throw new InternalError(); /* we technically shouldn't throw these */
            }
	}
        
	private int applyRRShift(int src, int type, int Rs) {
		return applyOpShift(src, type, readRegister(Rs) & 255);
	}
        
	private void executeDataProcessingOperation(int opcode, int n, int m, int Rd) throws UndefinedException {
            /* TODO: possibly speed this up by separating WriteFlags version out */
            /* TODO: ensure that all the data processing operation variants are correct */
            boolean writeFlags = (opcode & 1) != 0;
            boolean Cout, Vout;
            int result;
            switch(opcode) {
		case 0: case 1:
			/* AND (immediate at A8-324) */
			writeRegister(Rd, result = (n&m));
			Cout = shifterCarryOut;
			Vout = conditionV();
			break;
		case 2: case 3:
			/* EOR (immediate at A8-382) */
			writeRegister(Rd, result = (n^m));
			Cout = shifterCarryOut;
			Vout = conditionV();
			break;
		case 17:
			/* TST (immediate at A8-744)
			 * same as AND but discard result */
			result = (n&m);
			Cout = shifterCarryOut;
			Vout = conditionV();
			break;
		case 19:
			/* TEQ (immediate at A8-738)
			 * same as EOR but discard result */
			result = (n^m);
			Cout = shifterCarryOut;
			Vout = conditionV();
			break;
		case 24: case 25:
			/* OR (immediate [ORR] at A8-516) */
			writeRegister(Rd, result = (n|m));
			Cout = shifterCarryOut;
			Vout = conditionV();
			break;
		case 26: case 27:
			/* MOV (immediate at A8-484) */
			writeRegister(Rd, result = m);
			Cout = shifterCarryOut;
			Vout = conditionV();
			break;
		case 28: case 29:
			/* BIC (immediate at A8-340) */
			writeRegister(Rd, result = (n&~m));
			Cout = shifterCarryOut;
			Vout = conditionV();
			break;
		case 30: case 31:
			/* MVN (immediate at A8-504) */
			writeRegister(Rd, result = ~m);
			Cout = shifterCarryOut;
			Vout = conditionV();
			break;
		default:
			/* any instruction that is an AddWithCarry at heart */
		{
			int x, y, carry_in;
			boolean writeOut;
			switch(opcode) {
			case 4: case 5:
				/* SUB (immediate at A8-710) */
				x = n; y = ~m; carry_in = 1; writeOut = true;
				break;
			case 6: case 7:
				/* RSB (immediate at A8-574) */
				x = ~n; y = m; carry_in = 1; writeOut = true;
				break;
			case 8: case 9:
				/* ADD (immediate at A8-308) */
				x = n; y = m; carry_in = 0; writeOut = true;
				break;
			case 10: case 11:
				/* ADC (immediate at A8-300) */
				x = n; y = m; carry_in = conditionC() ? 1 : 0; writeOut = true;
				break;
			case 12: case 13:
				/* SBC (immediate, A8-592) */
				x = n; y = ~m; carry_in = conditionC() ? 1 : 0; writeOut = true;
				break;
			case 14: case 15:
				/* RSC (immediate, A8-580) */
				x = ~n; y = m; carry_in = conditionC() ? 1 : 0; writeOut = true;
				break;
			case 21:
				/* CMP (immediate, A8-370) */
				x = n; y = ~m; carry_in = 1; writeOut = false;
				break;
			case 23:
				/* CMN (immediate, A8-364) */
				x = n; y = m; carry_in = 0; writeOut = false;
				break;
			default:
				throw new RuntimeException("unknown op: "+opcode);
			}
			/* this is the way the spec specified it
			 * TODO: work out a more efficient way */
			long signedResult = (long)x + y + carry_in;
			long unsignedResult = (x&0xFFFFFFFFL) + (y&0xFFFFFFFFL) + carry_in;
			result = (int)unsignedResult;
			Cout = unsignedResult != (result&0xFFFFFFFFL);
			Vout = signedResult != result;
			if(writeOut) writeRegister(Rd, result);
		}
            }
            if(writeFlags) {
                    if(Rd == 15) {
                            /* when the destination register is the PC, the flag-setting versions are for PL1 and above only */
                            if(!isPrivileged()) throw new UndefinedException();
                    } else {
                            cpsr &= CPSR_MASK_CLEAR_CONDITIONS;
                            if(result < 0) cpsr |= 1<<CPSR_BIT_N;
                            if(result == 0) cpsr |= 1<<CPSR_BIT_Z;
                            if(Cout) cpsr |= 1<<CPSR_BIT_C;
                            if(Vout) cpsr |= 1<<CPSR_BIT_V;
                    }
            }
	}
        
	private void executeARMPage0(int iword) throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {
		/* (op=0) Data-processing and miscellaneous instructions (A5-196) */
		/* TODO: page 0 decoding is wrong */
		int op1 = (iword >> 20) & 31;
		int op2 = (iword >> 4) & 15;
		if((op1 & 25) != 16) {
			if((op2 & 1) == 0) {
				/* Data-processing (register, A5-197) */
				int Rn = (iword >> 16) & 15;
				int Rd = (iword >> 12) & 15;
				int imm5 = (iword >> 7) & 31;
				int type = (iword >> 5) & 3;
				int Rm = iword & 15;
				int n = readRegister(Rn);
				int m = applyIRShift(readRegister(Rm), type, imm5);
				executeDataProcessingOperation(op1, n, m, Rd);
				/* TODO: if S is set and Rd == 15, copy SPSR to CPSR */
				return;
			} else if((op2 & 8) == 0) {
				/* static_assert((op2 & 1) == 1) */
				/* Data-processing (register-shifted register, A5-198) */
				int Rn = (iword >> 16) & 15;
				int Rd = (iword >> 12) & 15;
				int Rs = (iword >> 8) & 15;
				int type = (iword >> 5) & 3;
				int Rm = iword & 15;
				int n = readRegister(Rn);
				int m = applyRRShift(readRegister(Rm), type, Rs);
				executeDataProcessingOperation(op1, n, m, Rd);
				return;
			}
		} else {
			if((op2 & 8) == 0) {
				/* Miscellaneous instructions (A5-207) */
				int op = (iword >> 21) & 3;
				op1 = (iword >> 16) & 15;
				/* op2 is still good */
				switch(op2) {
				case 0:
					if((iword & 512) != 0) {
						if((op & 1) == 0) {
							/* MRS (banked register, B9-1992) */
							/* We don't have Virtualization extensions */
							throw new UndefinedException();
						} else {
							/* MSR (banked register, B9-1994) */
							/* We don't have Virtualization extensions */
							throw new UndefinedException();
						}
					} else {
						switch(op) {
						case 0: case 2: {
							/* MRS (A8-496, B9-1990) */
							boolean readSPSR = (op & 2) != 0;
							int Rd = (iword >> 12) & 15;
							if(readSPSR) {
								if(mode == ProcessorMode.USER || mode == ProcessorMode.SYSTEM)
									throw new UndefinedException();
								writeRegister(Rd, spsr[mode.spsrIndex]);
								return;
							}
							else {
								int red = cpsr;
								if(mode == ProcessorMode.USER) red &= CPSR_USER_READ_MASK;
								writeRegister(Rd, red);
								return;
							}
						}
						case 1:
						case 3:
							/* MSR (register, A8-500, B9-1998) */
							int mask = (iword >> 16) & 15;
							boolean writingSPSR = (op & 2) != 0;
							if(writingSPSR || ((mask & 3) == 1) || ((mask & 2) != 0))
								if(!isPrivileged()) throw new UndefinedException();
							/* bits [3:0] hold Rm; the value comes from the register,
							 * not from expanding the register number as an immediate */
							int value = readRegister(iword & 15);
							if(writingSPSR)
								instrWriteCurSPSR(value, mask);
							else
								instrWriteCurCPSR(value, mask, false);
							return;
						}
					}
					break;
				case 1:
					switch(op) {
					case 1:
						/* BX (A8-352) */
					{
						int Rm = (iword) & 15;
						interworkingBranch(readRegister(Rm));
						return;
					}
					case 3:
						/* CLZ (A8-362) */
						int Rm = (iword) & 15;
						int Rd = (iword >> 12) & 15;
						writeRegister(Rd, Integer.numberOfLeadingZeros(readRegister(Rm)));
						return;
					}
					break;
				case 2:
					switch(op) {
					case 1:
						/* BXJ (A8-354) */
						throw new UnimplementedInstructionException(iword, "BXJ");
					}
					break;
				case 3:
					switch(op) {
					case 1:
						/* BLX (A8-350) */
						int Rm = iword&15;
						writeLR(readPC()-4);
						interworkingBranch(readRegister(Rm));
						return;
					}
					break;
				case 5:
					/* Saturating addition and subtraction (A5-202) */
					/* QADD/QSUB/QDADD/QDSUB (A8-540 and change) */
					boolean subtract = (op & 1) != 0;
					boolean doubleTrouble = (op & 2) != 0;
					int Rm = iword&15;
					int Rn = (iword>>16)&15;
					int Rd = (iword>>12)&15;
					long n = readRegister(Rn);
					if(doubleTrouble) n *= 2L; // why only n? WHO KNOWS
					long m = readRegister(Rm);
					long result;
					if(subtract) result = n - m;
					else result = n + m;
					if(result > 0x7FFFFFFFL) {
						writeRegister(Rd, 0x7FFFFFFF);
						cpsr |= 1<<CPSR_BIT_Q;
					}
					else if(result < -0x80000000L) {
						writeRegister(Rd, 0x80000000);
						cpsr |= 1<<CPSR_BIT_Q;
					}
					else writeRegister(Rd, (int)result);
					return;
				case 6:
					switch(op) {
					case 3:
						/* ERET (B9-1982) */
						throw new UnimplementedInstructionException(iword, "ERET");
					}
					break;
				case 7:
					switch(op) {
					case 1:
						/* BKPT (A8-346) */
						/* TODO: Invasive debugging mode */
						return;
					case 2:
						/* HVC (B9-1984) but we do NOT have Virtualization Extensions */
					case 3:
						/* SMC (B9-2002) but we do NOT have Security Extensions */
						break;
					}
				}
				throw new UndefinedException();
			} else if((op2 & 1) == 0) {
				/* static_assert((op2 & 8) == 8) */
				/* Halfword multiply and multiply accumulate (A5-203) */
				switch(op1) {
				case 16:
					/* SMLABB/SMLABT/SMLATB/SMLATT (A8-620) */
					throw new UnimplementedInstructionException(iword, "SMLABB/SMLABT/SMLATB/SMLATT");
				case 18:
					if((op2 & 2) == 0)
						/* SMLAWB/SMLAWT (A8-630) */
						throw new UnimplementedInstructionException(iword, "SMLAWB/SMLAWT");
					else
						/* SMULWB/SMULWT (A8-648) */
						throw new UnimplementedInstructionException(iword, "SMULWB/SMULWT");
				case 20:
					/* SMLALBB/SMLALBT/SMLALTB/SMLALTT (A8-626) */
					throw new UnimplementedInstructionException(iword, "SMLALBB/SMLALBT/SMLALTB/SMLALTT");
				case 22: {
					/* SMULBB/SMULBT/SMULTB/SMULTT (A8-644) */
					int Rn = iword & 15;
					int Rm = (iword>>8) & 15;
					int Rd = (iword>>16) & 15;
					int va, vb;
					if((op2 & 2) != 0) va = readRegister(Rn)>>16;
					else va = (short)readRegister(Rn);
					if((op2 & 4) != 0) vb = readRegister(Rm)>>16;
					else vb = (short)readRegister(Rm);
					writeRegister(Rd, va*vb);
                                    }
				}
				throw new UndefinedException();
			}
		}
		/* still here... ugh, this is the most confusing part of the instruction space */
		if(op2 == 9) {
			switch(op1) {
			/* Multiply and multiply accumulate (A5-202) */
			case 0: case 1: case 2: case 3: {
				/* MUL (A8-502) */
				/* MLA (A8-480) */
				int Rn = iword&15;
				int Rm = (iword>>8)&15;
				int Ra = (iword>>12)&15;
				int Rd = (iword>>16)&15;
				boolean setFlags = (op1&1) != 0;
				boolean accumulate = (op1&2) != 0;
				// result is the same whether signed or unsigned
				int result = readRegister(Rn)*readRegister(Rm);
				if(accumulate) result += readRegister(Ra);
				if(setFlags) {
					setConditionN(result < 0);
					setConditionZ(result == 0);
				}
				writeRegister(Rd, result);
				return;
			}
			case 4: {
				/* UMAAL (A8-774): RdHi:RdLo = Rn*Rm + RdLo + RdHi (all unsigned) */
				int Rn = iword&15;
				int Rm = (iword>>8)&15;
				int RdLo = (iword>>12)&15;
				int RdHi = (iword>>16)&15;
				long src1 = readRegister(Rn) & 0xFFFFFFFFL;
				long src2 = readRegister(Rm) & 0xFFFFFFFFL;
				long accLo = readRegister(RdLo) & 0xFFFFFFFFL;
				long accHi = readRegister(RdHi) & 0xFFFFFFFFL;
				long result = src1 * src2 + accLo + accHi;
				writeRegister(RdLo, (int)result);
				writeRegister(RdHi, (int)(result >>> 32));
				return;
			}
			case 6: {
				/* MLS (A8-482) */
				int Rn = iword&15;
				int Rm = (iword>>8)&15;
				int Ra = (iword>>12)&15;
				int Rd = (iword>>16)&15;
				// result is the same whether signed or unsigned
				int result = readRegister(Rn)*readRegister(Rm);
				result = readRegister(Ra) - result;
				writeRegister(Rd, result);
				return;
			}
			case 8: case 9: {
				/* UMULL (A8-778) */
				int Rn = iword&15;
				int Rm = (iword>>8)&15;
				int RdLo = (iword>>12)&15;
				int RdHi = (iword>>16)&15;
				boolean setFlags = (op1&1) != 0;
				long src1 = readRegister(Rn) & 0xFFFFFFFFL;
				long src2 = readRegister(Rm) & 0xFFFFFFFFL;
				long result = src1 * src2;
				writeRegister(RdLo, (int)(result & 0xFFFFFFFFL));
				writeRegister(RdHi, (int)(result >>> 32));
				if(setFlags) {
					setConditionN(result < 0);
					setConditionZ(result == 0);
				}
				return;
			}
			case 10: case 11: {
				/* UMLAL (A8-776): RdHi:RdLo = Rn*Rm + RdHi:RdLo (unsigned) */
				int Rn = iword&15;
				int Rm = (iword>>8)&15;
				int RdLo = (iword>>12)&15;
				int RdHi = (iword>>16)&15;
				boolean setFlags = (op1&1) != 0;
				long src1 = readRegister(Rn) & 0xFFFFFFFFL;
				long src2 = readRegister(Rm) & 0xFFFFFFFFL;
				long acc = ((readRegister(RdHi) & 0xFFFFFFFFL) << 32) | (readRegister(RdLo) & 0xFFFFFFFFL);
				long result = src1 * src2 + acc;
				writeRegister(RdLo, (int)result);
				writeRegister(RdHi, (int)(result >>> 32));
				if(setFlags) {
					setConditionN(result < 0);
					setConditionZ(result == 0);
				}
				return;
			}
			case 12: case 13: {
				/* SMULL (A8-646): RdHi:RdLo = Rn*Rm (signed) */
				int Rn = iword&15;
				int Rm = (iword>>8)&15;
				int RdLo = (iword>>12)&15;
				int RdHi = (iword>>16)&15;
				boolean setFlags = (op1&1) != 0;
				long src1 = readRegister(Rn); // sign-extend to 64 bits
				long src2 = readRegister(Rm);
				long result = src1 * src2;
				writeRegister(RdLo, (int)result);
				writeRegister(RdHi, (int)(result >>> 32));
				if(setFlags) {
					setConditionN(result < 0);
					setConditionZ(result == 0);
				}
				return;
			}
			case 14: case 15: {
				/* SMLAL (A8-624): RdHi:RdLo = Rn*Rm + RdHi:RdLo (signed) */
				int Rn = iword&15;
				int Rm = (iword>>8)&15;
				int RdLo = (iword>>12)&15;
				int RdHi = (iword>>16)&15;
				boolean setFlags = (op1&1) != 0;
				long src1 = readRegister(Rn);
				long src2 = readRegister(Rm);
				long acc = ((readRegister(RdHi) & 0xFFFFFFFFL) << 32) | (readRegister(RdLo) & 0xFFFFFFFFL);
				long result = src1 * src2 + acc;
				writeRegister(RdLo, (int)result);
				writeRegister(RdHi, (int)(result >>> 32));
				if(setFlags) {
					setConditionN(result < 0);
					setConditionZ(result == 0);
				}
				return;
			}
			/* Synchronization primitives (A5-205).
			 * This CPU has no other bus masters and no MMU, so the exclusive
			 * monitor never fails: LDREX* behaves as a plain load and STREX*
			 * always stores and returns 0 (success). SWP is an atomic swap. */
			case 16: case 20: {
				/* SWP/SWPB (A8-722) */
				int Rn = (iword >> 16) & 15;
				int Rt = (iword >> 12) & 15;
				int Rt2 = iword & 15;
				int address = readRegisterAlignPC(Rn);
				if((op1 & 4) != 0) {
					byte oldValue = instructionReadByte(address, isPrivileged());
					instructionWriteByte(address, (byte)readRegister(Rt2), isPrivileged());
					writeRegister(Rt, oldValue & 0xFF);
				} else {
					int oldValue = instructionReadWord(address, isPrivileged());
					instructionWriteWord(address, readRegister(Rt2), isPrivileged());
					writeRegister(Rt, oldValue);
				}
				return;
			}
			case 24: {
				/* STREX (A8-690) */
				int Rn = (iword >> 16) & 15;
				int Rd = (iword >> 12) & 15;
				int Rt = iword & 15;
				instructionWriteWord(readRegisterAlignPC(Rn), readRegister(Rt), isPrivileged());
				writeRegister(Rd, 0);
				return;
			}
			case 25: {
				/* LDREX (A8-432) */
				int Rn = (iword >> 16) & 15;
				int Rt = (iword >> 12) & 15;
				writeRegister(Rt, instructionReadWord(readRegisterAlignPC(Rn), isPrivileged()));
				return;
			}
			case 26: {
				/* STREXD (A8-694) */
				int Rn = (iword >> 16) & 15;
				int Rd = (iword >> 12) & 15;
				int Rt = iword & 15;
				if((Rt & 1) != 0 || Rt == 14) throw new UndefinedException();
				int address = readRegisterAlignPC(Rn);
				instructionWriteWord(address, readRegister(Rt), isPrivileged());
				instructionWriteWord(address + 4, readRegister(Rt + 1), isPrivileged());
				writeRegister(Rd, 0);
				return;
			}
			case 27: {
				/* LDREXD (A8-436) */
				int Rn = (iword >> 16) & 15;
				int Rt = (iword >> 12) & 15;
				if((Rt & 1) != 0 || Rt == 14) throw new UndefinedException();
				int address = readRegisterAlignPC(Rn);
				writeRegister(Rt, instructionReadWord(address, isPrivileged()));
				writeRegister(Rt + 1, instructionReadWord(address + 4, isPrivileged()));
				return;
			}
			case 28: {
				/* STREXB (A8-692) */
				int Rn = (iword >> 16) & 15;
				int Rd = (iword >> 12) & 15;
				int Rt = iword & 15;
				instructionWriteByte(readRegisterAlignPC(Rn), (byte)readRegister(Rt), isPrivileged());
				writeRegister(Rd, 0);
				return;
			}
			case 29: {
				/* LDREXB (A8-434) */
				int Rn = (iword >> 16) & 15;
				int Rt = (iword >> 12) & 15;
				writeRegister(Rt, instructionReadByte(readRegisterAlignPC(Rn), isPrivileged()) & 0xFF);
				return;
			}
			case 30: {
				/* STREXH (A8-696) */
				int Rn = (iword >> 16) & 15;
				int Rd = (iword >> 12) & 15;
				int Rt = iword & 15;
				instructionWriteHalfword(readRegisterAlignPC(Rn), (short)readRegister(Rt), isPrivileged());
				writeRegister(Rd, 0);
				return;
			}
			case 31: {
				/* LDREXH (A8-438) */
				int Rn = (iword >> 16) & 15;
				int Rt = (iword >> 12) & 15;
				writeRegister(Rt, instructionReadHalfword(readRegisterAlignPC(Rn), isPrivileged()) & 0xFFFF);
				return;
			}
			default:
				/* undefined, explicitly throw */
				throw new UndefinedException();
			}
		} else if(op2 > 9) {
			boolean argh = (op2 & 4) != 0;
			if((op1 & 16) == 0) {
				if(((op2 == 11) && (op1 & 18) == 2)
					|| (op2 == 13 || op2 == 15) && (op1 & 19) == 3) {
					/* Extra load/store instructions, unprivileged (A5-204) */
					switch(op2) {
					case 11:
						if((op1 & 1) == 0) {
							/* STRHT (A8-704) */
							throw new UnimplementedInstructionException(iword, "STRHT");
						}
						else {
							/* LDRHT (A8-448) */
							throw new UnimplementedInstructionException(iword, "LDRHT");
						}
					case 13:
						/* LDRSBT (A8-456) */
						throw new UnimplementedInstructionException(iword, "LDRSBT");
					case 15:
						/* LDRSHT (A8-464) */
						throw new UnimplementedInstructionException(iword, "LDRSHT");
					}
				}
			}
			/* Extra load/store instructions (A5-203) */
			int Rn = (iword >> 16) & 15;
			switch(op2) {
			case 11:
				switch(op1 & 5) {
				case 0: 
				case 1:
				case 4:
				case 5: {
					/* LDRH (register, A8-446) */
					/* STRH (register, A8-702) */
					/* LDRH (immediate, ARM, A8-442) */
					/* LDRH (literal, A8-444) */
					/* STRH (immediate, ARM, A8-700) */
					boolean P = ((iword >> 24) & 1) != 0;
					boolean U = ((iword >> 23) & 1) != 0;
					boolean W = ((iword >> 21) & 1) != 0;
					boolean isLoad = ((op1 & 1) != 0);
					boolean registerForm = ((op1 & 4) == 0);
					int Rt = (iword >> 12) & 15;
					int offset;
					if(registerForm) offset = readRegister(iword & 15);
					else offset = ((iword >> 4)&240) | (iword&15);
					boolean writeback = !P || W;
					int base_addr = readRegisterAlignPC(Rn);
					int offset_addr;
					if(U) offset_addr = base_addr + offset;
					else offset_addr = base_addr - offset;
					int address = P ? offset_addr : base_addr;
					int value;
					if(isLoad) {
						value = instructionReadHalfword(address, isPrivileged()) & 0xFFFF;
						writeRegister(Rt, value);
					} else {
						value = readRegister(Rt);
						instructionWriteHalfword(address, (short)value, isPrivileged());
					}
					if(writeback) writeRegister(Rn, offset_addr);
					return;
				}
				}
			case 13:
				switch(op1 & 5) {
				case 0:
				case 1:
				case 4:
				case 5: {
					/* Load/store word and unsigned byte (A5-208) */
					/* LDRD (register, A8-430) */
					/* LDRSB (register, A8-454) */
					/* LDRD (immediate, A8-426) */
					/* LDRD (literal, A8-428) */
					/* LDRSB (immediate, A8-450) */
					/* LDRSB (literal, A8-452) */
					boolean registerForm = ((iword >> 22) & 1) == 0;
					boolean P = ((iword >> 24) & 1) != 0;
					boolean U = ((iword >> 23) & 1) != 0;
					boolean isByte = ((iword >> 20) & 1) != 0;
					boolean W = ((iword >> 21) & 1) != 0;
					int Rt = (iword >> 12) & 15;
					boolean unprivileged = (!P && W);
					boolean writeback = (!P ^ W);
					int offset;
					if(registerForm) offset = readRegister(iword & 15);
					else offset = (iword & 15) | ((iword >> 4) & 240);
					int base_addr = readRegisterAlignPC(Rn);
					int offset_addr;
					if(U) offset_addr = base_addr + offset;
					else offset_addr = base_addr - offset;
					int address = P ? offset_addr : base_addr;
					int value;
					if(isByte) {
						value = instructionReadByte(address, unprivileged ? false : isPrivileged());
						writeRegister(Rt, value);
					} else {
						if((Rt&1)!=0 || Rt==14) throw new UndefinedException();
						writeRegister(Rt, instructionReadWord(address, unprivileged ? false : isPrivileged()));
						writeRegister(Rt+1, instructionReadWord(address+4, unprivileged ? false : isPrivileged()));
					}
					if(writeback) writeRegister(Rn, offset_addr);
					return;
				}
				}
			case 15:
				switch(op1 & 5) {
				case 0: {
					/* STRD (register, A8-688) */
					boolean registerForm = ((iword >> 22) & 1) == 0;
					boolean P = ((iword >> 24) & 1) != 0;
					boolean U = ((iword >> 23) & 1) != 0;
					boolean W = ((iword >> 21) & 1) != 0;
					int Rt = (iword >> 12) & 15;
					boolean unprivileged = (!P && W);
					boolean writeback = (!P ^ W);
					int offset;
					if(registerForm) offset = readRegister(iword & 15);
					else offset = (iword & 15) | ((iword >> 4) & 240);
					int base_addr = readRegisterAlignPC(Rn);
					int offset_addr;
					if(U) offset_addr = base_addr + offset;
					else offset_addr = base_addr - offset;
					int address = P ? offset_addr : base_addr;
					if((Rt&1)!=0 || Rt==14) throw new UndefinedException();
					instructionWriteWord(address, readRegister(Rt));
					instructionWriteWord(address+4, readRegister(Rt+1));
					if(writeback) writeRegister(Rn, offset_addr);
					return;
				}
				case 1:
					/* LDRSH (register, A8-462) */
					throw new UnimplementedInstructionException(iword, "LDRSH");
				case 4: {
					/* STRD (immediate, A8-686) */
					boolean P = ((iword >> 24) & 1) != 0;
					boolean U = ((iword >> 23) & 1) != 0;
					boolean W = ((iword >> 21) & 1) != 0;
					int Rt = (iword >> 12) & 15;
					int offset = ((iword >> 4)&240) | (iword&15);
					boolean writeback = !P || W;
					int base_addr = readRegisterAlignPC(Rn);
					int offset_addr;
					if(U) offset_addr = base_addr + offset;
					else offset_addr = base_addr - offset;
					int address = P ? offset_addr : base_addr;
					instructionWriteWord(address, readRegister(Rt));
					instructionWriteWord(address+4, readRegister(Rt+1));
					if(writeback) writeRegister(Rn, offset_addr);
					return;
				}
				case 5: {
					/* LDRSH (immediate, A8-458) */
					/* LDRSH (literal, A8-460) */
					boolean P = ((iword >> 24) & 1) != 0;
					boolean U = ((iword >> 23) & 1) != 0;
					boolean W = ((iword >> 21) & 1) != 0;
					int Rt = (iword >> 12) & 15;
					int offset = ((iword >> 4)&240) | (iword&15);
					boolean writeback = !P || W;
					int base_addr = readRegisterAlignPC(Rn);
					int offset_addr;
					if(U) offset_addr = base_addr + offset;
					else offset_addr = base_addr - offset;
					int address = P ? offset_addr : base_addr;
					int value = instructionReadHalfword(address, isPrivileged());
					writeRegister(Rt, value);
					if(writeback) writeRegister(Rn, offset_addr);
					return;
				}
				}
			}
		}
		throw new UndefinedException();
	}
        
	private void executeARMPage1(int iword) throws BusErrorException, AlignmentException, UndefinedException {
		/* (op=1) Data-processing and miscellaneous instructions (A5-196) */
		int op1 = (iword >> 20) & 31;
		switch(op1) {
		case 16:
			/* MOVW (A8-484) */
		{
			int Rd = (iword >> 12) & 15;
			int imm16 = ((iword >> 4) & 0xF000) | (iword & 0xFFF);
			writeRegister(Rd, imm16);
			return;
		}
		case 20:
			/* MOVT (high half-word 16 bit immediate, A8-491) */
		{
			int Rd = (iword >> 12) & 15;
			int imm16 = ((iword >> 4) & 0xF000) | (iword & 0xFFF);
			writeRegister(Rd, (readRegister(Rd) & 0xFFFF) | (imm16 << 16));
			return;
		}
		case 18:
		case 22:
			/* MSR/hints (immediate, A5-206) */
		{
			int mask = (iword >> 16) & 15;
			if(((iword >> 22) & 1) == 0 && mask == 0) {
				int hint = iword & 255;
				if(hint >= 240) {
					/* DBG (A8-377) */
					if(debugDumpMode) {
						System.err.println("DBG #"+(hint&15));
						dumpState(System.err);
					}
				}
				switch(hint) {
				case 0: break; // NOP (A8-510)
				case 1: break; // YIELD (A8-1108)
				case 2: /* no SMP or events; TODO events */ break; // WFE (A8-1104)
				case 3: // WFI (A8-1106)
					if(haveFIQ() || haveIRQ()) break;
					waitingForInterrupt = true;
					return;
				case 4: /* no SMP or events; see above */ break; // SEV (A8-606)
				}
				// do nothing
				return;
			} else {
				boolean writingSPSR = (op1 & 4) != 0;
				if(writingSPSR || ((mask & 3) == 1) || ((mask & 2) != 0))
					/* MSR (immediate, system-level, B9-1996 */
					if(!isPrivileged()) throw new UndefinedException();
				int imm32 = expandARMImmediate(iword & 4095);
				if(writingSPSR)
					instrWriteCurSPSR(imm32, mask);
				else
					instrWriteCurCPSR(imm32, mask, false);
				return;
			}
		}
		}
		/* Data processing, immediate (A5-199) */
		int Rn = (iword >> 16) & 15;
		int Rd = (iword >> 12) & 15;
		int imm12 = iword & 4095;
		int n = readRegister(Rn);
		executeDataProcessingOperation(op1, n, expandARMImmediate(imm12), Rd);
		if(Rd == 15 && (op1 & 1) == 1) {
			/* non-privileged flag-setting PC writes are already filtered out by eDPO */
			if(Rn == 14) {
				// <op>S PC, LR, #<const>
				returnFromProcessorMode();
			}
			else throw new UndefinedException();
		}
	}
        
	private void executeARMPage23(int iword) throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {
		if((iword & (1<<25)) != 0 && (iword & 16) != 0) {
			int op1 = (iword >> 20) & 31;
			int op2 = (iword >> 5) & 7;
			int Rn = iword & 15;
			/* Media instructions (A5-209) */
			if(op1 == 31 && op2 == 7) {
				/* UDF (A8-758) */
				/* ALWAYS undefined. Worth EXPLICITLY throwing. */
				throw new UndefinedException();
			} else if(op1 >= 30) {
				if((op2 & 3) == 2) {
					/* UBFX (A8-756) */
					int widthminus1 = (iword >> 16) & 31;
					int Rd = (iword >> 12) & 15;
					int lsbit = (iword >> 7) & 31;
					writeRegister(Rd, (readRegister(Rn) >>> lsbit) & (0xFFFFFFFF >>> (31-widthminus1)));
					return;
				}
			} else if(op1 >= 28) {
				if((op2 & 3) == 0) {
					int lsb = (iword >> 7) & 31;
					int msb = (iword >> 16) & 31;
					int Rd = (iword >> 12) & 15;
					int value = readRegister(Rd);
					int mask = (0xFFFFFFFF << lsb) & (0xFFFFFFFF >>> (31-msb));
					if(Rn == 15) {
						/* BFC (A8-336) */
						value = (value & ~mask);
					} else {
						/* BFI (A8-338) */
						value = (value & ~mask) | ((readRegister(Rn) << lsb) & mask);
					}
					writeRegister(Rd, value);
					return;
				}
			} else if(op1 >= 26) {
				if((op2 & 3) == 2) {
					/* SBFX (A8-598) */
					int widthminus1 = (iword >> 16) & 31;
					int Rd = (iword >> 12) & 15;
					int lsbit = (iword >> 7) & 31;
					int value = (readRegister(Rn) >>> lsbit) & (0xFFFFFFFF >>> (31-widthminus1));
					if((value & (1<<widthminus1))!=0) value |= 0xFFFFFFFF << (widthminus1+1);
					writeRegister(Rd, value);
					return;
				}
			} else if(op1 == 24) {
				if(op2 == 0) {
					/* USADA8 (A8-794), USAD8 (A8-792) */
					int Rd = (iword >> 16) & 15;
					int A = (iword >> 12) & 15;
					int Rm = (iword >> 8) & 15;
					int n = readRegister(Rn);
					int m = readRegister(Rm);
					int sum = 0;
					for(int i = 0; i < 4; i++) {
						int a = (n >>> (i * 8)) & 0xFF;
						int b = (m >>> (i * 8)) & 0xFF;
						sum += Math.abs(a - b);
					}
					if(A != 15) sum += readRegister(A);
					writeRegister(Rd, sum);
					return;
				}
			} else if(op1 < 24) {
				if((op1 & 16) != 0) {
					if((op1 & 8) == 0) {
						/* Signed multiply, signed and unsigned divide (A5-213) */
						op1 &= 7;
						int A = (iword >> 12) & 15;
						/* high nibble is op1, low op2&~1 */
						switch((op1 << 4) | (op2 & ~1)) {
						case 0x00:
						case 0x02: {
							/* SMLAD (A8-622), SMUAD (A8-642), SMLSD (A8-632), SMUSD (A8-650) */
							boolean subtract = ((op2 & 2) != 0);
							boolean exchange = ((op2 & 1) != 0);
							int Rd = (iword >> 16) & 15;
							int Rm = (iword >> 8) & 15;
							int n = readRegister(Rn);
							int m = readRegister(Rm);
							int loN = (short)n, hiN = (short)(n >> 16);
							int loM = (short)m, hiM = (short)(m >> 16);
							if(exchange) { int t = loM; loM = hiM; hiM = t; }
							long p1 = (long)loN * loM;
							long p2 = (long)hiN * hiM;
							long value = subtract ? (p1 - p2) : (p1 + p2);
							if(A != 15) value += readRegister(A);
							int result = (int)value;
							if((long)result != value) cpsr |= 1 << CPSR_BIT_Q;
							writeRegister(Rd, result);
							return;
						}
						case 0x10:
							if(op2 == 0) {
								/* SDIV (A8-600) */
								int Rm = (iword>>8)&15;
								int Rd = (iword>>16)&15;
								int n = readRegister(Rn);
								int m = readRegister(Rm);
								int d;
								if(m == 0) {
									/* TODO: if IntegerZeroDivideTrappingEnabled() then GenerateIntegerZeroDivide(); */
									d = 0;
								}
								else if(n == Integer.MIN_VALUE && m == -1)
									d = Integer.MIN_VALUE;
								else
									d = n / m;
								writeRegister(Rd, d);
								return;
							}
							else break;
						case 0x30:
							if(op2 == 0) {
								/* UDIV (A8-760) */
								int Rm = (iword>>8)&15;
								int Rd = (iword>>16)&15;
								int n = readRegister(Rn);
								int m = readRegister(Rm);
								int d;
								if(m == 0) {
									/* TODO: if IntegerZeroDivideTrappingEnabled() then GenerateIntegerZeroDivide(); */
									d = 0;
								}
								else
									d = (int)((n&0xFFFFFFFFL)  / (m&0xFFFFFFFFL));
								writeRegister(Rd, d);
								return;
							}
							else break;
						case 0x40:
						case 0x42: {
							/* SMLALD (A8-628), SMLSLD (A8-634) */
							boolean subtract = ((op2 & 2) != 0);
							boolean exchange = ((op2 & 1) != 0);
							int RdHi = (iword >> 16) & 15;
							int RdLo = (iword >> 12) & 15;
							int Rm = (iword >> 8) & 15;
							int n = readRegister(Rn);
							int m = readRegister(Rm);
							int loN = (short)n, hiN = (short)(n >> 16);
							int loM = (short)m, hiM = (short)(m >> 16);
							if(exchange) { int t = loM; loM = hiM; hiM = t; }
							long product = (long)loN * loM + (long)hiN * hiM;
							long acc = ((long)readRegister(RdHi) << 32)
									| (readRegister(RdLo) & 0xFFFFFFFFL);
							acc = subtract ? (acc - product) : (acc + product);
							writeRegister(RdLo, (int)acc);
							writeRegister(RdHi, (int)(acc >> 32));
							return;
						}
						case 0x50:
						case 0x56: {
							/* SMMLA (A8-636), SMMUL (A8-640), SMMLS (A8-638) */
							boolean subtract = (((iword >> 6) & 1) != 0);
							boolean round = ((iword >> 5) & 1) != 0;
							int Rd = (iword >> 16) & 15;
							int Rm = (iword >> 8) & 15;
							long product = (long)readRegister(Rn) * readRegister(Rm);
							long acc = (A == 15) ? 0L : ((long)readRegister(A) << 32);
							long result;
							if(subtract) result = acc - product;
							else result = acc + product;
							if(round) result += 0x80000000L;
							writeRegister(Rd, (int)(result >> 32));
							return;
						}
						}
					}
				} else if((op1 & 8) != 0) {
					/* Packing, unpacking, saturation, and reversal (A5-212) */
					op1 &= 7;
					int Radd = (iword >> 16) & 15;
                                    switch (op1) {
                                        case 0:
                                            if((op2 & 1) == 0) {
                                                /* PKH (A8-522) */
                                                int Rn_real = (iword >> 16) & 15;
                                                int Rd = (iword >> 12) & 15;
                                                int Rm = iword & 15;
                                                boolean isTB = (iword&64)!=0;
                                                int m = applyIRShift(readRegister(Rm), isTB ? 2 : 0, (iword>>7)&31);
                                                int n = readRegister(Rn_real);
                                                if(isTB)
                                                    writeRegister(Rd, (m&0x0000FFFF)|(n&0xFFFF0000));
                                                else
                                                    writeRegister(Rd, (m&0xFFFF0000)|(n&0x0000FFFF));
                                                return;
                                            }
                                            else if(op2 == 3) {
                                                /* SXTAB16 (A8-726), SXTB16 (A8-732) */
                                                int Rd = (iword >> 12) & 15;
                                                int result = extendByte16(readRegister(Rn),
                                                        (iword >> 7) & 24, false);
                                                if(Radd != 15)
                                                    result = addPackedHalfwords(result, readRegister(Radd));
                                                writeRegister(Rd, result);
                                                return;
                                            }
                                            else if(op2 == 5) {
                                                /* SEL (A8-602) */
                                                int Rd = (iword >> 12) & 15;
                                                int first = readRegister(Radd);
                                                int second = readRegister(Rn);
                                                int result = 0;
                                                for(int i = 0; i < 4; i++) {
                                                    int source = (cpsr & (1 << (CPSR_SHIFT_GE + i))) != 0
                                                            ? first : second;
                                                    result |= source & (0xFF << (i * 8));
                                                }
                                                writeRegister(Rd, result);
                                                return;
                                            }
                                            break;
                                    /* no valid instructions */
                                        case 1:
                                            break;
                                        default:
                                            boolean unsigned = (op1 & 4) != 0;
                                            /* high nibble is low bits of op1, low nibble is op2, for ease of reading
                                            * wish I were compiling against Java 7 so I could use binary literals... */
                                            switch(op2 | ((op1 & 3) << 4)) {
                                                case 0x03: {
                                                    /* UXTAB16 (A8-808), UXTB16 (A8-814) */
                                                    int Rd = (iword >> 12) & 15;
                                                    int result = extendByte16(readRegister(Rn),
                                                            (iword >> 7) & 24, true);
                                                    if(Radd != 15)
                                                        result = addPackedHalfwords(result, readRegister(Radd));
                                                    writeRegister(Rd, result);
                                                    return;
                                                }
                                                case 0x21: {
                                                    /* SSAT16 (A8-654), USAT16 (A8-798) */
                                                    int satImm = (iword >> 16) & 15;
                                                    int Rd = (iword >> 12) & 15;
                                                    int value = readRegister(Rn);
                                                    int lo = (short)value;
                                                    int hi = (short)(value >> 16);
                                                    int loResult = unsigned
                                                            ? saturateUnsigned(lo, satImm)
                                                            : saturateSigned(lo, satImm);
                                                    int hiResult = unsigned
                                                            ? saturateUnsigned(hi, satImm)
                                                            : saturateSigned(hi, satImm);
                                                    writeRegister(Rd, (loResult & 0xFFFF) | (hiResult << 16));
                                                    return;
                                                }
                                                case 0x23: {
                                                    /* SXTAB (A8-724), UXTAB (A8-806) */
                                                    /* SXTB (A8-730), UXTB (A8-812) */
                                                    int Rd = (iword >> 12) & 15;
                                                    int rotation = (iword >> 7) & 24;
                                                    int result = Integer.rotateRight(readRegister(Rn), rotation);
                                                    if(unsigned) result &= 0xFF;
                                                    else result = (int)(byte)result;
                                                    writeRegister(Rd, Radd == 15 ? result : result + readRegister(Radd));
                                                    return;
                                                }
                                                case 0x31:
                                                    /* the unsigned/signed symmetry breaks down here */
                                                    if(!unsigned) {
                                                        /* REV (A8-562) */
                                                        int Rm = iword&15;
                                                        int Rd = (iword>>12)&15;
                                                        writeRegister(Rd, Integer.reverseBytes(readRegister(Rm)));
                                                        return;
                                                    } else {
                                                        /* RBIT (A8-560) */
                                                        int Rm = iword&15;
                                                        int Rd = (iword>>12)&15;
                                                        writeRegister(Rd, Integer.reverse(readRegister(Rm)));
                                                        return;
                                                    }
                                                case 0x33: {
                                                    /* SXTAH (A8-728), UXTAH (A8-810) */
                                                    /* SXTH (A8-734), UXTH (A8-816) */
                                                    int Rd = (iword >> 12) & 15;
                                                    int rotation = (iword >> 7) & 24;
                                                    int result = Integer.rotateRight(readRegister(Rn), rotation);
                                                    if(unsigned) result &= 0xFFFF;
                                                    else result = (int)(short)result;
                                                    writeRegister(Rd, Radd == 15 ? result : result + readRegister(Radd));
                                                    return;
                                                }
                                                case 0x35:
                                                    /* breaks down here too */
                                                    if(!unsigned) {
                                                        /* REV16 (A8-564) */
                                                        int Rm = iword&15;
                                                        int Rd = (iword>>12)&15;
                                                        writeRegister(Rd, (Short.reverseBytes((short)readRegister(Rm))&0xFFFF)
                                                                |(Short.reverseBytes((short)(readRegister(Rm)>>16))<<16));
                                                        return;
                                                    } else {
                                                        /* REVSH (A8-566) */
                                                        int Rm = iword&15;
                                                        int Rd = (iword>>12)&15;
                                                        writeRegister(Rd, Short.reverseBytes((short)readRegister(Rm)));
                                                        return;
                                                    }
                                                default:
                                                    if((op1 & 2) != 0 && (op2 & 1) == 0) {
                                                        /* SSAT (A8-652), USAT (A8-796) */
                                                        int satImm = (iword >> 16) & 31;
                                                        int Rd = (iword >> 12) & 15;
                                                        int value = readRegister(Rn);
                                                        boolean asr = ((iword >> 6) & 1) != 0;
                                                        int shift = (iword >> 7) & 31;
                                                        int shifted;
                                                        if(asr) {
                                                            if(shift == 0) shifted = value < 0 ? -1 : 0;
                                                            else shifted = value >> shift;
                                                        } else {
                                                            shifted = shift == 0 ? value : value << shift;
                                                        }
                                                        int result = unsigned
                                                                ? saturateUnsigned(shifted, satImm)
                                                                : saturateSigned(shifted, satImm);
                                                        writeRegister(Rd, result);
                                                        return;
                                                    }
                                            }
                                            break;
                                    }
				} else {
					/* Parallel addition and subtraction, signed (A5-210) */
					/* Parallel addition and subtraction, unsigned (A5-211) */
					boolean unsigned = (op1 & 4) != 0;
					boolean saturate = (op1 & 3) == 2;
					boolean half = (op1 & 3) == 3;
					int Rn_real = (iword>>16)&15;
					int Rd = (iword>>12)&15;
					int Rm = iword&15;
					int n = readRegister(Rn_real);
					int m = readRegister(Rm);
					switch(op2) {
					case 0: {
						/* SADD16 (A8-586), QADD16 (A8-542), SHADD16 (A5-608), UADD16 (A8-750), UQADD16 (A8-780), UHADD16 (A8-762) */
						int loN = (short)n;
						int hiN = (short)(n>>16);
						int loM = (short)m;
						int hiM = (short)(m>>16);
						if(unsigned) {
							loN &= 0xFFFF;
							hiN &= 0xFFFF;
							loM &= 0xFFFF;
							hiM &= 0xFFFF;
						}
						int loD = loN + loM;
						int hiD = hiN + hiM;
						if(unsigned) {
							setGE(0, loD >= 0x10000);
							setGE(1, hiD >= 0x10000);
						} else {
							setGE(0, loD >= 0);
							setGE(1, hiD >= 0);
						}
						if(half) {
							loD >>= 1;
							hiD >>= 1;
						}
						if(saturate) {
							if(unsigned) {
								loD = saturateClamp(loD, 0, 0xFFFF);
								hiD = saturateClamp(hiD, 0, 0xFFFF);
							} else {
								loD = saturateClamp(loD, -0x8000, 0x7FFF);
								hiD = saturateClamp(hiD, -0x8000, 0x7FFF);
							}
						}
						writeRegister(Rd, (loD&0xFFFF)|(hiD<<16));
					} return;
					case 1: {
						/* SASX (A8-590), QASX (A8-546), SHASX (A8-612), UASX (A8-754), UQASX (A8-784), UHASX (A8-766) */
						int loN = (short)n;
						int hiN = (short)(n>>16);
						int loM = (short)m;
						int hiM = (short)(m>>16);
						if(unsigned) {
							loN &= 0xFFFF;
							hiN &= 0xFFFF;
							loM &= 0xFFFF;
							hiM &= 0xFFFF;
						}
						int loD = loN - hiM;
						int hiD = hiN + loM;
						if(unsigned) {
							setGE(0, loD >= 0);
							setGE(1, hiD >= 0x10000);
						} else {
							setGE(0, loD >= 0);
							setGE(1, hiD >= 0);
						}
						if(half) {
							loD >>= 1;
							hiD >>= 1;
						}
						if(saturate) {
							if(unsigned) {
								loD = saturateClamp(loD, 0, 0xFFFF);
								hiD = saturateClamp(hiD, 0, 0xFFFF);
							} else {
								loD = saturateClamp(loD, -0x8000, 0x7FFF);
								hiD = saturateClamp(hiD, -0x8000, 0x7FFF);
							}
						}
						writeRegister(Rd, (loD&0xFFFF)|(hiD<<16));
					} return;
					case 2: {
						/* SSAX (A8-656), QSAX (A8-552), SHSAX (A8-614), USAX (A8-800), UQSAX (A8-786), UHSAX (A8-768) */
						int loN = (short)n;
						int hiN = (short)(n>>16);
						int loM = (short)m;
						int hiM = (short)(m>>16);
						if(unsigned) {
							loN &= 0xFFFF;
							hiN &= 0xFFFF;
							loM &= 0xFFFF;
							hiM &= 0xFFFF;
						}
						int loD = loN + hiM;
						int hiD = hiN - loM;
						if(unsigned) {
							setGE(0, loD >= 0x10000);
							setGE(1, hiD >= 0);
						} else {
							setGE(0, loD >= 0);
							setGE(1, hiD >= 0);
						}
						if(half) {
							loD >>= 1;
							hiD >>= 1;
						}
						if(saturate) {
							if(unsigned) {
								loD = saturateClamp(loD, 0, 0xFFFF);
								hiD = saturateClamp(hiD, 0, 0xFFFF);
							} else {
								loD = saturateClamp(loD, -0x8000, 0x7FFF);
								hiD = saturateClamp(hiD, -0x8000, 0x7FFF);
							}
						}
						writeRegister(Rd, (loD&0xFFFF)|(hiD<<16));
					} return;
					case 3: {
						/* SSUB16 (A8-658), QSUB16 (A8-556), SHSUB16 (A8-616), USUB16 (A8-802), UQSUB16 (A8-788), UHSUB16 (A8-770) */
						int loN = (short)n;
						int hiN = (short)(n>>16);
						int loM = (short)m;
						int hiM = (short)(m>>16);
						if(unsigned) {
							loN &= 0xFFFF;
							hiN &= 0xFFFF;
							loM &= 0xFFFF;
							hiM &= 0xFFFF;
						}
						int loD = loN - loM;
						int hiD = hiN - hiM;
						if(unsigned) {
							setGE(0, loD >= 0);
							setGE(1, hiD >= 0);
						} else {
							setGE(0, loD >= 0);
							setGE(1, hiD >= 0);
						}
						if(half) {
							loD >>= 1;
							hiD >>= 1;
						}
						if(saturate) {
							if(unsigned) {
								loD = saturateClamp(loD, 0, 0xFFFF);
								hiD = saturateClamp(hiD, 0, 0xFFFF);
							} else {
								loD = saturateClamp(loD, -0x8000, 0x7FFF);
								hiD = saturateClamp(hiD, -0x8000, 0x7FFF);
							}
						}
						writeRegister(Rd, (loD&0xFFFF)|(hiD<<16));
					} return;
					case 4: {
						/* SADD8 (A8-588), QADD8 (A8-544), SHADD8 (A8-610), UADD8 (A8-752), UQADD8 (A8-782), UHADD8 (A8-764) */
						int n0 = (byte)n;
						int n1 = (byte)(n>>8);
						int n2 = (byte)(n>>16);
						int n3 = (byte)(n>>24);
						int m0 = (byte)m;
						int m1 = (byte)(m>>8);
						int m2 = (byte)(m>>16);
						int m3 = (byte)(m>>24);
						if(unsigned) {
							n0 &= 0xFF;
							n1 &= 0xFF;
							n2 &= 0xFF;
							n3 &= 0xFF;
							m0 &= 0xFF;
							m1 &= 0xFF;
							m2 &= 0xFF;
							m3 &= 0xFF;
						}
						int d0 = n0+m0;
						int d1 = n1+m1;
						int d2 = n2+m2;
						int d3 = n3+m3;
						for(int i = 0; i < 4; i++) {
							int d = (i == 0) ? d0 : (i == 1) ? d1 : (i == 2) ? d2 : d3;
							setGE(i, unsigned ? d >= 0x100 : d >= 0);
						}
						if(half) {
							d0 >>= 1;
							d1 >>= 1;
							d2 >>= 1;
							d3 >>= 1;
						}
						if(saturate) {
							if(unsigned) {
								d0 = saturateClamp(d0, 0, 0xFF);
								d1 = saturateClamp(d1, 0, 0xFF);
								d2 = saturateClamp(d2, 0, 0xFF);
								d3 = saturateClamp(d3, 0, 0xFF);
							} else {
								d0 = saturateClamp(d0, -0x80, 0x7F);
								d1 = saturateClamp(d1, -0x80, 0x7F);
								d2 = saturateClamp(d2, -0x80, 0x7F);
								d3 = saturateClamp(d3, -0x80, 0x7F);
							}
						}
						writeRegister(Rd, (d0&0xFF)|((d1&0xFF)<<8)|((d2&0xFF)<<16)|(d3<<24));
					} return;
					case 7: {
						/* SSUB8 (A8-660), QSUB8 (A8-558), SHSUB8 (A8-618), USUB8 (A8-804), UQSUB8 (A8-790), UHSUB8 (A8-772) */
						int n0 = (byte)n;
						int n1 = (byte)(n>>8);
						int n2 = (byte)(n>>16);
						int n3 = (byte)(n>>24);
						int m0 = (byte)m;
						int m1 = (byte)(m>>8);
						int m2 = (byte)(m>>16);
						int m3 = (byte)(m>>24);
						if(unsigned) {
							n0 &= 0xFF;
							n1 &= 0xFF;
							n2 &= 0xFF;
							n3 &= 0xFF;
							m0 &= 0xFF;
							m1 &= 0xFF;
							m2 &= 0xFF;
							m3 &= 0xFF;
						}
						int d0 = n0-m0;
						int d1 = n1-m1;
						int d2 = n2-m2;
						int d3 = n3-m3;
						for(int i = 0; i < 4; i++) {
							int d = (i == 0) ? d0 : (i == 1) ? d1 : (i == 2) ? d2 : d3;
							setGE(i, d >= 0);
						}
						if(half) {
							d0 >>= 1;
							d1 >>= 1;
							d2 >>= 1;
							d3 >>= 1;
						}
						if(saturate) {
							if(unsigned) {
								d0 = saturateClamp(d0, 0, 0xFF);
								d1 = saturateClamp(d1, 0, 0xFF);
								d2 = saturateClamp(d2, 0, 0xFF);
								d3 = saturateClamp(d3, 0, 0xFF);
							} else {
								d0 = saturateClamp(d0, -0x80, 0x7F);
								d1 = saturateClamp(d1, -0x80, 0x7F);
								d2 = saturateClamp(d2, -0x80, 0x7F);
								d3 = saturateClamp(d3, -0x80, 0x7F);
							}
						}
						writeRegister(Rd, (d0&0xFF)|((d1&0xFF)<<8)|((d2&0xFF)<<16)|(d3<<24));
					} return;
					}
				}
			}
		} else {
			/* Load/store word and unsigned byte (A5-208) */
			/* STR (immediate, ARM, A8-674) */
			/* STR (register, A8-676) */
			/* STRT (A8-706) */
			/* LDR (immediate, ARM, A8-408) */
			/* LDR (literal, A8-410) */
			/* LDR (register, ARM, A8-414) */
			/* LDRT (A8-466) */
			/* after hours of banging my head against the wall, the relationship between them becomes clear */
			boolean registerForm = ((iword >> 25) & 1) != 0;
			boolean P = ((iword >> 24) & 1) != 0;
			boolean U = ((iword >> 23) & 1) != 0;
			boolean isByte = ((iword >> 22) & 1) != 0;
			boolean W = ((iword >> 21) & 1) != 0;
			boolean isLoad = ((iword >> 20) & 1) != 0;
			int Rn = (iword >> 16) & 15;
			int Rt = (iword >> 12) & 15;
			boolean unprivileged = (!P && W);
			boolean writeback = (!P ^ W);
			int offset;
			if(registerForm) offset = applyIRShift(readRegister(iword & 15), (iword >> 5) & 3, (iword >> 7) & 31);
			else offset = iword & 4095;
			int base_addr = readRegisterAlignPC(Rn);
			int offset_addr;
			if(U) offset_addr = base_addr + offset;
			else offset_addr = base_addr - offset;
			int address = P ? offset_addr : base_addr;
			int value;
			if(isLoad) {
				if(isByte) value = instructionReadByte(address, unprivileged ? false : isPrivileged()) & 0xFF;
				else value = instructionReadWord(address, unprivileged ? false : isPrivileged());
				writeRegister(Rt, value);
			} else {
				value = readRegister(Rt);
				if(isByte) instructionWriteByte(address, (byte)value, unprivileged ? false : isPrivileged());
				else instructionWriteWord(address, value, unprivileged ? false : isPrivileged());
			}
			if(writeback) writeRegister(Rn, offset_addr);
			return;
		}
		throw new UndefinedException();
	}
        
	private void executeARMPage45(int iword) throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {
		/* Branch, branch with link, and block data transfer (A5-214) */
		int op = (iword >> 20) & 63;
		if(op >= 32) {
			/* B, BL (A8-334, A8-348) */
			boolean link = (op & 16) != 0;
			int imm32 = iword << 8 >> 6;
			if(link) writeLR(readPC()-4);
			branch(readPC()+imm32);
			return;
		}
        /* LDMDA/LDMFA (A8-400) */
        /* LDM/LDMIA/LDMFD (ARM, A8-398) */
        /* LDMDB/LDMEA (A8-402) */
        /* LDMIB/LDMED (A8-404) */
        /* STMDA/STMED (A8-666) */
        /* STM/STMIA/STMEA (A8-664) */
        /* STMDB/STMFD (A8-668) */
        /* STMIB/STMFA (A8-670) */
        /* POP (ARM, A8-536) */
        /* PUSH (A8-538) */
		boolean isLoad = (op & 1) != 0;
		boolean W = (op & 2) != 0;
		boolean userReg = (op & 4) != 0; // TODO: userReg
		boolean increment = (op & 8) != 0;
		boolean before = (op & 16) != 0;
		int Rn = (iword >> 16) & 15;
		int base_addr = readRegisterAlignPC(Rn);
		int register_list = iword & 65535;
		int register_count = Integer.bitCount(register_list);
		// System.out.printf("%s%s%s r%d%s, {%04X}\n", isLoad?"LDM":"STM", increment?"I":"D", before?"B":"A", Rn, W?"!":"", register_list);
		if(!increment) base_addr -= 4 * register_count;
		int addr = base_addr;
		if(increment == before) addr += 4;
		for(int n = 0; n < 16; n++) {
			if((register_list & (1<<n)) != 0) {
				if(isLoad) writeRegister(n, instructionReadWord(addr));
				else instructionWriteWord(addr, readRegister(n));
				addr += 4;
			}
		}
		if(increment) base_addr += 4 * register_count;
		if(W) writeRegister(Rn, base_addr);
	}
        
	private void executeARMPage67(int iword, boolean unconditional) throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {
		/* Coprocessor instructions, and Supervisor Call (A5-215) */
		/* BX (A8-352) */
		if((iword & 0x0FFFFFF0) == 0x012FFF10) {
			int Rm = iword & 15;
			interworkingBranch(readRegister(Rm));
			return;
		}
		int op1 = (iword >> 20) & 63;
		if((op1 & 62) == 0) throw new UndefinedException();
		else if((op1 & 48) == 48) {
			if(unconditional) throw new UndefinedException();
			/* SVC (previously known as SWI, A8-720) */
			performSVC();
			return;
		}
		int coproc = (iword >> 8) & 15;
		/* TODO: throw UndefinedException when a coprocessor is masked out */
		Coprocessor cop = coprocessors[coproc];
		if(cop == null) throw new UndefinedException();
		else cop.executeInstruction(unconditional, iword);
	}
        
	private void executeARMUnconditional(int iword) throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {
		/* Unconditional instructions (A5-216) */
		switch((iword >> 26) & 3) {
		case 0: case 1:
			/* TODO: Memory hints, Advanced SIMD instructions, and miscellaneous instructions (A5-217) */
			int op1 = (iword >> 20) & 127;
			int op2 = (iword >> 4) & 15;
			int Rn = (iword >> 16) & 15;
			switch(op1) {
			case 16:
				if((Rn&1) == 0) {
					if((op2&2) == 0) {
						/* CPS (B9-1980) */
						if(!mode.privileged) return; // act as NOP
						switch(Rn&12) {
						case 8:
							cpsr = cpsr | (iword & 0x1C0);
							break;
						case 12:
							cpsr = cpsr & (~0 ^ (iword & 0x1C0));
							break;
						}
						if((Rn&2) == 2) {
							setProcessorMode(iword & 0x1F);
						}
						return;
					}
				} else {
					if(op2 == 0) {
						/* SETEND (A8-604) */
						cpsr &= ~(1<<CPSR_BIT_E);
						cpsr |= iword&(1<<CPSR_BIT_E);
						return;
					}
				}
				break;
			case 18:
				if(op2 == 7) {
					/* Unpredictable? Why would you SPECIFICALLY encode Unpredictable?!!?! */
				}
				break;
			case 64:
			case 66:
			case 68:
			case 70:
			case 72:
			case 74:
			case 76:
			case 78:
				/* Advanced SIMD element or structure load/store instructions (A7-275) */
				throw new UnimplementedInstructionException(iword, "A7-275");
			case 97:
			case 105:
				/* Unallocated memory hint (treat as NOP) */
				if((op2&1) == 0) return;
			case 65:
			case 73:
				/* Unallocated memory hint (treat as NOP) */
				return;
			case 69:
			case 77:
				/* Preload Instruction (A8-530) */
				/* TODO: When MMU is implemented, preload the page table cache */
				/* TODO: When JIT is implemented, discard the instruction cace */
				return;
			/* 0b100xx11 = unpredictable */
			case 81:
			case 85:
			case 89:
			case 93:
				/* PLD, PLDW (A8-524) -- preload hints are architecturally NOPs */
				/* TODO: When MMU is implemented, preload the page table cache */
				return;
			case 87:
				switch(op2) {
				case 1:
					/* CLREX (A8-360) */
					/* We have no multiprocessing, so this is a no-op */
					return;
				case 4:
					/* DSB (A8-380) */
					/* We have no multiprocessing, so this is a no-op */
					return;
				case 5:
					/* DMB (A8-378) */
					/* We have no multiprocessing, so this is a no-op */
					return;
				case 6:
					/* ISB (A8-389) */
					/* TODO: When MMU / JIT are implemented, this will be important */
					return;
				}
				break;
			case 101:
			case 109:
				if((op2 & 1) == 0) {
					/* PLI (A8-532) -- preload hint, architecturally a NOP */
					return;
				}
				break;
			case 113:
			case 117:
			case 121:
			case 125:
				if((op2 & 1) == 0) {
					/* PLD (A8-528) -- preload hint, architecturally a NOP */
					return;
				}
				break;
			case 127:
				if(op2 == 15) {
					/* Permanently UNDEFINED */
					throw new UndefinedException();
				}
			default:
				if((op1 & 96) == 32) {
					/* Advanced SIMD data-processing intructions (A7-261) */
					throw new UnimplementedInstructionException(iword, "A7-261");
				}
			}
			break;
		case 2:
			if(((iword >> 25) & 1) == 0) {
				int op1ish = (iword >> 20) & 31;
				if((op1ish & 5) == 4)
					/* SRS (ARM, B9-2006) */
					throw new UnimplementedInstructionException(iword, "SRS");
				else if((op1ish & 5) == 1) {
					/* RFE (ARM, A8-568, B9-2000) */
					if(!isPrivileged()) throw new UndefinedException();
					boolean P = ((iword >> 24) & 1) != 0;
					boolean U = ((iword >> 23) & 1) != 0;
					boolean W = ((iword >> 21) & 1) != 0;
					int Rn_real = (iword >> 16) & 15;
					boolean writeback = W;
					boolean wordhigher = (P == U);
					int base_addr = readRegisterAlignPC(Rn_real);
					int offset_addr;
					if(wordhigher) offset_addr = base_addr + 4;
					else offset_addr = base_addr;
					int address = P ? offset_addr : base_addr;
					writePC(instructionReadWord(address+4, isPrivileged()));
					instrWriteCurCPSR(instructionReadWord(address+4, isPrivileged()), 0xF, true);
					if(writeback) {
						if(U) writeRegister(Rn_real, base_addr + 8);
						else writeRegister(Rn_real, base_addr - 8);
					}
					return;
				}
			} else {
				/* BLX (A8-348) */
				int imm32 = (iword << 8 >> 6) | (iword << 7 >> 7) | 1;
				writeLR(readPC()-4);
				// always switches instruction sets; set the low bit to achieve Thumb enlightenment
				interworkingBranch((readPC()&~3)+imm32);
				return;
			}
			break;
		case 3:
			executeARMPage67(iword, true);
			return;
		}
		/* Surface the offending instruction so unsupported unconditional
		 * opcodes (cond=1111) can be identified from a boot trace. */
		throw new FatalException(String.format(
				"Undefined unconditional instruction at pc=0x%08X: 0x%08X (op1=0x%02X op2=0x%02X)",
				(pc - 4) & 0xFFFFFFFF, iword, (iword >> 20) & 127, (iword >> 4) & 15));
	}
        
	// package-visible for test invocation
	void executeARM(int iword) throws BusErrorException, AlignmentException, UndefinedException, EscapeRetryException, EscapeCompleteException {
		int condition = (iword >> 28) & 15;
		if(condition != 15) {
                    /* condition codes (A5-288) */
                    boolean execute = true;
                    switch(condition >> 1) {
			case 0: execute = conditionZ(); break;
			case 1: execute = conditionC(); break;
			case 2: execute = conditionN(); break;
			case 3: execute = conditionV(); break;
			case 4: execute = conditionC() && !conditionZ(); break;
			case 5: execute = conditionN() == conditionV(); break;
			case 6: execute = conditionZ() == false && conditionN() == conditionV(); break;
			/* case 7: execute = true; */
                    }
                    if((condition & 1) != 0) execute = !execute;
                    if(!execute) return;
                    switch((iword >> 25) & 7) {
			case 0:
				executeARMPage0(iword);
				break;
			case 1:
				executeARMPage1(iword);
				break;
			case 2: case 3:
				executeARMPage23(iword);
				break;
			case 4: case 5:
				executeARMPage45(iword);
				break;
			case 6:
			case 7:
				executeARMPage67(iword, false);
                    }
		}
		else executeARMUnconditional(iword);
	}
        
	private void performSVC() { traceException("SVC", EXCEPTION_VECTOR_SUPERVISOR_CALL, pc - 4); generateException(ProcessorMode.SUPERVISOR, (1 << CPSR_BIT_I), EXCEPTION_VECTOR_SUPERVISOR_CALL, isThumb() ? pc - 2 : pc - 4); }
	private void generateUndefinedException() { traceException("UNDEFINED", EXCEPTION_VECTOR_UNDEFINED, pc); generateException(ProcessorMode.UNDEFINED, (1 << CPSR_BIT_I), EXCEPTION_VECTOR_UNDEFINED, pc); }
	private void generatePrefetchAbortException() { traceException("PREFETCH_ABORT", EXCEPTION_VECTOR_PREFETCH_ABORT, pc); generateException(ProcessorMode.ABORT, (1 << CPSR_BIT_I) | (1 << CPSR_BIT_A), EXCEPTION_VECTOR_PREFETCH_ABORT, pc); }
	private void generateDataAbortException() { traceException("DATA_ABORT", EXCEPTION_VECTOR_DATA_ABORT, pc + 8); generateException(ProcessorMode.ABORT, (1 << CPSR_BIT_I) | (1 << CPSR_BIT_A), EXCEPTION_VECTOR_DATA_ABORT, pc + 8); }
	private void generateIRQException() { traceException("IRQ", EXCEPTION_VECTOR_IRQ, pc + 4); generateException(ProcessorMode.IRQ, (1 << CPSR_BIT_I) | (1 << CPSR_BIT_A), EXCEPTION_VECTOR_IRQ, pc + 4); }
	private void generateFIQException() { traceException("FIQ", EXCEPTION_VECTOR_FIQ, pc + 4); generateException(ProcessorMode.FIQ, (1 << CPSR_BIT_I) | (1 << CPSR_BIT_A) | (1 << CPSR_BIT_F), EXCEPTION_VECTOR_FIQ, pc + 4); }
	private void generateException(ProcessorMode targetMode, int interruptMask, int vector, int preferredReturn) {
		enterProcessorModeByException(targetMode);
		lr[cur_lr] = preferredReturn;
		cpsr |= interruptMask;
		/* zero J/E/T/IT<7:0> */
		cpsr &= ~((1 << CPSR_BIT_J) | (1 << CPSR_BIT_E) | (1 << CPSR_BIT_T) | (CPSR_MASK_ITLO << CPSR_SHIFT_ITLO) | (CPSR_MASK_ITHI << CPSR_SHIFT_ITHI));
		if((cp15.SCTLR & (1 << CP15.SCTLR_BIT_TE)) != 0) cpsr |= (1 << CPSR_BIT_T);
		else cpsr &= ~(1 << CPSR_BIT_T);
		if((cp15.SCTLR & (1 << CP15.SCTLR_BIT_EE)) != 0) cpsr |= (1 << CPSR_BIT_E);
		else cpsr &= ~(1 << CPSR_BIT_E);
		branch(getInterruptVector(vector));
	}
        
        @Override
        public void reset(){
            reset(false, false, false);
        }
        
	/* B1-1206 */
	/**
	 * Reset the CPU. This must be called at least once before any execution occurs.
	 * @param thumb_exceptions Whether the TE bit in SCTLR is initially set. (i.e. whether the exception vectors are Thumb code rather than ARM code)
	 * @param big_endian Whether the EE bit in SCTLR is initially set. (i.e. whether exceptions begin execution in big-endian mode)
	 * @param high_vectors Whether the V bit in SCTLR is initially set. (i.e. whether the exception vectors are at 0xFFFFxxxx instead of 0x0000xxxx)
	 */
	public void reset(boolean thumb_exceptions, boolean big_endian, boolean high_vectors) {
		haveReset = true;
		cpsr = ProcessorMode.SUPERVISOR.modeRepresentation;
		// ResetControlRegisters()
		for(int n = 0; n < 8; ++n) {
			if(coprocessors[n] != null) coprocessors[n].reset();
		}
		cp15.reset(thumb_exceptions, big_endian, high_vectors);
		// TODO: for FP: FPEXC.EN = 0
		generateException(ProcessorMode.SUPERVISOR, (1 << CPSR_BIT_I) | (1 << CPSR_BIT_A) | (1 << CPSR_BIT_F), EXCEPTION_VECTOR_RESET, 0xDEADBEEF);
	}
	/*** INTERRUPTS ***/
	private boolean waitingForInterrupt = false;
	public boolean isWaitingForInterrupt() {
		return waitingForInterrupt;
	}
	private TreeSet<Object> irqs = new TreeSet<>();
	private TreeSet<Object> fiqs = new TreeSet<>();
	public boolean haveIRQ() { return !irqs.isEmpty(); }
	public boolean haveFIQ() { return !fiqs.isEmpty(); }
	/**
	 * TODO: document the interrupt functions
	 * @param who
	 */
	public void setIRQ(Object who) {
		irqs.add(who);
	}
	/**
	 * 
	 * @param who
	 */
	public void clearIRQ(Object who) {
		irqs.remove(who);
	}
	/**
	 * 
	 * @param who
	 */
	public void setFIQ(Object who) {
		fiqs.add(who);
	}
	/**
	 * 
	 * @param who
	 */
	public void clearFIQ(Object who) {
		fiqs.remove(who);
	}
	/*** DEBUGGING ***/
	private boolean exceptionDebugMode = false;
	private boolean debugDumpMode = false;
	/**
	 * This mode defaults to false. When true, exceptions are thrown to Java rather than processed by the emulated CPU.
	 * @param nu The new mode.
	 */
	public void setExceptionDebugMode(boolean nu) { exceptionDebugMode = nu; }
	/**
	 * This mode defaults to false. When true, DBG #xxx instructions will result in a register dump to System.err.
	 * @param nu The new mode.
	 */
	public void setDebugDumpMode(boolean nu) { debugDumpMode = nu; }
	static final String[] regnames = new String[]{"r0", "r1", "r2", "r3", "r4", "r5", "r6", "r7", "r8", "r9", "r10", "r11", "r12", "sp", "lr", "pc"};
	static final String[] banked_states = new String[]{};
	private String toBinary32(int in) {
		char out[] = new char[32];
		for(int n = 0; n < 32; ++n) {
			out[n] = (((in) >> (31-n)) & 1) != 0 ? '1' : '0';
		}
		return String.copyValueOf(out);
	}
	public void dumpState(PrintStream out) {
		// modified to use only println to be friendlier to Minecraft's logging diversion
		out.println(String.format("The running instruction would be (roughly) %08X", pc));
		out.println("Registers:");
		String line = null;
		for(int n = 0; n < 16; ++n) {
			if(n % 4 == 0) line = " ";
			line = line + String.format("%3s: %08X  ", regnames[n], readRegister(n));
			if(n % 4 == 3) out.println(line);
		}
		out.println("CPSR:");
		out.println("  NZCVQitJ....<ge><.it.>EAIFT<.m.>");
		out.println("  " + toBinary32(readCPSR()));
	}
	public void dumpExtraState(PrintStream out) {
		out.println("Banked Registers:");
		out.println("  <MODE> <..SP..> NZCVQitJ....<ge><.it.>EAIFT<.m.>");
		for(ProcessorMode mode : ProcessorMode.values()) {
			if(mode.spsrIndex >= 0){
				out.printf("  %6.6s %08X %s\n", mode.toString(), sp[mode.spIndex], toBinary32(spsr[mode.spsrIndex]));
                        } else {
				out.printf("  %6.6s %08X xxxxxxxxxxxxxxxxxxxxxxxxxxxxxxxx\n", mode.toString(), sp[mode.spIndex]);
                        }
		}
	}
	public Coprocessor getCoprocessor(int id){
		return coprocessors[id];
	}
	private int saturateClamp(int x, int min, int max) {
		if(x < min) {
			cpsr |= 1 << CPSR_BIT_Q;
			return min;
		} else if(x > max) {
			cpsr |= 1 << CPSR_BIT_Q;
			return max;
		} else return x;
	}
	private int extendByte16(int value, int rotation, boolean unsigned) {
		int rotated = Integer.rotateRight(value, rotation);
		int lo, hi;
		if(unsigned) {
			lo = rotated & 0xFF;
			hi = (rotated >>> 16) & 0xFF;
		} else {
			lo = (int)(byte)rotated & 0xFFFF;
			hi = (int)(byte)(rotated >> 16) & 0xFFFF;
		}
		return (lo & 0xFFFF) | (hi << 16);
	}
	private int addPackedHalfwords(int a, int b) {
		int lo = ((a & 0xFFFF) + (b & 0xFFFF)) & 0xFFFF;
		int hi = (((a >>> 16) & 0xFFFF) + ((b >>> 16) & 0xFFFF)) & 0xFFFF;
		return lo | (hi << 16);
	}
	private int saturateSigned(int value, int satImm) {
		long min = -(1L << satImm);
		long max = (1L << satImm) - 1;
		if(value < min) {
			cpsr |= 1 << CPSR_BIT_Q;
			return (int)min;
		}
		if(value > max) {
			cpsr |= 1 << CPSR_BIT_Q;
			return (int)max;
		}
		return value;
	}
	private int saturateUnsigned(int value, int satImm) {
		long max = (1L << satImm) - 1;
		if(value < 0) {
			cpsr |= 1 << CPSR_BIT_Q;
			return 0;
		}
		if(value > max) {
			cpsr |= 1 << CPSR_BIT_Q;
			return (int)max;
		}
		return value;
	}
	private void setGE(int bit, boolean value) {
		int mask = 1 << (CPSR_SHIFT_GE + bit);
		if(value) cpsr |= mask;
		else cpsr &= ~mask;
	}
}
/* Note to self: Exception return forms of the data-processing instructions are noted on B4-1613 */
