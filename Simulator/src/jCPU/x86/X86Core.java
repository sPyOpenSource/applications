package jCPU.x86;

import jCPU.InterruptStatistic;
import jCPU.iCPU;
import jCPU.CallListener;
import jCPU.Peripheral;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public class X86Core implements iCPU
{
    /**
     * Memory needed by the full jxcore image.  Its initial stack lives around
     * 0x11700000; with only 256 MB those accesses silently fell outside the
     * mapped array, corrupting call frames and trapping on a bogus NULL target.
     */
    public static final int DEFAULT_MEMORY_SIZE = 512 * 1024 * 1024;

    /* ---------------- 32-bit register indices (legacy) ---------------- */
    public static final int REG_EAX = 0;
    public static final int REG_ECX = 1;
    public static final int REG_EDX = 2;
    public static final int REG_EBX = 3;
    public static final int REG_ESP = 4;
    public static final int REG_EBP = 5;
    public static final int REG_ESI = 6;
    public static final int REG_EDI = 7;

    /* ---------------- 64-bit register indices (long mode) ---------------- */
    public static final int REG_RAX = 8;
    public static final int REG_RCX = 9;
    public static final int REG_RDX = 10;
    public static final int REG_RBX = 11;
    public static final int REG_RSP = 12;
    public static final int REG_RBP = 13;
    public static final int REG_RSI = 14;
    public static final int REG_RDI = 15;
    public static final int REG_R8  = 16;
    public static final int REG_R9  = 17;
    public static final int REG_R10 = 18;
    public static final int REG_R11 = 19;
    public static final int REG_R12 = 20;
    public static final int REG_R13 = 21;
    public static final int REG_R14 = 22;
    public static final int REG_R15 = 23;

    public static final int REG_COUNT_32 = 8;
    public static final int REG_COUNT_64 = 24;

    /* Virtual register base (used by NASM assembler/evaluator). */
    public static final int REG_VIRTUAL_BASE = 100;
    public static final int REG_VIRTUAL_COUNT = 32;

    /* ---------------- segment registers (real-mode / unreal-mode) ---------------- */
    public static final int SEG_ES = 0;
    public static final int SEG_CS = 1;
    public static final int SEG_SS = 2;
    public static final int SEG_DS = 3;
    public static final int SEG_FS = 4;
    public static final int SEG_GS = 5;
    public static final int SEG_COUNT = 6;

    public static final int FLAG_CF = 0;
    public static final int FLAG_PF = 2;
    public static final int FLAG_AF = 4;
    public static final int FLAG_ZF = 6;
    public static final int FLAG_SF = 7;
    public static final int FLAG_DF = 10;
    public static final int FLAG_OF = 11;
    public static final int FLAG_IF = 9;
    public static final int FLAG_RF = 16;

    /* RAX..R15 live in regs64[REG_RAX..REG_R15]; the 32-bit registers
     * EAX..EDI are their low halves, so there is one copy of each value. */
    private final long[] regs64 = new long[REG_COUNT_64];
    private final int[] regsVirtual = new int[REG_VIRTUAL_COUNT];
    private final long[] mmRegs = new long[8];
    /* XMM0..XMM15 as 16 pairs of 64-bit halves: the low half at even indices.
     * The x87 stack holds eight reals; x87Top names the register on top. */
    private final long[] xmmRegs = new long[32];
    private final double[] x87Regs = new double[8];
    private int x87Top;
    private int x87Status;                    // condition flags; TOP is derived from x87Top
    private int x87Control = 0x037F;          // rounding control in bits 10..11
    private long rflags64 = 0;
    private final int memSize;
    private final byte[] memory;                // direct-mapped memory of memSize bytes
    private final Map<Integer, Peripheral> ioPorts = new HashMap<>();
    private iExecutor executor;
    private int pc32 = 0;
    private long rip64 = 0;
    private boolean longMode = false;
    private volatile boolean stopRequested;
    private java.util.function.IntConsumer vgaMemWrite;

    /* Real-mode segment selectors and their cached linear bases.  The cached
     * base is kept even after the CPU returns to real mode, which models the
     * "unreal mode" trick used by many boot loaders. */
    private final int[] segSelector = new int[SEG_COUNT];
    private final int[] segBase = new int[SEG_COUNT];
    private boolean protectedMode;
    private boolean codeSize32;
    private long gdtBase;
    private int gdtLimit;

    public int getSegSelector(int seg) { return segSelector[seg]; }
    public void setSegSelector(int seg, int selector) { segSelector[seg] = selector & 0xFFFF; }
    public int getSegBase(int seg) { return segBase[seg]; }
    /** The full 32-bit base is kept; real-mode addressing masks it to 24 bits. */
    public void setSegBase(int seg, int base) { segBase[seg] = base; }

    /** Linear address for {@code segment:offset} using the cached segment base. */
    public int segmentAddress(int seg, int offset) {
        return (segBase[seg] + (offset & 0xFFFF)) & 0xFFFFFF;
    }

    /** Linear address for a 32-bit offset inside a segment. */
    public int segmentAddress32(int seg, int offset) {
        return (segBase[seg] + offset) & 0xFFFFFF;
    }

    public boolean isProtectedMode() { return protectedMode; }
    public void setProtectedMode(boolean value) {
        protectedMode = value;
        cr0 = value ? cr0 | CR0_PE : cr0 & ~CR0_PE;
        // Real mode always defaults to 16-bit code, whatever segment
        // descriptor was in use before leaving protected mode.
        if (!value) codeSize32 = false;
    }

    /** Default operand/address size of the current code segment (D bit). */
    public boolean isCodeSize32() { return codeSize32; }
    public void setCodeSize32(boolean value) { codeSize32 = value; }

    public int getGdtBase() { return (int) gdtBase; }
    public long getGdtBase64() { return gdtBase; }
    public int getGdtLimit() { return gdtLimit; }
    public void setGdt(long base, int limit) { gdtBase = base; gdtLimit = limit & 0xFFFF; }

    /* Control registers, EFER and the IDT register, as used by the x86-64
     * executor (X86Amd64).  Paging is not translated: code that turns it on
     * relies on an identity mapping, as UEFI firmware provides. */
    public static final long CR0_PE = 1L;
    public static final long CR0_PG = 1L << 31;
    public static final long CR4_PAE = 1L << 5;
    public static final int MSR_EFER = 0xC0000080;
    public static final long EFER_LME = 1L << 8;
    public static final long EFER_LMA = 1L << 10;

    private long cr0, cr2, cr3, cr4, efer;
    private long idtBase;
    private int idtLimit;
    /* L bit of the code segment: 64-bit code while long mode is active. */
    private boolean codeLong;

    public long getCr0() { return cr0; }
    /** CR0.PE also sets {@link #isProtectedMode()}. */
    public void setCr0(long value) {
        cr0 = value & 0xFFFFFFFFL;
        protectedMode = (value & CR0_PE) != 0;
    }
    public long getCr2() { return cr2; }
    public void setCr2(long value) { cr2 = value; }
    public long getCr3() { return cr3; }
    public void setCr3(long value) { cr3 = value; }
    public long getCr4() { return cr4; }
    public void setCr4(long value) { cr4 = value & 0xFFFFFFFFL; }
    public long getEfer() { return efer; }
    /** EFER.LMA decides {@link #isLongMode()}. */
    public void setEfer(long value) {
        efer = value;
        longMode = (value & EFER_LMA) != 0;
    }

    public long getIdtBase() { return idtBase; }
    public int getIdtLimit() { return idtLimit; }
    public void setIdt(long base, int limit) { idtBase = base; idtLimit = limit & 0xFFFF; }

    /* Debug registers DR0..DR7.  DR4 and DR5 are DR6 and DR7, as with CR4.DE clear. */
    private final long[] debugRegs = new long[8];
    private boolean breakpointsEnabled;
    /* Length in bytes for the LEN field of DR7. */
    private static final int[] BREAKPOINT_LEN = { 1, 2, 8, 4 };

    public long getDebugReg(int n) { return debugRegs[n]; }
    public void setDebugReg(int n, long value) {
        debugRegs[n] = value;
        updateBreakpoints();
    }
    /** Whether DR7 enables any breakpoint. */
    public boolean hasBreakpoints() { return breakpointsEnabled; }

    /*
     * DR7 decoded when a debug register changes, so the executor's checks on
     * every instruction and memory access stay cheap: whether any enabled
     * breakpoint is an instruction or a data one, and the smallest range
     * [dataLow, dataHigh) that holds every data breakpoint.
     */
    private boolean execBreakpoints;
    /* Per slot: the address of an enabled instruction breakpoint, else -1. */
    private final long[] execAddr = { -1, -1, -1, -1 };
    private boolean dataBreakpoints;
    private long dataLow = Long.MAX_VALUE;
    private long dataHigh = Long.MIN_VALUE;

    private void updateBreakpoints() {
        long dr7 = debugRegs[7];
        breakpointsEnabled = (dr7 & 0xFF) != 0;
        execBreakpoints = false;
        dataBreakpoints = false;
        dataLow = Long.MAX_VALUE;
        dataHigh = Long.MIN_VALUE;
        java.util.Arrays.fill(execAddr, -1);
        for (int i = 0; i < 4; i++) {
            if (((dr7 >>> (2 * i)) & 3) == 0) {
                continue;
            }
            int rw = (int) (dr7 >>> (16 + 4 * i)) & 3;
            if (rw == 0) {
                execBreakpoints = true;
                execAddr[i] = debugRegs[i];
            } else if (rw == 1 || rw == 3) {
                int len = BREAKPOINT_LEN[(int) (dr7 >>> (18 + 4 * i)) & 3];
                long start = debugRegs[i] & -len;
                dataBreakpoints = true;
                dataLow = Math.min(dataLow, start);
                dataHigh = Math.max(dataHigh, start + len);
            }
        }
    }

    /** Whether an enabled breakpoint watches instruction fetches. */
    public boolean hasExecBreakpoints() { return execBreakpoints; }
    /** Whether an enabled breakpoint watches data accesses. */
    public boolean hasDataBreakpoints() { return dataBreakpoints; }
    /** False when an access cannot touch any data breakpoint; true means check with {@link #breakpointHit}. */
    public boolean mayHitDataBreakpoint(long addr, int size) {
        return addr < dataHigh && dataLow < addr + size;
    }

    /** Kinds of access for {@link #breakpointHit}. */
    public static final int ACCESS_EXECUTE = 0, ACCESS_WRITE = 1, ACCESS_READ = 2;

    /**
     * The number of the first enabled breakpoint in DR0..DR3 that an access
     * hits, or -1.  An instruction breakpoint matches the address of the
     * instruction; a data breakpoint matches any byte of the access.
     */
    public int breakpointHit(long addr, int size, int access) {
        if (access == ACCESS_EXECUTE) {             // once per instruction while one is set
            long[] e = execAddr;
            return e[0] == addr ? 0 : e[1] == addr ? 1 : e[2] == addr ? 2 : e[3] == addr ? 3 : -1;
        }
        long dr7 = debugRegs[7];
        for (int i = 0; i < 4; i++) {
            if (((dr7 >>> (2 * i)) & 3) == 0) {
                continue;
            }
            int rw = (int) (dr7 >>> (16 + 4 * i)) & 3;     // 0 execute, 1 write, 3 read/write
            if (access == ACCESS_EXECUTE) {
                if (rw == 0 && addr == debugRegs[i]) {
                    return i;
                }
            } else if (rw == 3 || (rw == 1 && access == ACCESS_WRITE)) {
                int len = BREAKPOINT_LEN[(int) (dr7 >>> (18 + 4 * i)) & 3];
                long start = debugRegs[i] & -len;
                if (addr < start + len && start < addr + size) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** L bit of the code segment descriptor. */
    public boolean isCodeLong() { return codeLong; }
    public void setCodeLong(boolean value) { codeLong = value; }

    /**
     * State in which UEFI firmware starts an x64 application: protected mode
     * with paging, long mode active, 64-bit code segment.
     */
    private void enterLongMode() {
        cr0 = 0x80010033L;                          // PE, MP, ET, NE, WP, PG
        cr4 = CR4_PAE;
        efer = EFER_LME | EFER_LMA;
        protectedMode = true;
        codeSize32 = false;
        codeLong = true;
    }

    /**
     * Flat 32-bit protected mode without paging, as a Multiboot loader
     * leaves the CPU: every segment has base 0, code and stack are 32-bit.
     */
    public void enterProtectedMode32() {
        cr0 = CR0_PE | (1L << 4);                   // PE, ET
        cr4 = 0;
        efer = 0;
        longMode = false;
        protectedMode = true;
        codeSize32 = true;
        codeLong = false;
        for (int i = 0; i < SEG_COUNT; i++) {
            segBase[i] = 0;
        }
    }

    public void setVgaMemWrite(java.util.function.IntConsumer handler) { this.vgaMemWrite = handler; }

    public interface iExecutor {
        int step(X86Core core) throws Exception;
        String getDecodeAt(X86Core core, int pc);
    }

    /** BIOS interrupt handler, invoked for the {@code int} instruction. */
    public interface IntHandler {
        void handleInt(X86Core core, int vector);
    }

    private IntHandler intHandler;

    /** Interrupt statistics delivered through {@link #handleInt}, in delivery
     *  order.  Used by the GUI Tools -> Interrupt view. */
    private final ArrayList<InterruptStatistic> interruptStatistics = new ArrayList<>();
    private final HashMap<Integer, InterruptStatistic> interruptIndex = new HashMap<>();

    public void setIntHandler(IntHandler handler) { this.intHandler = handler; }

    /**
     * Invoke the installed interrupt handler for the given vector.  No-op when
     * no handler is installed.
     */
    public void handleInt(int vector) {
        if (intHandler != null) intHandler.handleInt(this, vector);
        recordInterrupt(vector);
    }

    /** Returns the number of distinct interrupt vectors delivered so far. */
    public int getInterruptCount() {
        return interruptStatistics.size();
    }

    /** Returns the {@code i}-th interrupt statistic, in delivery order. */
    public InterruptStatistic getInterruptAt(int i) {
        if (i >= 0 && i < interruptStatistics.size()) {
            return interruptStatistics.get(i);
        }
        return null;
    }

    /**
     * Firmware written in Java: called when execution reaches an address in
     * the trap range, instead of decoding the bytes there.  The handler is
     * responsible for setting the next RIP (e.g. by popping a return address).
     */
    public interface FirmwareTrap {
        void call(X86Core core, long address) throws Exception;
    }

    private FirmwareTrap firmwareTrap;
    private long trapStart;
    private long trapEnd;

    public void setFirmwareTrap(long start, long end, FirmwareTrap trap) {
        this.trapStart = start;
        this.trapEnd = end;
        this.firmwareTrap = trap;
    }

    /** Run the firmware trap if {@code rip} is in its range; true when it ran. */
    public boolean firmwareTrap(long rip) throws Exception {
        if (firmwareTrap == null || rip < trapStart || rip >= trapEnd) {
            return false;
        }
        firmwareTrap.call(this, rip);
        return true;
    }

    /**
     * Time stamp counter: one tick per instruction, plus whatever firmware
     * adds when it waits (e.g. Stall).  Read by RDTSC; the PIT runs from it.
     * Its nominal rate is {@link #TSC_HZ}, i.e. one instruction takes 10 ns.
     */
    private long timestampCounter;
    public static final long TSC_HZ = 100_000_000;

    public long getTimestampCounter() { return timestampCounter; }
    public void addTimestampCounter(long ticks) { timestampCounter += ticks; }

    /* ---------------- hardware interrupts ---------------- */

    /** The interrupt controller (8259 PIC) that devices raise their IRQ lines on. */
    public interface InterruptController {
        /** INTA: the vector of the highest-priority pending request, now in service; -1 if none. */
        int acknowledge();
    }

    /** A device that wants to run at a given time stamp counter value (the PIT). */
    public interface TimerSource {
        void timerDue(X86Core core);
    }

    private InterruptController interruptController;
    /* Set by the controller when it has a request for the CPU; read before every instruction. */
    private volatile boolean interruptPending;
    /* After HLT, until an interrupt arrives. */
    private boolean halted;
    private TimerSource timerSource;
    private long timerDue = Long.MAX_VALUE;

    public void setInterruptController(InterruptController c) { interruptController = c; }
    public InterruptController getInterruptController() { return interruptController; }
    public void setInterruptPending(boolean pending) { interruptPending = pending; }
    public boolean isInterruptPending() { return interruptPending; }

    /** INTA cycle: the vector to deliver, or -1 if the request went away. */
    public int acknowledgeInterrupt() {
        return interruptController == null ? -1 : interruptController.acknowledge();
    }

    public boolean isHalted() { return halted; }
    public void setHalted(boolean halted) { this.halted = halted; }

    /** Call {@code source} once the time stamp counter reaches {@code dueTsc}; MAX_VALUE cancels. */
    public void scheduleTimer(TimerSource source, long dueTsc) {
        timerSource = source;
        timerDue = dueTsc;
    }

    /** When the next timer event is due, or Long.MAX_VALUE. */
    public long getTimerDue() { return timerDue; }

    /** Run a timer event that is due. */
    public void checkTimer() {
        if (timestampCounter >= timerDue) {
            timerDue = Long.MAX_VALUE;
            timerSource.timerDue(this);
        }
    }

    /** Count an interrupt in the statistics, without running the INT hook. */
    /* Interrupts delivered so far; lets step over notice one taken in place of an instruction. */
    private long interruptsDelivered;

    public void recordInterrupt(int vector) {
        interruptsDelivered++;
        InterruptStatistic stat = interruptIndex.get(vector);
        if (stat == null) {
            stat = new InterruptStatistic(null, "INT 0x" + Integer.toHexString(vector).toUpperCase());
            interruptIndex.put(vector, stat);
            interruptStatistics.add(stat);
        }
        stat.incCounter();
    }

    public X86Core(int memSize) {
        this.memSize = memSize;
        this.memory = new byte[memSize];
        reset();
    }

    @Override
    public void reset() {
        for (int i = 0; i < REG_COUNT_64; i++) {
            regs64[i] = 0;
        }
        for (int i = 0; i < REG_VIRTUAL_COUNT; i++) {
            regsVirtual[i] = 0;
        }
        for (int i = 0; i < mmRegs.length; i++) {
            mmRegs[i] = 0;
        }
        java.util.Arrays.fill(xmmRegs, 0L);
        java.util.Arrays.fill(x87Regs, 0.0);
        x87Top = 0;
        x87Status = 0;
        x87Control = 0x037F;
        rflags64 = 0;
        pc32 = 0;
        rip64 = 0;
        longMode = false;
        for (int i = 0; i < SEG_COUNT; i++) {
            segSelector[i] = 0;
            segBase[i] = 0;
        }
        protectedMode = false;
        codeSize32 = false;
        gdtBase = 0;
        gdtLimit = 0;
        cr0 = cr2 = cr3 = cr4 = efer = 0;
        idtBase = 0;
        idtLimit = 0;
        halted = false;
        codeLong = false;
        java.util.Arrays.fill(debugRegs, 0);
        debugRegs[6] = 0xFFFF0FF0L;
        debugRegs[7] = 0x400;
        updateBreakpoints();
        regs64[REG_RSP] = memSize;
    }

    /* ---------------- register access ---------------- */

    /* The 32-bit registers are the low halves of RAX..RDI.  A 32-bit write
     * clears the upper half as it does on the real CPU. */

    public void setReg(int reg, int value) {
        if (reg >= 0 && reg < REG_COUNT_32) {
            regs64[reg + REG_RAX] = value & 0xFFFFFFFFL;
        }
        if (longMode && reg >= REG_RAX && reg < REG_COUNT_64) {
            regs64[reg] = value & 0xFFFFFFFFL;
        }
        if (reg >= REG_VIRTUAL_BASE && reg < REG_VIRTUAL_BASE + REG_VIRTUAL_COUNT) {
            regsVirtual[reg - REG_VIRTUAL_BASE] = value;
        }
    }

    public int getReg(int reg) {
        if (reg >= 0 && reg < REG_COUNT_32) {
            return (int) regs64[reg + REG_RAX];
        }
        if (longMode && reg >= REG_RAX && reg < REG_COUNT_64) {
            return (int) regs64[reg];
        }
        if (reg >= REG_VIRTUAL_BASE && reg < REG_VIRTUAL_BASE + REG_VIRTUAL_COUNT) {
            return regsVirtual[reg - REG_VIRTUAL_BASE];
        }
        return 0;
    }

    public void setReg64(int reg, long value) {
        if (reg >= REG_RAX && reg < REG_COUNT_64) {
            regs64[reg] = value;
        } else if (reg >= 0 && reg < REG_COUNT_32) {
            regs64[reg + REG_RAX] = value & 0xFFFFFFFFL;
        }
    }

    public long getReg64(int reg) {
        if (reg >= REG_RAX && reg < REG_COUNT_64) {
            return regs64[reg];
        }
        if (reg >= 0 && reg < REG_COUNT_32) {
            return regs64[reg + REG_RAX] & 0xFFFFFFFFL;
        }
        return 0;
    }

    /**
     * RAX..R15 as an array indexed by REG_RAX + n, for the executor's hot
     * path: no range checks, and writes go straight to the register file.
     */
    long[] registerFile() {
        return regs64;
    }

    public long getMmReg(int index) { return mmRegs[index]; }
    public void setMmReg(int index, long value) { mmRegs[index] = value; }

    /* XMM state for the executor and the tests: each register is a low and a
     * high 64-bit half, the two halves of one 128-bit value. */
    long[] xmmFile() { return xmmRegs; }
    public long getXmmLow(int index) { return xmmRegs[2 * index]; }
    public long getXmmHigh(int index) { return xmmRegs[2 * index + 1]; }
    public void setXmmReg(int index, long low, long high) {
        xmmRegs[2 * index] = low;
        xmmRegs[2 * index + 1] = high;
    }

    /* The x87 stack: getX87(0) is the register on top of it.  The status word
     * keeps the condition flags; its TOP field follows x87Top. */
    double getX87(int index) { return x87Regs[(x87Top + index) & 7]; }
    void setX87(int index, double value) { x87Regs[(x87Top + index) & 7] = value; }
    void pushX87(double value) { x87Top = (x87Top - 1) & 7; x87Regs[x87Top] = value; }
    double popX87() { double v = x87Regs[x87Top]; x87Top = (x87Top + 1) & 7; return v; }
    void swapX87(int a, int b) {
        double v = x87Regs[(x87Top + a) & 7];
        x87Regs[(x87Top + a) & 7] = x87Regs[(x87Top + b) & 7];
        x87Regs[(x87Top + b) & 7] = v;
    }
    int getX87Status() { return x87Status | (x87Top << 11); }
    void setX87Status(int value) { x87Status = value & ~(0x7 << 11) & ~0x8000; }
    int getX87Control() { return x87Control; }
    void setX87Control(int value) { x87Control = value; }
    /** FINIT (DB E3): empty the x87 stack and clear the status word. */
    void resetX87() {
        java.util.Arrays.fill(x87Regs, 0.0);
        x87Top = 0;
        x87Status = 0;
        x87Control = 0x037F;
    }

    public void setFlag(int flag, boolean value) {
        if (value) {
            rflags64 |= (1L << flag);
        } else {
            rflags64 &= ~(1L << flag);
        }
    }

    public boolean getFlag(int flag) {
        return (rflags64 & (1L << flag)) != 0;
    }

    public long getRflags64() {
        return rflags64;
    }

    public void setRflags64(long rflags) {
        this.rflags64 = rflags;
    }

    /* ---------------- stack ---------------- */

    public void push32(int value) {
        int esp = (int) regs64[REG_RSP] - 4;
        writeMem32(esp, value);
        regs64[REG_RSP] = esp & 0xFFFFFFFFL;
    }

    public int pop32() {
        int esp = (int) regs64[REG_RSP];
        int value = readMem32(esp);
        regs64[REG_RSP] = (esp + 4) & 0xFFFFFFFFL;
        return value;
    }

    public void push64(long value) {
        regs64[REG_RSP] -= 8;
        writeMem64(regs64[REG_RSP], value);
    }

    public long pop64() {
        long value = readMem64(regs64[REG_RSP]);
        regs64[REG_RSP] += 8;
        return value;
    }

    /* ---------------- memory access ---------------- */

    /* Multi-byte accesses that lie wholly inside memory go through these
     * little-endian views (one bounds check, one load or store); accesses
     * that straddle the end of memory, or writes that touch the VGA text
     * buffer while a VGA hook is installed, fall back to byte accesses so
     * their behaviour is unchanged. */
    private static final java.lang.invoke.VarHandle SHORT_LE =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(short[].class, java.nio.ByteOrder.LITTLE_ENDIAN);
    private static final java.lang.invoke.VarHandle INT_LE =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(int[].class, java.nio.ByteOrder.LITTLE_ENDIAN);
    private static final java.lang.invoke.VarHandle LONG_LE =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(long[].class, java.nio.ByteOrder.LITTLE_ENDIAN);

    private static final int VGA_TEXT_START = 0xB8000;
    private static final int VGA_TEXT_END = 0xB8000 + 80 * 25 * 2;

    /* Whether a write of 'size' bytes at an in-range address can skip the VGA hook. */
    private boolean noVgaHook(long addr, int size) {
        return vgaMemWrite == null || addr + size <= VGA_TEXT_START || addr >= VGA_TEXT_END;
    }

    public int readMem8(int addr) {
        if (addr < 0 || addr >= memory.length) return 0;
        return memory[addr] & 0xFF;
    }

    public void writeMem8(int addr, int value) {
        if (addr >= 0 && addr < memory.length) {
            memory[addr] = (byte) value;
        }
        if (vgaMemWrite != null && addr >= VGA_TEXT_START && addr < VGA_TEXT_END) {
            vgaMemWrite.accept(addr);
        }
    }

    public int readMem16(int addr) {
        if (addr >= 0 && addr <= memory.length - 2) {
            return (short) SHORT_LE.get(memory, addr) & 0xFFFF;
        }
        int low = readMem8(addr);
        int high = readMem8(addr + 1);
        return (high << 8) | low;
    }

    public void writeMem16(int addr, int value) {
        if (addr >= 0 && addr <= memory.length - 2 && noVgaHook(addr, 2)) {
            SHORT_LE.set(memory, addr, (short) value);
            return;
        }
        writeMem8(addr, value & 0xFF);
        writeMem8(addr + 1, (value >> 8) & 0xFF);
    }

    public int readMem32(int addr) {
        if (addr >= 0 && addr <= memory.length - 4) {
            return (int) INT_LE.get(memory, addr);
        }
        int b0 = readMem8(addr);
        int b1 = readMem8(addr + 1);
        int b2 = readMem8(addr + 2);
        int b3 = readMem8(addr + 3);
        return (b3 << 24) | (b2 << 16) | (b1 << 8) | b0;
    }

    public void writeMem32(int addr, int value) {
        if (addr >= 0 && addr <= memory.length - 4 && noVgaHook(addr, 4)) {
            INT_LE.set(memory, addr, value);
            return;
        }
        writeMem8(addr, value & 0xFF);
        writeMem8(addr + 1, (value >> 8) & 0xFF);
        writeMem8(addr + 2, (value >> 16) & 0xFF);
        writeMem8(addr + 3, (value >> 24) & 0xFF);
    }

    /* Access by 64-bit address, for long mode.  An address outside the
     * mapped memory reads as 0 and ignores writes; it is never truncated
     * to a low address. */

    public int readMem8(long addr) {
        if (addr < 0 || addr >= memory.length) return 0;
        return memory[(int) addr] & 0xFF;
    }

    public void writeMem8(long addr, int value) {
        if (addr < 0 || addr >= memory.length) return;
        writeMem8((int) addr, value);
    }

    public int readMem16(long addr) {
        if (addr >= 0 && addr <= memory.length - 2) {
            return (short) SHORT_LE.get(memory, (int) addr) & 0xFFFF;
        }
        return readMem8(addr) | (readMem8(addr + 1) << 8);
    }

    public void writeMem16(long addr, int value) {
        if (addr >= 0 && addr <= memory.length - 2 && noVgaHook(addr, 2)) {
            SHORT_LE.set(memory, (int) addr, (short) value);
            return;
        }
        writeMem8(addr, value & 0xFF);
        writeMem8(addr + 1, (value >> 8) & 0xFF);
    }

    public int readMem32(long addr) {
        if (addr >= 0 && addr <= memory.length - 4) {
            return (int) INT_LE.get(memory, (int) addr);
        }
        return readMem16(addr) | (readMem16(addr + 2) << 16);
    }

    public void writeMem32(long addr, int value) {
        if (addr >= 0 && addr <= memory.length - 4 && noVgaHook(addr, 4)) {
            INT_LE.set(memory, (int) addr, value);
            return;
        }
        writeMem16(addr, value & 0xFFFF);
        writeMem16(addr + 2, (value >> 16) & 0xFFFF);
    }

    public long readMem64(long addr) {
        if (addr >= 0 && addr <= memory.length - 8) {
            return (long) LONG_LE.get(memory, (int) addr);
        }
        return (readMem32(addr) & 0xFFFFFFFFL) | ((long) readMem32(addr + 4) << 32);
    }

    public void writeMem64(long addr, long value) {
        if (addr >= 0 && addr <= memory.length - 8 && noVgaHook(addr, 8)) {
            LONG_LE.set(memory, (int) addr, value);
            return;
        }
        writeMem32(addr, (int) value);
        writeMem32(addr + 4, (int) (value >>> 32));
    }

    public void registerPort(int port, Peripheral peripheral) {
        ioPorts.put(port, peripheral);
    }

    public Map<Integer, Peripheral> getIoPorts() {
        return ioPorts;
    }

    public byte readPort(int port) {
        Peripheral p = ioPorts.get(port);
        if (p != null) return p.read(port);
        return 0;
    }

    public void writePort(int port, byte value) {
        Peripheral p = ioPorts.get(port);
        if (p != null) p.write(port, value);
    }

    @Override
    public int step() throws Exception {
        if (timestampCounter >= timerDue) {
            checkTimer();
        }
        if (executor != null) {
            return executor.step(this);
        }
        return 0;
    }

    @Override
    public void go(int limit) throws Exception {
        stopRequested = false;
        if (limit < 0) {
            while (!stopRequested) {
                step();
            }
        } else {
            for (int i = 0; i < limit && !stopRequested; i++) {
                if (step() == 0) break;
            }
        }
    }

    @Override
    public void stopSimulation() {
        stopRequested = true;
    }

    /**
     * Step over: execute the instruction at the PC, and if it is a call
     * (CALL near or far, INT n, INT3, INTO) run on until the stack pointer is
     * back where it was, i.e. the callee has returned.  An external interrupt
     * taken instead of the instruction is run to its return the same way,
     * then the instruction is stepped over.  {@link #stopSimulation} ends it
     * early, wherever execution is.
     */
    public void stepOver() throws Exception {
        stopRequested = false;
        for (;;) {
            long sp = regs64[REG_RSP];
            boolean call = isCallAt(getPC64());
            long delivered = interruptsDelivered;
            step();
            boolean interrupted = interruptsDelivered != delivered
                    && Long.compareUnsigned(regs64[REG_RSP], sp) < 0;
            if (call || interrupted) {
                while (!stopRequested && Long.compareUnsigned(regs64[REG_RSP], sp) < 0) {
                    step();
                }
            }
            if (!interrupted || call || stopRequested) {
                return;
            }
            // The interrupt handler has returned; now the instruction itself.
        }
    }

    /** Whether the instruction at linear address {@code pc} calls something that returns to the next one. */
    public boolean isCallAt(long pc) {
        for (int i = 0; i < 15; i++) {
            int b = readMem8(pc + i) & 0xFF;
            switch (b) {
                case 0x26: case 0x2E: case 0x36: case 0x3E: case 0x64: case 0x65:
                case 0x66: case 0x67: case 0xF0: case 0xF2: case 0xF3:
                    continue;                                   // prefixes
                default:
                    break;
            }
            if (codeLong && (b & 0xF0) == 0x40) {
                continue;                                       // REX
            }
            if (b == 0xE8 || b == 0xCC || b == 0xCD || b == 0xCE || (b == 0x9A && !codeLong)) {
                return true;
            }
            if (b == 0xFF) {
                int reg = (readMem8(pc + i + 1) >> 3) & 7;
                return reg == 2 || reg == 3;                    // CALL r/m, CALL far m
            }
            return false;
        }
        return false;
    }

    @Override
    public String getDecodeAt(int pc) {
        if (executor != null) {
            return executor.getDecodeAt(this, pc);
        }
        return "";
    }

    public void setActiveExecutor(iExecutor executor) {
        this.executor = executor;
    }

    /* ---------------- PC / RIP ---------------- */

    @Override
    public int code(int i) {
        return readMem8(pc32 + i);
    }

    public long code64(long i) {
        return readMem8(rip64 + i) & 0xFFL;
    }

    @Override
    public String getCodeName(int i) {
        return "";
    }

    @Override
    public String getBitName(int code) {
        return "";
    }

    @Override
    public String getDirectName(int r) {
        return "";
    }

    @Override
    public int acc() {
        return getReg(REG_EAX);
    }

    @Override
    public int r(int i) {
        return getReg(i);
    }

    @Override
    public int code16(int i) {
        return readMem16(pc32 + i);
    }

    @Override
    public CallListener getCallListener(int address) {
        return null;
    }

    @Override
    public void pushw(int i) throws Exception {
        push32(i);
    }

    @Override
    public void pc(int address) {
        this.pc32 = address;
        this.rip64 = address & 0xFFFFFFFFL;
    }

    public void rip(long address) {
        this.rip64 = address;
        this.pc32 = (int) address;
    }

    @Override
    public void acc(int i) {
        setReg(REG_EAX, i);
    }

    @Override
    public void idata(int add, int acc) {
        writeMem32(add, acc);
    }

    @Override
    public int getDirectCODE(int i) {
        return readMem8(i);
    }

    @Override
    public int getDirect(int add) {
        return readMem8(add);
    }

    @Override
    public void setDirect(int add, int i) {
        writeMem8(add, i);
    }

    @Override
    public boolean getBit(int code) {
        return getFlag(code);
    }

    @Override
    public boolean cy() {
        return getFlag(FLAG_CF);
    }

    @Override
    public void cy(boolean b) {
        setFlag(FLAG_CF, b);
    }

    @Override
    public int idata(int r) {
        return readMem32(r);
    }

    @Override
    public void setBit(int code, boolean b) {
        setFlag(code, b);
    }

    @Override
    public boolean ac() {
        return getFlag(FLAG_AF);
    }

    @Override
    public void r(int r, int tmp) {
        setReg(r, tmp);
    }

    @Override
    public int b() {
        return getReg(REG_EBX);
    }

    @Override
    public void b(int i) {
        setReg(REG_EBX, i);
    }

    @Override
    public void ov(boolean b) {
        setFlag(FLAG_OF, b);
    }

    @Override
    public int dptr() {
        return 0;
    }

    @Override
    public void dptr(int i) {
    }

    @Override
    public boolean getBitCODE(int i) {
        return false;
    }

    @Override
    public int popw() throws Exception {
        return pop32();
    }

    @Override
    public void eoi() {
    }

    @Override
    public void xdata(int offset, int acc) {
    }

    @Override
    public int pop() throws Exception {
        return pop32();
    }

    @Override
    public int xdata(int dptr) {
        return 0;
    }

    @Override
    public void push(int directCODE) throws Exception {
        push32(directCODE);
    }

    @Override
    public void ac(boolean op) {
        setFlag(FLAG_AF, op);
    }

    @Override
    public int sfr(int add) {
        // Map x86 registers to SFR addresses 128-137 so they appear in the
        // SFR panel:
        //   128=EAX 129=EBX 130=ECX 131=EDX 132=ESI 133=EDI 134=EBP 135=ESP
        //   136=PC  137=FLAGS
        switch (add) {
            case 128: return getReg(REG_EAX);
            case 129: return getReg(REG_EBX);
            case 130: return getReg(REG_ECX);
            case 131: return getReg(REG_EDX);
            case 132: return getReg(REG_ESI);
            case 133: return getReg(REG_EDI);
            case 134: return getReg(REG_EBP);
            case 135: return getReg(REG_ESP);
            case 136: return getPC();
            case 137: return getFlags();
            default: return 0;
        }
    }

    @Override
    public String getSfrName(int i) {
        switch (i) {
            case 128: return "EAX";
            case 129: return "EBX";
            case 130: return "ECX";
            case 131: return "EDX";
            case 132: return "ESI";
            case 133: return "EDI";
            case 134: return "EBP";
            case 135: return "ESP";
            case 136: return "PC  ";
            case 137: return "FLAG";
            default: return "";
        }
    }

    @Override
    public int getSfrXdataHi() {
        return 0;
    }

    public int getPC32() {
        return pc32;
    }

    public int getPC() {
        return pc32;
    }

    public long getPC64() {
        return rip64;
    }

    public void setPC(int pc) {
        this.pc32 = pc;
        this.rip64 = pc & 0xFFFFFFFFL;
    }

    public void setPC64(long pc) {
        this.rip64 = pc;
        this.pc32 = (int) pc;
    }

    public boolean isLongMode() {
        return longMode;
    }

    /**
     * Turning long mode on sets up the state UEFI firmware leaves for an x64
     * application (see {@link #enterLongMode()}); turning it off only clears
     * EFER.LMA.
     */
    public void setLongMode(boolean longMode) {
        this.longMode = longMode;
        if (longMode) {
            enterLongMode();
        } else {
            efer &= ~EFER_LMA;
            codeLong = false;
        }
    }

    public int getFlags() {
        return (int) rflags64;
    }

    public void setFlags(int flags) {
        this.rflags64 = flags & 0xFFFFFFFFL;
    }

    public int getMemSize() {
        return memSize;
    }

    public byte[] getMemory() {
        return memory;
    }
}
