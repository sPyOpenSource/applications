package jCPU.RiscV;

/*
 * RISC-V Instruction Set Simulator
 * 
 * A simple single-cycle simulator of the RV32IM instruction set architecture.
 * 
 * @author Hans Jakob Damsgaard (hansjakobdamsgaard@gmail.com)
 */

import static jCPU.RiscV.ESP32C3.newBoard;
import static jCPU.RiscV.RVConstants.AUIPC_MASK;
import static jCPU.RiscV.RVConstants.BRANCH_MASK;
import static jCPU.RiscV.RVConstants.CSR_MASK;
import static jCPU.RiscV.RVConstants.FENCE_MASK;
import static jCPU.RiscV.RVConstants.JALR_MASK;
import static jCPU.RiscV.RVConstants.JAL_MASK;
import static jCPU.RiscV.RVConstants.LOAD_MASK;
import static jCPU.RiscV.RVConstants.LUI_MASK;
import static jCPU.RiscV.RVConstants.OP_IMM_32_MASK;
import static jCPU.RiscV.RVConstants.OP_IMM_MASK;
import static jCPU.RiscV.RVConstants.OP_MASK;
import static jCPU.RiscV.RVConstants.OP_MASK_32;
import static jCPU.RiscV.RVConstants.STORE_MASK;

import jCPU.iCPU;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.DataInputStream;
import java.io.PrintWriter;
import java.io.IOException;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

public class CPU implements iCPU {
    // Initial value of the program counter (default is zero)
    public final static int INITIAL_PC = 0;
    /** Initial sp of a plain (non-firmware) program after reset: the top of internal SRAM. */
    public final static int PLAIN_STACK_TOP = Esp32c3MemoryMap.SRAM_BASE + Esp32c3MemoryMap.SRAM_SIZE;

    // Initial value of the stack pointer (default is 2^31 - 1)
    public final static int INITIAL_SP = Integer.MAX_VALUE;

    // Activate/deactivate debugging prints (default is true)
    // Off by default; run with -Driscv.debug=true for a per-instruction trace.
    public final static boolean DEBUGGING = Boolean.getBoolean("riscv.debug");

    // Safety valve: maximum steps when go() is called with no explicit limit
    // (<= 0). Prevents the simulator from running forever on code that lacks
    // an ecall exit or loops within mapped memory.
    public final static int MAX_STEPS = 10_000_000;

    // Static variables used throughout the simulator
    static int reg[] = new int[32]; // 32 registers

    // A single memory for instructions and data allowing "byte addressing"
    // using different integer key values (pc and sp counting in bytes)
    //public static Memory ram = new Memory();
    boolean offsetPC = false, breakProgram = false; // For determining next pc value
    long cc = 0; // Clock cycle counter
    private boolean running = false;
    private final Decoder decoder = new Decoder();
    protected int pc;
    Esp32c3MemoryMap code;
    TimerPeripheral timer;
    public UartPeripheral uart = new UartPeripheral();
    
    // When true, go()/step() fetch instructions only through memoryMap and do
    // not treat "not in code Memory" as the end of the program (firmware mode).
    private boolean fetchFromMemoryMap = false;
    // Length in bytes of the instruction being executed: 2 for RVC, else 4.
    int instrLength = 4;
    // Java stand-ins for mask ROM functions; null when no ROM is emulated.
    Esp32c3Rom rom;
    // Set by halt() (e.g. a ROM software_reset); go() stops when it is set.
    private String haltReason;
    // The flash image loadFirmware(this, ...) loaded, so reset() can reboot it; null for plain programs.
    byte[] firmware;
    // The firmware's USB Serial/JTAG TCP console, closed when the firmware is loaded again.
    Esp32c3TcpConsole usbConsole;
    // Set by stopSimulation() (the GUI's Pause); go() returns when it sees it.
    private volatile boolean stopRequested;
    // Control and Status Registers (CSR). Key = CSR address, value = register contents.
    private final Map<Integer, Integer> csrRegisters = new HashMap<>();

    // Machine-mode trap state. mstatus is kept in a field (and mirrored in
    // csrRegisters for display) because the interrupt check reads it every step.
    public static final int MSTATUS = 0x300, MTVEC = 0x305, MEPC = 0x341, MCAUSE = 0x342, MTVAL = 0x343;
    public static final int MSTATUS_MIE = 1 << 3, MSTATUS_MPIE = 1 << 7, MSTATUS_MPP = 3 << 11;
    public static final int CAUSE_ILLEGAL_INSTRUCTION = 2, CAUSE_BREAKPOINT = 3, CAUSE_ECALL_M = 11, CAUSE_INTERRUPT = 0x80000000;
    
    /** ESP32-C3 machine performance counter (cycle count), CSR 0x7E2. */
    public static final int MPCCR = 0x7E2;
    private int mstatus;
    private int cycleCsrOffset;
    // ecall/ebreak trap through mtvec (firmware) instead of the legacy ecall services
    private boolean trapHandling = false;
    private InterruptController interrupts;
    // > 0 while a ROM stub runs firmware code (Esp32c3Rom.callFirmware): no interrupts then
    int interruptsBlocked;
    /**
     * Interrupt lines are polled at most every INTERRUPT_POLL_CYCLES (0.2 us
     * at 160 MHz) for time-driven sources, and at once after any peripheral
     * access, ROM call or mstatus change, which is when they can change.
     */
    static final int INTERRUPT_POLL_CYCLES = 32;
    private long interruptPollAt;
    private long polledPeripheralAccesses = -1;
    private int polledMstatus;

    /** Source of external interrupts, polled after every instruction while mstatus.MIE is set. */
    public interface InterruptController {
        /** The interrupt number (1-31) the CPU should take now, or 0.
         * @return  */
        int nextInterrupt();
    }

    public CPU() {
        //System.out.println("RISC-V!");
        code = newBoard(this, uart);
        /*try {
            code.readBinary(FILEPATH, INITIAL_PC); // Read instructions into memory
        } catch (IOException ex) {
            Logger.getLogger(CPU.class.getName()).log(Level.SEVERE, null, ex);
        }*/
        reg[2] = INITIAL_SP; // Reset stack pointer
        pc = INITIAL_PC;
    }

    /**
     * Set the ESP32-C3 memory map (Task 5). Memory routing of fetch/load/store
     * through this map is deferred to Task 6.
     *
     * @param memoryMap the board memory map; must not be null
     * @throws IllegalArgumentException if {@code memoryMap} is null
     */
    public void setMemoryMap(Esp32c3MemoryMap memoryMap) {
        if (memoryMap == null) {
            throw new IllegalArgumentException("memoryMap must not be null");
        }
        this.code = memoryMap;
    }

    /**
     * Set the timer peripheral. {@link #step()} advances it once per cycle.
     * @param fetchFromMemoryMap
     */
    public void setFetchFromMemoryMap(boolean fetchFromMemoryMap) {
        if (fetchFromMemoryMap && code == null) {
            throw new IllegalStateException("set a memory map first");
        }
        this.fetchFromMemoryMap = fetchFromMemoryMap;
    }

    public void setRom(Esp32c3Rom rom) {
        this.rom = rom;
    }

    public void setInterruptController(InterruptController interrupts) {
        this.interrupts = interrupts;
    }

    /** When true, ecall and ebreak trap through mtvec as on hardware, instead of the legacy ecall services.
     * @param trapHandling */
    public void setTrapHandling(boolean trapHandling) {
        this.trapHandling = trapHandling;
    }

    /** Reads a CSR as the csrr* instructions do.
     * @param csr
     * @return  */
    public int csrRead(int csr) {
        switch (csr) {
            case MSTATUS: return mstatus;
            case MPCCR: case 0xB00: case 0xC00: return (int) cc + cycleCsrOffset; // mcycle, cycle
            case 0xB80: case 0xC80: return (int) (cc >>> 32);                     // mcycleh, cycleh
            case 0xF14: return 0;                                                 // mhartid
            default: return csrRegisters.getOrDefault(csr, 0);
        }
    }

    /** Writes a CSR as the csrr* instructions do. */
    public void csrWrite(int csr, int value) {
        switch (csr) {
            case MSTATUS:
                mstatus = value;
                break;
            case MPCCR: case 0xB00:
                cycleCsrOffset = value - (int) cc;
                return;
            case 0xF14: case 0xC00: case 0xC80:
                return; // read-only
            default:
                break;
        }
        csrRegisters.put(csr, value);
    }

    /**
     * Enters a machine-mode trap: mepc, mcause and mtval are set, MIE is saved
     * in MPIE and cleared, and the PC goes to mtvec. Interrupts go to
     * base + 4 * cause when mtvec is in vectored mode (as ESP-IDF sets it).
     */
    public void trap(int cause, int epc, int tval) {
        csrWrite(MEPC, epc);
        csrWrite(MCAUSE, cause);
        csrWrite(MTVAL, tval);
        int s = mstatus;
        s = (s & ~MSTATUS_MPIE) | ((s & MSTATUS_MIE) != 0 ? MSTATUS_MPIE : 0);
        csrWrite(MSTATUS, (s & ~MSTATUS_MIE) | MSTATUS_MPP);
        int tvec = csrRead(MTVEC);
        int base = tvec & ~3;
        pc = (cause < 0 && (tvec & 3) == 1) ? base + 4 * (cause & 0x7FFFFFFF) : base;
    }

    private void mret() {
        int s = mstatus;
        s = (s & ~MSTATUS_MIE) | ((s & MSTATUS_MPIE) != 0 ? MSTATUS_MIE : 0);
        csrWrite(MSTATUS, s | MSTATUS_MPIE);
        pc = csrRead(MEPC);
    }

    /** Takes a pending interrupt, if any, before the next instruction. */
    private void checkInterrupts() {
        if (interrupts != null && (mstatus & MSTATUS_MIE) != 0 && interruptsBlocked == 0) {
            long accesses = code != null ? code.peripheralAccesses : 0;
            if (cc < interruptPollAt && accesses == polledPeripheralAccesses && mstatus == polledMstatus) {
                return;
            }
            interruptPollAt = cc + INTERRUPT_POLL_CYCLES;
            polledPeripheralAccesses = accesses;
            polledMstatus = mstatus;
            int n = interrupts.nextInterrupt();
            if (n != 0) {
                trap(CAUSE_INTERRUPT | n, pc, 0);
            }
        }
    }

    /** Adds {@code cycles} to the cycle counter, e.g. for a ROM delay. */
    public void advanceClock(long cycles) {
        cc += cycles;
    }

    /** Stops go() before the next instruction. */
    public void halt(String reason) {
        haltReason = reason;
    }

    /** Why execution was halted, or null if it was not. */
    public String haltReason() {
        return haltReason;
    }

    public void setTimer(TimerPeripheral timer) {
        this.timer = timer;
    }

    /**
     * Reset the simulator. With firmware loaded ({@link ESP32C3#loadFirmware(CPU, byte[])})
     * it reboots: the image is loaded again and the app entered. Otherwise PC = RESET_VECTOR in
     * firmware mode, else INITIAL_PC with sp = PLAIN_STACK_TOP; all other registers cleared, clock = 0.
     *
     * <p><b>Implementation note:</b> the register file {@code reg[]} is
     * {@code static} and therefore shared across all {@link CPU}
     * instances. {@link #reset()} clears it for every instance, not just
     * this one. Per-instance register state is a known future improvement.
     */
    @Override
    public void reset() {
        if (firmware != null) {
            // a reset reboots the firmware: the ROM bootloader would load the app again
            try {
                ESP32C3.loadFirmware(this, firmware);
            } catch (BusErrorException e) {
                throw new IllegalStateException("cannot reload the firmware: " + e.getMessage(), e);
            }
            return;
        }
        resetState();
    }

    /** Clears the CPU state as {@link #reset()} describes, without reloading firmware. */
    void resetState() {
        haltReason = null;
        stopRequested = false;
        // Firmware resets to the chip's reset vector (loadFirmware then enters the app);
        // a plain program, such as one the GUI loads, starts at INITIAL_PC, since the
        // mask ROM's boot code at the reset vector is not emulated.
        pc = fetchFromMemoryMap ? Esp32c3MemoryMap.RESET_VECTOR : INITIAL_PC;
        for (int i = 0; i < reg.length; i++) {
            reg[i] = 0;
        }
        if (!fetchFromMemoryMap) {
            reg[2] = PLAIN_STACK_TOP;   // a plain program gets its stack at the top of SRAM
        }
        cc = 0;
        cycleCsrOffset = 0;
        csrWrite(MSTATUS, 0);
        running = true;
    }

    /**
     * Get the current cycle count (clock).
     * @return 
     */
    public long getClock() {
        return cc;
    }

    /**
     * Get the current program counter.
     * @return 
     */
    @Override
    public int pc() {
        return pc;
    }

    /**
     * Get the current cycle count (clock). Overrides iCPU.clock() which
     * defaults to 0; here it returns the real cycle counter `cc`.
     * @return 
     */
    @Override
    public long clock() {
        return cc;
    }

    /**
     * Read a code byte at {@code addr} for the GUI code/memory panel.
     * Returns 0 for unmapped addresses and peripheral registers.
     * @param addr code memory address
     * @return the byte at {@code addr}, or 0 if unmapped
     */
    @Override
    public int code(int addr) {
        return code.readDirect(addr);   // memory only: viewing never touches a peripheral
    }

    /**
     * Write a code byte at {@code addr} for the GUI code/memory panel.
     * @param addr code memory address
     * @param value byte value to store
     */
    @Override
    public void code(int addr, int value) {
        code.write(addr, value);
    }

    /**
     * Get the size of the code memory for the GUI code/memory panel.
     * @return number of code bytes currently mapped
     */
    @Override
    public int getCodeSize() {
        return code.getSize();
    }

    /** Code can also be in RAM, ROM data or mapped flash, where loaded firmware runs. */
    @Override
    public boolean isCodeAt(int address) {
        return (address >= 0 && address < getCodeSize()) || code.containsKey(address);
    }

    /** Firmware runs at 0x3C000000-0x4FFFFFFF, so the Code view needs the 32-bit range. */
    @Override
    public int getAddressTop() {
        return firmware != null ? Integer.MAX_VALUE : getCodeSize();
    }

    /**
     * Get the number of Control and Status Registers (CSRs) currently defined.
     * @return number of CSRs
     */
    @Override
    public int csrSize() {
        return csrRegisters.size();
    }

    /**
     * Get the name of the CSR at the given index.
     * @param index zero-based index into the sorted CSR list
     * @return CSR name like "csr 0x300" (mtvec)
     */
    @Override
    public String getCsrName(int index) {
        List<Integer> keys = new ArrayList<>(csrRegisters.keySet());
        java.util.Collections.sort(keys);
        if (index >= 0 && index < keys.size()) {
            int csrAddr = keys.get(index);
            return "csr 0x" + Integer.toHexString(csrAddr) + " (" + csrName(csrAddr) + ")";
        }
        return "";
    }

    /**
     * Get the value of the CSR at the given index.
     * @param index zero-based index into the sorted CSR list
     * @return CSR value
     */
    @Override
    public int csr(int index) {
        List<Integer> keys = new ArrayList<>(csrRegisters.keySet());
        java.util.Collections.sort(keys);
        if (index >= 0 && index < keys.size()) {
            return csrRegisters.get(keys.get(index));
        }
        return 0;
    }

    /**
     * Return a mnemonic name for a standard RISC-V CSR address, or the address
     * in hex if not recognized.
     */
    private String csrName(int addr) {
        switch (addr) {
            case 0x000: return "ustatus";
            case 0x001: return "uisa";
            case 0x002: return "utvec";
            case 0x003: return "uscratch";
            case 0x004: return "uepc";
            case 0x005: return "ucause";
            case 0x006: return "utval";
            case 0x007: return "uip";
            case 0x040: return "uie";
            case 0x100: return "sstatus";
            case 0x102: return "stvec";
            case 0x104: return "sscratch";
            case 0x105: return "sepc";
            case 0x106: return "scause";
            case 0x107: return "stval";
            case 0x108: return "sip";
            case 0x144: return "sie";
            case 0x300: return "mstatus";
            case 0x301: return "mtvec";
            case 0x302: return "mtdeleg";
            case 0x303: return "mideleg";
            case 0x304: return "mie";
            case 0x305: return "mtimer";
            case 0x306: return "mtimecmp";
            case 0x340: return "mscratch";
            case 0x341: return "mepc";
            case 0x342: return "mcause";
            case 0x343: return "mtval";
            case 0x344: return "mip";
            case 0x345: return "mtinst";
            case 0x346: return "mtval2";
            case 0x7A0: return "marchid";
            case 0x7A1: return "mimpid";
            case 0x7A2: return "mhartid";
            case 0xF11: return "mvendorid";
            case 0x30A: return "menvcfg";
            case 0x30B: return "mcountinhibit";
            case 0x320: return "mcountinhibit";
            case 0x321: return "mhpmevent3";
            case 0x322: return "mhpmevent4";
            case 0x780: return "mcycle";
            case 0x781: return "minstret";
            case 0x782: return "mhpmcounter3";
            case 0x783: return "mhpmcounter4";
            case 0xB00: return "mcycleh";
            case 0xB01: return "minstreth";
            case 0xB02: return "mhpmcounter3h";
            case 0xB03: return "mhpmcounter4h";
            case 0xC00: return "mstatus";
            case 0xC01: return "mtvec";
            case 0xC02: return "mtdeleg";
            case 0xC03: return "mideleg";
            case 0xC04: return "mie";
            case 0xC05: return "mtime";
            case 0xC06: return "mtimecmp";
            case 0xC40: return "mscratch";
            case 0xC41: return "mepc";
            case 0xC42: return "mcause";
            case 0xC43: return "mtval";
            case 0xC44: return "mip";
            case 0xC45: return "mtinst";
            case 0xC46: return "mtval2";
            case 0xFC0: return "mcycle";
            case 0xFC1: return "minstret";
            case 0xFC2: return "mhpmcounter3";
            case 0xFC3: return "mhpmcounter4";
            default: return "0x" + Integer.toHexString(addr);
        }
    }

    /**
     * Read a byte, routing through the ESP32-C3 memory map when set
     * (Task 6), else falling back to the raw code Memory.
     * @param addr
     * @return 
     * @throws jCPU.RiscV.BusErrorException
     */
    public int readByte(int addr) throws BusErrorException {
        if (code != null) {
            return code.readByte(addr);
        }
        return code.read(addr);
    }

    /** Asks a running {@link #go(int)} to return (the GUI's Pause). */
    @Override
    public void stopSimulation() {
        stopRequested = true;
    }

    /** *  True once firmware has been loaded with {@link ESP32C3#loadFirmware(CPU, byte[])}. */
    public boolean hasFirmware() {
        return firmware != null;
    }

    /**
     * Runs firmware until it halts (e.g. a ROM software reset) or faults, with
     * no step limit: an RTOS idles forever while it waits for input.
     */
    public void runUntilHalt() throws BusErrorException {
        while (haltReason == null) {
            step();
        }
        dumpRegisters("halted: " + haltReason);
    }

    @Override
    public void go(int limit) throws Exception{
        stopRequested = false;
        if (fetchFromMemoryMap && limit <= 0) {
            // firmware never ends: run until it halts or the GUI pauses it
            while (haltReason == null) {
                for (int i = 0; i < 4096 && haltReason == null; i++) {
                    step();
                }
                if (stopRequested || Thread.currentThread().isInterrupted()) {
                    return;
                }
            }
            dumpRegisters("halted: " + haltReason);
            return;
        }
        int steps = 0;
        while(true){
            if (stopRequested || ((steps & 0xFFF) == 0 && Thread.currentThread().isInterrupted())) {
                return;
            }
            if (haltReason != null) {
                dumpRegisters("halted: " + haltReason);
                return;
            }
            int effectiveLimit = limit > 0 ? limit : MAX_STEPS;
            if (steps >= effectiveLimit) {
                dumpRegisters("step limit reached");
                return;
            }
            // Calls into mask ROM run as Java stubs
            if (rom != null && rom.handles(pc)) {
                step();
                steps++;
                continue;
            }
            // Stop cleanly at the end of the loaded program instead of throwing a
            // NullPointerException when the PC runs past mapped code.
            if (!fetchFromMemoryMap && (!code.containsKey(pc) || !code.containsKey(pc + 1) ||
                (!Rvc.isCompressed(code.read16(pc)) && (!code.containsKey(pc + 2) || !code.containsKey(pc + 3))))) {
                dumpRegisters("end of program");
                return;
            }
            // With RVC, instructions are 2-byte aligned; an odd PC cannot be fetched.
            if (pc % 2 != 0) {
                throw new BusErrorException(pc, "instruction fetch");
            }
            RVInstruction ins = new RVInstruction(fetchFromMemoryMap ? (short) readMem16(pc) : code.read16(pc));
            if (DEBUGGING) {
                int instr = fetchInstruction();
                System.out.println(cc + " PC=0x" + Integer.toHexString(pc) +
                                   " ins=0x" + Integer.toHexString(instr) +
                                   " opcode=0x" + Integer.toHexString(instr & 0x7f));
            }
            decoder.decode_riscv_binary(ins);
            step();
            steps++;
        }
    }

    /**
     * Dump the current register file and program counter to stdout.
     * Used for debugging when execution stops cleanly.
     *
     * @param reason a short description of why execution stopped
     */
    public void dumpRegisters(String reason) {
        System.out.println("Register dump (" + reason + "):");
        System.out.println("pc = 0x" + Integer.toHexString(pc) + " (" + pc + ")");
        for (int i = 0; i < reg.length; i++) {
            System.out.println("x" + i + " : 0x" + Integer.toHexString(reg[i]) + " (" + reg[i] + ")");
        }
    }

    @Override
    public int step() throws BusErrorException {
            if (rom != null && rom.handles(pc)) {
                rom.call(this); // runs the stub and returns to ra
                cc++;
                interruptPollAt = 0;
                if (timer != null) {
                    timer.tick();
                }
                checkInterrupts();
                return 1;
            }
            // Combine four bytes to produce a single instruction
            int instr = fetchInstruction();
            if (instrLength == 2 && instr == Rvc.ILLEGAL && DEBUGGING) {
                System.out.println("Illegal compressed instruction at 0x" + Integer.toHexString(pc));
            }
            if (trapHandling && instr == Rvc.ILLEGAL) {
                // e.g. the "unimp" ESP-IDF's abort() uses to enter its panic handler
                trap(CAUSE_ILLEGAL_INSTRUCTION, pc, readMem16(pc) & 0xFFFF);
                cc++;
                return 1;
            }

            // Retrieve the least significant seven bits of the instruction
            // indicating the type of instruction
            int opcode = instr & 0x7f;

            // Execute the instruction based on its type
            switch (opcode) {
            case LUI_MASK:
                    if (DEBUGGING) {
                            System.out.println(cc + " LUI ");
                    }
                    loadUpperImmediate(instr);
                    break;

            case AUIPC_MASK:
                    if (DEBUGGING) {
                            System.out.println(cc + " AUIPC ");
                    }
                    addUpperImmediatePC(instr);
                    break;

            case JAL_MASK:
                    if (DEBUGGING) {
                            System.out.println(cc + " JAL ");
                    }
                    jumpAndLink(instr);
                    offsetPC = true;
                    break;

            case JALR_MASK:
                    if (DEBUGGING) {
                            System.out.println(cc + " JALR ");
                    }
                    jumpAndLinkRegister(instr);
                    offsetPC = true;
                    break;

            case BRANCH_MASK:
                    if (DEBUGGING) {
                            System.out.println(cc + " Branch ");
                    }
                    offsetPC = branchInstruction(instr);
                    break;

            case LOAD_MASK:
                    if (DEBUGGING) {
                            System.out.println(cc + " Load ");
                    }
                    loadInstruction(instr);
                    break;

            case STORE_MASK:
                    if (DEBUGGING) {
                            System.out.println(cc + " Store ");
                    }
                    storeInstruction(instr);
                    break;

            case OP_IMM_MASK: // Immediate instructions
                    if (DEBUGGING) {
                            System.out.println(cc + " Immediate ");
                    }
                    immediateInstruction(instr);
                    break;

            case OP_MASK: // Arithmetic
                    if (DEBUGGING) {
                            System.out.println(cc + " Arithmetic ");
                    }
                    arithmeticInstruction(instr);
                    break;

            case FENCE_MASK: // Fence (no-op)
                    break;

            case CSR_MASK: // Ecalls and CSR instructions
                    {
                        int funct3 = (instr >> 12) & 0x7;
                        int csr = (instr >> 20) & 0xFFF;
                        int rd = (instr >> 7) & 0x1F;
                        int rs1 = (instr >> 15) & 0x1F;
                        int zimm = (instr >> 15) & 0x1F; // CSR immediate (zero-extended)
                        if (funct3 == 0x0) { // ECALL / EBREAK / MRET / WFI
                            switch (csr) {
                            case 0x000: // ECALL
                                if (trapHandling) {
                                    trap(CAUSE_ECALL_M, pc, 0);
                                    offsetPC = true;
                                } else {
                                    breakProgram = ecallInstruction();
                                }
                                break;
                            case 0x001: // EBREAK
                                if (trapHandling) {
                                    trap(CAUSE_BREAKPOINT, pc, pc);
                                    offsetPC = true;
                                }
                                break;
                            case 0x302: // MRET
                                mret();
                                offsetPC = true;
                                break;
                            case 0x105: // WFI: continue; a pending interrupt is taken after it
                            default:
                                break;
                            }
                            break;
                        }
                        // read the source before rd is written (rd may equal rs1)
                        int src = funct3 >= 5 ? zimm : reg[rs1];
                        boolean write = funct3 == 0x1 || funct3 == 0x5 || rs1 != 0;
                        int csrVal = csrRead(csr);
                        if (write) {
                            switch (funct3 & 3) {
                            case 1: csrWrite(csr, src); break;            // CSRRW(I)
                            case 2: csrWrite(csr, csrVal | src); break;   // CSRRS(I)
                            case 3: csrWrite(csr, csrVal & ~src); break;  // CSRRC(I)
                            default: break;
                            }
                        }
                        switch (funct3) {
                        case 0x1: case 0x2: case 0x3: case 0x5: case 0x6: case 0x7:
                            reg[rd] = csrVal;
                            break;
                        default:
                            if (DEBUGGING) {
                                System.out.println("CSR funct3 " + funct3 + " not yet implemented");
                            }
                            break;
                        }
                    }
                    break;

            default:
                    if (DEBUGGING) {
                            System.out.println("Opcode " + opcode + " not yet implemented");
                    }
                    if (trapHandling) {
                        trap(CAUSE_ILLEGAL_INSTRUCTION, pc, instr);
                        offsetPC = true;
                    }
                    break;
            }

            if (!offsetPC) {
                    pc += instrLength; // Update program counter
            }
            offsetPC = false; // Reset the pc offset flag
            reg[0] = 0; // Resetting the x0 register

            // Ecall or Ebreak has been encountered
            if (breakProgram || (!fetchFromMemoryMap && !code.containsKey(pc))) {
                    if (DEBUGGING) {
                            System.out.println("Ecall or end of program encountered");
                    }
                    //printBinary(FILEPATH);
                    if (DEBUGGING) {
                            //printFile(FILEPATH);
                    }
                    return 1;
            }
            cc++;
            if (timer != null) {
                timer.tick();
            }
            checkInterrupts();
            return 1;
    }

    /**
     * Read a byte through the memory map when set, else from raw code Memory.
     * Throws {@link BusErrorException} on unmapped addresses.
     */
    /**
     * Fetches the instruction at {@code pc}. A 16-bit RVC instruction is
     * expanded to its 32-bit equivalent and {@link #instrLength} is set to 2;
     * otherwise it is set to 4.
     */
    private int fetchInstruction() throws BusErrorException {
        if (code != null) {
            long d = code.fetch(pc);   // cached, RVC already expanded
            instrLength = (d & Esp32c3MemoryMap.DECODED_COMPRESSED) != 0 ? 2 : 4;
            return (int) d;
        }
        int lo = code != null ? code.read16(pc) : code.read16(pc) & 0xFFFF;
        if (Rvc.isCompressed(lo)) {
            instrLength = 2;
            return Rvc.expand(lo);
        }
        instrLength = 4;
        int hi = code != null ? code.read16(pc + 2) : code.read16(pc + 2) & 0xFFFF;
        return (hi << 16) | lo;
    }

    private int readMemByte(int addr) throws BusErrorException {
        if (code != null) {
            return code.readByte(addr);
        }
        return code.read(addr);
    }

    /**
     * Write a byte through the memory map when set, else to raw code Memory.
     * Throws {@link BusErrorException} on unmapped addresses.
     */
    private void writeMemByte(int addr, int value) throws BusErrorException {
        if (code != null) {
            code.writeByte(addr, (byte) value);
        } else {
            code.write(addr, value);
        }
    }

    private int readMem16(int addr) throws BusErrorException {
        if (code != null) {
            return code.read16(addr);
        }
        return ((readMemByte(addr + 1) & 0xFF) << 8) | (readMemByte(addr) & 0xFF);
    }

    private int readMem32(int addr) throws BusErrorException {
        if (code != null) {
            return code.read32(addr);
        }
        return ((readMemByte(addr + 3) & 0xFF) << 24) |
               ((readMemByte(addr + 2) & 0xFF) << 16) |
               ((readMemByte(addr + 1) & 0xFF) << 8) |
               (readMemByte(addr) & 0xFF);
    }

    private void writeMem16(int addr, int value) throws BusErrorException {
        writeMemByte(addr, value);
        writeMemByte(addr + 1, value >> 8);
    }

    private void writeMem32(int addr, int value) throws BusErrorException {
        if (code != null) {
            code.write32(addr, value);
            return;
        }
        writeMemByte(addr, value);
        writeMemByte(addr + 1, value >> 8);
        writeMemByte(addr + 2, value >> 16);
        writeMemByte(addr + 3, value >> 24);
    }
    
    /**
     * Disassemble the instruction at {@code pc} without modifying any simulator
     * state (no register writes, no PC advancement, no memory side effects).
     *
     * <p>Supports both 32-bit RV32I instructions and 16-bit RVC compressed
     * instructions. If the address is unmapped or the encoding is unknown, a
     * descriptive string is returned instead of throwing.</p>
     *
     * @param pc byte address of the instruction to disassemble
     * @return a human-readable disassembly line
     */
    /**
     * Get the length of the instruction at {@code pc} for the GUI disassembly panel.
     * RISC-V instructions are 4 bytes (or 2 bytes for RVC compressed). Returns 1 for
     * unmapped addresses so the decoder advances instead of looping forever.
     * @param pc byte address of the instruction
     * @return instruction length in bytes (2, 4, or 1 for unmapped)
     */
    @Override
    public int getLengthAt(int pc) {
        // Cannot fetch even 2 bytes from an unmapped address
        if (!code.containsKey(pc) || !code.containsKey(pc + 1)) {
            return 1;
        }

        int cInstr = code.read16(pc);

        // RVC compressed instruction: lowest two bits are not "11"
        if ((cInstr & 0x3) != 0x3) {
            return 2;
        }

        // 32-bit instruction
        return 4;
    }

    @Override
    public String getDecodeAt(int pc) {
        // Cannot fetch even 2 bytes from an unmapped address
        if (!code.containsKey(pc) || !code.containsKey(pc + 1)) {
            return String.format("     <unmapped>");
        }

        int cInstr = code.read16(pc);

        // RVC compressed instruction: lowest two bits are not "11"
        if ((cInstr & 0x3) != 0x3) {
            return String.format("     %04x  %s", cInstr & 0xFFFF,
                    decodeCompressed(cInstr, pc));
        }

        // 32-bit instruction: need all 4 bytes
        if (!code.containsKey(pc + 2) || !code.containsKey(pc + 3)) {
            return String.format("     <unmapped>");
        }

        int instr = code.read32(pc);
        return String.format("     %08x  %s", instr,
                decode32Bit(instr, pc));
    }

    /* ------------------------------------------------------------------ */
    /* Read-only 32-bit RV32I disassembly                                 */
    /* ------------------------------------------------------------------ */

    private String decode32Bit(int instr, int pc) {
        int opcode = instr & 0x7f;
        int rd = (instr >> 7) & 0x1f;
        int rs1 = (instr >> 15) & 0x1f;
        int rs2 = (instr >> 20) & 0x1f;
        int funct3 = (instr >> 12) & 0x7;
        int funct7 = (instr >> 25);

        switch (opcode) {
        case LUI_MASK: {
            int imm = instr & 0xfffff000;
            return String.format("lui x%d, 0x%x", rd, imm);
        }
        case AUIPC_MASK: {
            int imm = instr & 0xfffff000;
            return String.format("auipc x%d, 0x%x", rd, imm);
        }
        case JAL_MASK: {
            int imm = ((instr >> (31 - 20)) & (1 << 20))
                    | ((instr >> (21 - 1)) & 0x7fe)
                    | ((instr >> (20 - 11)) & (1 << 11))
                    | (instr & 0xff000);
            imm = (imm << 11) >> 11; // sign-extend 20 bits
            return String.format("jal x%d, 0x%x (pc + %d -> 0x%x)",
                    rd, imm, imm, pc + imm);
        }
        case JALR_MASK: {
            int imm = (instr >> 20);
            imm = (imm << 20) >> 20; // sign-extend 12 bits
            return String.format("jalr x%d, %d(x%d)", rd, imm, rs1);
        }
        case BRANCH_MASK: {
            int imm = ((instr >> (31 - 12)) & (1 << 12))
                    | ((instr >> (25 - 5)) & 0x7e0)
                    | ((instr >> (8 - 1)) & 0x1e)
                    | ((instr << (11 - 7)) & (1 << 11));
            imm = (imm << 19) >> 19; // sign-extend 12 bits
            String mnemonic;
            switch (funct3) {
            case 0x0: mnemonic = "beq"; break;
            case 0x1: mnemonic = "bne"; break;
            case 0x4: mnemonic = "blt"; break;
            case 0x5: mnemonic = "bge"; break;
            case 0x6: mnemonic = "bltu"; break;
            case 0x7: mnemonic = "bgeu"; break;
            default: mnemonic = "branch?"; break;
            }
            return String.format("%s x%d, x%d, 0x%x (pc + %d -> 0x%x)",
                    mnemonic, rs1, rs2, imm, imm, pc + imm);
        }
        case LOAD_MASK: {
            int imm = (instr >> 20);
            imm = (imm << 20) >> 20; // sign-extend 12 bits
            String mnemonic;
            switch (funct3) {
            case 0x0: mnemonic = "lb"; break;
            case 0x1: mnemonic = "lh"; break;
            case 0x2: mnemonic = "lw"; break;
            case 0x4: mnemonic = "lbu"; break;
            case 0x5: mnemonic = "lhu"; break;
            case 0x6: mnemonic = "lwu"; break;
            default: mnemonic = "load?"; break;
            }
            return String.format("%s x%d, %d(x%d)", mnemonic, rd, imm, rs1);
        }
        case STORE_MASK: {
            int imm = ((instr >> 7) & 0x1f) | ((instr >> 25) << 5);
            imm = (imm << 20) >> 20; // sign-extend 12 bits
            String mnemonic;
            switch (funct3) {
            case 0x0: mnemonic = "sb"; break;
            case 0x1: mnemonic = "sh"; break;
            case 0x2: mnemonic = "sw"; break;
            default: mnemonic = "store?"; break;
            }
            return String.format("%s x%d, %d(x%d)", mnemonic, rs2, imm, rs1);
        }
        case OP_IMM_MASK:
        case OP_IMM_32_MASK: {
            int imm = (instr >> 20);
            imm = (imm << 20) >> 20; // sign-extend 12 bits
            String mnemonic;
            switch (funct3) {
            case 0x0: mnemonic = "addi"; break;
            case 0x2: mnemonic = "slti"; break;
            case 0x3: mnemonic = "sltiu"; break;
            case 0x4: mnemonic = "xori"; break;
            case 0x6: mnemonic = "ori"; break;
            case 0x7: mnemonic = "andi"; break;
            case 0x1:
                if (funct7 == 0x00) mnemonic = "slli";
                else mnemonic = "slli?";
                break;
            case 0x5:
                if (funct7 == 0x00) mnemonic = "srli";
                else if (funct7 == 0x20) mnemonic = "srai";
                else mnemonic = "sr?";
                break;
            default: mnemonic = "op-imm?"; break;
            }
            if (funct3 == 0x1 || funct3 == 0x5) {
                int shamt = (instr >> 20) & 0x1f;
                return String.format("%s x%d, x%d, %d", mnemonic, rd, rs1, shamt);
            }
            return String.format("%s x%d, x%d, %d", mnemonic, rd, rs1, imm);
        }
        case OP_MASK:
        case OP_MASK_32: {
            String mnemonic;
            switch (funct7) {
            case 0x01: // MUL/DIV extensions
                switch (funct3) {
                case 0x0: mnemonic = "mul"; break;
                case 0x1: mnemonic = "mulh"; break;
                case 0x2: mnemonic = "mulhsu"; break;
                case 0x3: mnemonic = "mulhu"; break;
                case 0x4: mnemonic = "div"; break;
                case 0x5: mnemonic = "divu"; break;
                case 0x6: mnemonic = "rem"; break;
                case 0x7: mnemonic = "remu"; break;
                default: mnemonic = "muldiv?"; break;
                }
                break;
            default: // ADD/SUB and logic
                switch (funct3) {
                case 0x0: mnemonic = (funct7 == 0x00) ? "add" : "sub"; break;
                case 0x1: mnemonic = "sll"; break;
                case 0x2: mnemonic = "slt"; break;
                case 0x3: mnemonic = "sltu"; break;
                case 0x4: mnemonic = "xor"; break;
                case 0x5: mnemonic = (funct7 == 0x00) ? "srl" : "sra"; break;
                case 0x6: mnemonic = "or"; break;
                case 0x7: mnemonic = "and"; break;
                default: mnemonic = "op?"; break;
                }
                break;
            }
            return String.format("%s x%d, x%d, x%d", mnemonic, rd, rs1, rs2);
        }
        case FENCE_MASK:
            return "fence";
        case CSR_MASK: {
            int csr = (instr >> 20) & 0xFFF;
            int zimm = rs1; // CSR immediate is in rs1 field
            switch (funct3) {
            case 0x0:
                if (csr == 0) return "ecall";
                return String.format("csrrw x%d, 0x%x", rd, csr);
            case 0x1:
                return String.format("csrrw x%d, 0x%x, x%d", rd, csr, rs1);
            case 0x2:
                return String.format("csrrs x%d, 0x%x, x%d", rd, csr, rs1);
            case 0x3:
                return String.format("csrrc x%d, 0x%x, x%d", rd, csr, rs1);
            case 0x5:
                return String.format("csrrwi x%d, 0x%x, %d", rd, csr, zimm);
            case 0x6:
                return String.format("csrrsi x%d, 0x%x, %d", rd, csr, zimm);
            case 0x7:
                return String.format("csrrci x%d, 0x%x, %d", rd, csr, zimm);
            default:
                return String.format("csr? x%d, 0x%x", rd, csr);
            }
        }
        default:
            return String.format("<opcode 0x%02x not implemented>", opcode);
        }
    }

    /* ------------------------------------------------------------------ */
    /* Read-only RVC (compressed 16-bit) disassembly                      */
    /* ------------------------------------------------------------------ */

    private String decodeCompressed(int cInstr, int pc) {
        int funct3 = (cInstr >> 13) & 0x7;
        int quad = cInstr & 0x3;

        switch (quad) {
        case 0: // Quadrant 0
            switch (funct3) {
            case 0x0: // c.addi4spn
                {
                    int imm = ((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1e)
                            | ((cInstr >> 6) & 0x4) | ((cInstr >> 5) & 0x8);
                    if (imm == 0) return "c.illegal";
                    return String.format("c.addi4spn sp, %d", imm);
                }
            case 0x1: // c.fld (not RV32I core)
            case 0x3: // c.ld
                return "c.fld/c.ld (FP/64-bit)";
            case 0x2: // c.lw
                {
                    int imm = ((cInstr >> 7) & 0x3c) | ((cInstr >> 5) & 0x40)
                            | ((cInstr >> 2) & 0x4);
                    int rs1 = ((cInstr >> 7) & 0x7) | 0x8;
                    return String.format("c.lw x%d, %d(x%d)", rs1, imm, rs1);
                }
            case 0x5: // c.fsd
            case 0x6: // c.sw
                {
                    int imm = ((cInstr >> 7) & 0x3c) | ((cInstr >> 5) & 0x40)
                            | ((cInstr >> 2) & 0x4);
                    int rs2 = ((cInstr >> 7) & 0x7) | 0x8;
                    int rs1 = ((cInstr >> 7) & 0x7) | 0x8;
                    return String.format("c.sw x%d, %d(x%d)", rs2, imm, rs1);
                }
            case 0x7: // c.sd
                return "c.sd (64-bit)";
            default:
                return "c.unknown q0";
            }
        case 1: // Quadrant 1
            switch (funct3) {
            case 0x0: // c.addi / c.nop
                {
                    int rd = (cInstr >> 7) & 0x1f;
                    int imm = (((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1f));
                    imm = (imm << 26) >> 26; // sign-extend 6 bits
                    if (rd == 0 && imm == 0) return "c.nop";
                    return String.format("c.addi x%d, x%d, %d", rd, rd, imm);
                }
            case 0x1: // c.addiw
                {
                    int rd = (cInstr >> 7) & 0x1f;
                    int imm = (((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1f));
                    imm = (imm << 26) >> 26;
                    return String.format("c.addiw x%d, x%d, %d", rd, rd, imm);
                }
            case 0x2: // c.li
                {
                    int rd = (cInstr >> 7) & 0x1f;
                    int imm = (((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1f));
                    imm = (imm << 26) >> 26;
                    return String.format("c.li x%d, %d", rd, imm);
                }
            case 0x3:
                {
                    int rd = (cInstr >> 7) & 0x1f;
                    if (rd == 2) {
                        int imm = (((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1f)
                                | ((cInstr >> 6) & 0x40) | ((cInstr >> 3) & 0x38)
                                | ((cInstr >> 2) & 0x40));
                        imm = (imm << 22) >> 22;
                        if (imm == 0) return "c.illegal";
                        return String.format("c.addi16sp sp, %d", imm);
                    } else if (rd != 0) {
                        int imm = (((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1f)
                                | ((cInstr >> 6) & 0x100) >> 2);
                        imm = (imm << 22) >> 22;
                        return String.format("c.lui x%d, %d", rd, imm);
                    }
                    return "c.unknown";
                }
            case 0x4: // c.srli/c.srai/c.andi/c.sub/c.xor/c.or/c.and/c.subw/c.addw
                {
                    int funct4 = (cInstr >> 10) & 0x3;
                    int rd = ((cInstr >> 7) & 0x7) | 0x8;
                    int rs1 = rd;
                    switch (funct4) {
                    case 0x0: // c.srli / c.srai
                        {
                            int imm = ((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1f);
                            int funct5 = (cInstr >> 5) & 0x2;
                            String m = (funct5 == 0x0) ? "c.srli" : "c.srai";
                            return String.format("%s x%d, x%d, %d", m, rd, rd, imm);
                        }
                    case 0x1: // c.srai
                        return "c.srai";
                    case 0x2: // c.andi
                        {
                            int imm = (((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1f));
                            imm = (imm << 26) >> 26;
                            return String.format("c.andi x%d, x%d, %d", rd, rd, imm);
                        }
                    case 0x3: // c.sub/c.xor/c.or/c.and/c.subw/c.addw
                        {
                            int rs2 = ((cInstr >> 2) & 0x7) | 0x8;
                            int funct5 = ((cInstr >> 5) & 0x3) | ((cInstr >> 10) & 0x4);
                            String m;
                            switch (funct5) {
                            case 0x0: m = "c.sub"; break;
                            case 0x1: m = "c.xor"; break;
                            case 0x2: m = "c.or"; break;
                            case 0x3: m = "c.and"; break;
                            case 0x4: m = "c.subw"; break;
                            case 0x5: m = "c.addw"; break;
                            default: m = "c.alu?"; break;
                            }
                            return String.format("%s x%d, x%d, x%d", m, rd, rd, rs2);
                        }
                    default:
                        return "c.unknown q1.4";
                    }
                }
            case 0x5: // c.j
                {
                    int imm = (((cInstr >> 7) & 0x800) >> 3) | (((cInstr >> 4) & 0x700) >> 2)
                            | (((cInstr >> 8) & 0x400) >> 1) | (((cInstr >> 6) & 0x200))
                            | (((cInstr >> 5) & 0x100)) | (((cInstr >> 3) & 0x80))
                            | (((cInstr >> 1) & 0x40));
                    imm = (imm << 22) >> 22;
                    return String.format("c.j 0x%x (pc + %d -> 0x%x)", imm, imm, pc + imm);
                }
            case 0x6: // c.beqz
                {
                    int rs1 = ((cInstr >> 7) & 0x7) | 0x8;
                    int imm = (((cInstr >> 7) & 0x100) >> 1) | (((cInstr >> 3) & 0x18))
                            | (((cInstr >> 5) & 0x60) >> 1) | (((cInstr >> 1) & 0x4));
                    imm = (imm << 25) >> 25;
                    return String.format("c.beqz x%d, 0x%x (pc + %d -> 0x%x)",
                            rs1, imm, imm, pc + imm);
                }
            case 0x7: // c.bnez
                {
                    int rs1 = ((cInstr >> 7) & 0x7) | 0x8;
                    int imm = (((cInstr >> 7) & 0x100) >> 1) | (((cInstr >> 3) & 0x18))
                            | (((cInstr >> 5) & 0x60) >> 1) | (((cInstr >> 1) & 0x4));
                    imm = (imm << 25) >> 25;
                    return String.format("c.bnez x%d, 0x%x (pc + %d -> 0x%x)",
                            rs1, imm, imm, pc + imm);
                }
            default:
                return "c.unknown q1";
            }
        case 2: // Quadrant 2
            switch (funct3) {
            case 0x0: // c.slli
                {
                    int rd = (cInstr >> 7) & 0x1f;
                    int imm = ((cInstr >> 7) & 0x20) | ((cInstr >> 2) & 0x1f);
                    return String.format("c.slli x%d, x%d, %d", rd, rd, imm);
                }
            case 0x1: // c.fldsp (FP/64-bit)
                return "c.fldsp (FP)";
            case 0x2: // c.lwsp
                {
                    int rd = (cInstr >> 7) & 0x1f;
                    int imm = ((cInstr >> 7) & 0x3c) | ((cInstr >> 2) & 0x60);
                    return String.format("c.lwsp x%d, %d(sp)", rd, imm);
                }
            case 0x3: // c.ldsp
                return "c.ldsp (64-bit)";
            case 0x4:
                {
                    int rd = (cInstr >> 7) & 0x1f;
                    int rs2 = (cInstr >> 2) & 0x1f;
                    if (((cInstr >> 12) & 0x1) == 0) {
                        if (rs2 == 0) {
                            if (rd == 0) return "c.illegal";
                            return String.format("c.jr x%d", rd);
                        } else {
                            return String.format("c.mv x%d, x%d", rd, rs2);
                        }
                    } else {
                        if (rs2 == 0) {
                            if (rd == 0) return "c.ebreak";
                            return String.format("c.jalr x%d, x%d", 1, rd);
                        } else {
                            return String.format("c.add x%d, x%d, x%d", rd, rd, rs2);
                        }
                    }
                }
            case 0x5: // c.fsdsp (FP)
                return "c.fsdsp (FP)";
            case 0x6: // c.swsp
                {
                    int rs2 = (cInstr >> 2) & 0x1f;
                    int imm = ((cInstr >> 7) & 0x1c) | ((cInstr >> 2) & 0x60);
                    return String.format("c.swsp x%d, %d(sp)", rs2, imm);
                }
            case 0x7: // c.sdsp
                return "c.sdsp (64-bit)";
            default:
                return "c.unknown q2";
            }
        default:
            return "c.illegal";
        }
    }

	private String loadUpperImmediate(int instr) {
		// General information
		int rd = (instr >> 7) & 0x1F;
		int imm = instr & 0xFFFFF000;
		if (DEBUGGING) {
			System.out.println("rd = " + rd + ", imm = " + imm);
		}
		reg[rd] = imm; // LUI stores the immediate in the top 20 bits of register rd
                return DEBUGGING ? "rd = " + rd + ", imm = " + imm : null;
	}

	private String addUpperImmediatePC(int instr) {
		// General information
		int rd = (instr >> 7) & 0x1F;
		int imm = instr & 0xFFFFF000;
		if (DEBUGGING) {
                    System.out.println("rd = " + rd + ", imm = " + imm);
		}
		reg[rd] = pc + imm;
                return DEBUGGING ? "rd = " + rd + ", imm = " + imm : null;
	}

	private String jumpAndLink(int instr) {
		// General information
		int rd = (instr >> 7) & 0x1F;
		int imm = (((instr >> 21) & 0x3FF) << 1) | (((instr >> 20) & 0x1) << 11) | 
				  (((instr >> 12) & 0xFF) << 12) | ((instr >> 31) << 20);
		if ((instr >> 31) == 1) {
			imm |= 0xFFF00000; // Sign-extension if necessary
		}
		if (DEBUGGING) {
			System.out.println("rd = " + rd + ", imm = " + imm);
		}
		reg[rd] = pc + instrLength; // Store return address
		pc += imm; // Jump target address
		if (pc % 2 != 0) {
			System.out.println("Instruction fetch exception; pc not multiple of 2 bytes");
		}
                return DEBUGGING ? "rd = " + rd + ", imm = " + imm : null;
	}

	private String jumpAndLinkRegister(int instr) {
		// General information
		int rd = (instr >> 7) & 0x1F;
		int rs1 = (instr >> 15) & 0x1F;
		int imm = (instr >> 20);
		if ((imm >> 11) == 1) {
			imm |= 0xFFFFF000; // Sign-extension if necessary
		}
		if (DEBUGGING) {
			System.out.println("rd = " + rd + ", rs1 = " + rs1 + ", imm = " + imm);
		}
		int target = (reg[rs1] + imm) & ~1; // read rs1 before writing rd (rd may equal rs1)
		reg[rd] = pc + instrLength; // Store return address
		pc = target;
                return DEBUGGING ? "rd = " + rd + ", rs1 = " + rs1 + ", imm = " + imm : null;
	}

	private boolean branchInstruction(int instr) {
		// General information
		int rs1 = (instr >> 15) & 0x1F;
		int rs2 = (instr >> 20) & 0x1F;
		int imm = (((instr >> 8) & 0xF) << 1) | (((instr >> 25) & 0x3F) << 5) | 
				  (((instr >> 7) & 0x1) << 11) | ((instr >> 31) << 12); // >> 31 sign-extends
		if (DEBUGGING) {
			System.out.println("rs1 = " + rs1 + ", rs2 = " + rs2 + ", imm = " + imm);
		}
		// Determining the type of instruction
		int funct3 = (instr >> 12) & 0x7;
		switch (funct3) {
                    case 0x0: // BEQ
			if (reg[rs1] == reg[rs2]) {
				pc += imm;
				return true;
			}
			break;
                    case 0x1: // BNE
			if (reg[rs1] != reg[rs2]) {
				pc += imm;
				return true;
			}
			break;
                    case 0x4: // BLT
			if (reg[rs1] < reg[rs2]) {
				pc += imm;
				return true;
			}
			break;
                    case 0x5: // BGE
			if (reg[rs1] >= reg[rs2]) {
				pc += imm;
				return true;
			}
			break;
                    case 0x6: // BLTU
			if (((long) reg[rs1] & 0xFFFFFFFFL) < ((long) reg[rs2] & 0xFFFFFFFFL)) {
				pc += imm;
				return true;
			}
			break;
                    case 0x7: // BGEU
			if (((long) reg[rs1] & 0xFFFFFFFFL) >= ((long) reg[rs2] & 0xFFFFFFFFL)) {
				pc += imm;
				return true;
			}
			break;
		}
		return false;
	}

	private String loadInstruction(int instr) throws BusErrorException {
		// General information
		int rd = (instr >> 7) & 0x1F;
		int rs1 = (instr >> 15) & 0x1F;
		int imm = (instr >> 20);
		if ((instr >> 31) == 1) {
			imm |= 0xFFFFF000; // Sign-extension if necessary
		}
		int memAddr = reg[rs1] + imm;
		if (DEBUGGING) {
			System.out.println("rd = " + rd + ", rs1 = " + rs1 + ", imm = " + imm + ", memAddr = " + memAddr);
		}
		// Determining the type of instruction
		int funct3 = (instr >> 12) & 0x7;
		// Initializing an integer to read data into
		int memValue = 0;
		switch (funct3) {
		case 0x0: // LB
                    if(running)
			memValue = (byte) readMemByte(memAddr);
			break;
		case 0x1: // LH
                    if(running)
			memValue = (short) readMem16(memAddr);
			break;
		case 0x2: // LW
                    if(running)
			memValue = readMem32(memAddr);
			break;
		case 0x4: // LBU
                    if(running)
			memValue = readMemByte(memAddr) & 0xFF;
			break;
		case 0x5: // LHU
                    if(running)
			memValue = readMem16(memAddr) & 0xFFFF;
			break;
		}
		reg[rd] = memValue;
                return DEBUGGING ? "rd = " + rd + ", rs1 = " + rs1 + ", imm = " + imm + ", memAddr = " + memAddr : null;
	}
	
	private String storeInstruction(int instr) throws BusErrorException {
		// General information
		int rs1 = (instr >> 15) & 0x1F;
		int rs2 = (instr >> 20) & 0x1F;
		int imm = ((instr >> 7) & 0x1F) | ((instr >> 25) << 5);
		if ((instr >> 31) == 1) {
			imm |= 0xFFFFF000; // Sign-extension if necessary
		}
		int memAddr = reg[rs1] + imm;
		if (DEBUGGING) {
			System.out.println("rs1 = " + rs1 + ", rs2 = " + rs2 + ", imm = " + imm + ", memAddr = " + memAddr);
		}
		// Determining the type of instruction
		int funct3 = (instr >> 12) & 0x7;
		// Value to store to memory
		int memValue = reg[rs2];
		switch (funct3) {
                    case 0x0: // SB
			memValue &= 0x000000FF;
                        if(running)
                            writeMemByte(memAddr, memValue);
			break;
                    case 0x1: // SH
			memValue &= 0x0000FFFF;
			writeMem16(memAddr, memValue);
			break;
                    case 0x2: // SW
                        if(running)
                            writeMem32(memAddr, memValue);
			break;
		}
                return DEBUGGING ? "rs1 = " + rs1 + ", rs2 = " + rs2 + ", imm = " + imm + ", memAddr = " + memAddr : null;
	}

	private String immediateInstruction(int instr) {
		// General information
		int rd = (instr >> 7) & 0x1F;
		int rs1 = (instr >> 15) & 0x1F;
		int imm = (instr >> 20);
		if ((imm >> 11) == 1) {
			imm |= 0xFFFFF000; // Sign-extension if necessary
		}
		if (DEBUGGING) {
			System.out.println("rd = " + rd + ", rs1 = " + rs1 + ", imm = " + imm);
		}
		// Determining the type of instruction
		int funct3 = (instr >> 12) & 0x7;
		switch (funct3) {
                    case 0x0: // ADDI
			reg[rd] = reg[rs1] + imm;
			break;
                    case 0x2: // SLTI (signed comparison)
			if (reg[rs1] < imm) {
				reg[rd] = 1;
			} else {
				reg[rd] = 0;
			}
			break;
                    case 0x3: // SLTIU (unsigned comparison)
			if (((long) reg[rs1] & 0xFFFFFFFFL) < ((long) imm & 0xFFFFFFFFL)) {
				reg[rd] = 1;
			} else {
				reg[rd] = 0;
			}
			break;
                    case 0x4: // XORI
			reg[rd] = reg[rs1] ^ imm;
			break;
                    case 0x6: // ORI
			reg[rd] = reg[rs1] | imm;
			break;
                    case 0x7: // ANDI
			reg[rd] = reg[rs1] & imm;
			break;
                    default:
			// Additional information
			int funct7 = (instr >> 25);
			int shamt = (instr >> 20) & 0x1F;
			if (DEBUGGING) {
				System.out.println("funct3 = " + funct3 + ", funct7 = " + funct7 + ", shamt = " + shamt);
			}
			if (funct3 == 0x1 && funct7 == 0x00) { // SLLI
				reg[rd] = (reg[rs1] << shamt);
				break;
			} else if (funct3 == 0x5 && funct7 == 0x00) { // SRLI
				reg[rd] = (reg[rs1] >>> shamt);
				break;
			} else { // SRAI
				reg[rd] = (reg[rs1] >> shamt);
				break;
			}
		}
                return DEBUGGING ? "rd = " + rd + ", rs1 = " + rs1 + ", imm = " + imm : null;
	}

	private String arithmeticInstruction(int instr) {
		// General information
		int rd = (instr >> 7) & 0x1F;
		int rs1 = (instr >> 15) & 0x1F;
		int rs2 = (instr >> 20) & 0x1F;
		if (DEBUGGING) {
			System.out.println("rd = " + rd + ", rs1 = " + rs1 + ", rs2 = " + rs2);
		}
		// Determining the type of instruction
		int funct3 = (instr >> 12) & 0x7;
		int funct7 = (instr >> 25);
		if (DEBUGGING) {
			System.out.println("funct3 = " + funct3 + ", funct7 = " + funct7);
		}
		switch (funct7) {
                    case 0x1: // MUL, DIV and so on
			long regrs1 = reg[rs1], regrs2 = reg[rs2];
			switch (funct3) {
                            case 0x0: // MUL
				reg[rd] = reg[rs1] * reg[rs2];
				break;
                            case 0x1: // MULH
				reg[rd] = (int) ((regrs1 * regrs2) >> 32) & 0xFFFFFFFF;
				break;
                            case 0x2: // MULHSU
				regrs2 &= 0xFFFFFFFFL;
				reg[rd] = (int) ((regrs1 * regrs2) >> 32) & 0xFFFFFFFF;
				break;
                            case 0x3: // MULHU
				regrs1 &= 0xFFFFFFFFL;
				regrs2 &= 0xFFFFFFFFL;
				reg[rd] = (int) ((regrs1 * regrs2) >> 32) & 0xFFFFFFFF;
				break;
                            case 0x4: // DIV
				if (reg[rs2] == 0) { // Division by zero
					reg[rd] = -1;
				} else {
					reg[rd] = reg[rs1] / reg[rs2];
				}
				break;
                            case 0x5: // DIVU
				if (reg[rs2] == 0) { // Division by zero
					reg[rd] = -1;
				} else {
					regrs1 &= 0xFFFFFFFFL;
					regrs2 &= 0xFFFFFFFFL;
					reg[rd] = (int) (regrs1 / regrs2);
				}
				break;
                            case 0x6: // REM
				if (reg[rs2] == 0) { // Remainder by zero
					reg[rd] = reg[rs1];
				} else {
					reg[rd] = reg[rs1] % reg[rs2];
				}
				break;
                            case 0x7: // REMU
				if (reg[rs2] == 0) { // Remainder by zero
					reg[rd] = reg[rs1];
				} else {
					regrs1 &= 0xFFFFFFFFL;
					regrs2 &= 0xFFFFFFFFL;
					reg[rd] = (int) (regrs1 % regrs2);
				}
				break;
			}
			break;
                    default: // ADD, SUB and so on
			switch (funct3) {
                            case 0x0: // ADD or SUB
				if (funct7 == 0x00) { // ADD
					reg[rd] = reg[rs1] + reg[rs2];
				} else { // SUB
					reg[rd] = reg[rs1] - reg[rs2];
				}
				break;
                            case 0x1: // SLL
				reg[rd] = (reg[rs1] << (reg[rs2] & 0x1F));
				break;
                            case 0x2: // SLT (signed comparison)
				if (reg[rs1] < reg[rs2]) {
					reg[rd] = 1;
				} else {
					reg[rd] = 0;
				}
				break;
                            case 0x3: // SLTU (unsigned comparison)
				if (rs1 == 0 && reg[rs2] != 0) { // See manual page 15
					reg[rd] = 1;
				} else {
					if (((long) reg[rs1] & 0xFFFFFFFFL) < ((long) reg[rs2] & 0xFFFFFFFFL)) {
						reg[rd] = 1;
					} else {
						reg[rd] = 0;
					}
				}
				break;
                            case 0x4: // XOR
				reg[rd] = reg[rs1] ^ reg[rs2];
				break;
                            case 0x5: // SRL or SRA
				if (funct7 == 0x00) { // SRL
					reg[rd] = (reg[rs1] >>> (reg[rs2] & 0x1F));
				} else { // SRA
					reg[rd] = (reg[rs1] >> (reg[rs2] & 0x1F));
				}
				break;
                            case 0x6: // OR
				reg[rd] = reg[rs1] | reg[rs2];
				break;
                            case 0x7: // AND
				reg[rd] = reg[rs1] & reg[rs2];
				break;
			}
			break;
		}
                return DEBUGGING ? "rd = " + rd + ", rs1 = " + rs1 + ", rs2 = " + rs2 : null;
	}

	private boolean ecallInstruction() {
		switch (reg[10]) {
                    case 1: // print_int
			System.out.println(reg[11]);
			return false;
                    case 4: // print_string
			return false;
                    case 9: // sbrk
			return false;
                    case 10: // exit
			return true;
                    case 11: // print_character
			System.out.println((char) reg[11]);
			return false;
                    default: // exit2
			reg[11] = 0;
			return true;
		}
	}

	public static void printBinary(String filePath) throws IOException {
		FileOutputStream fileStream = null;
		String filePathLocal = filePath.substring(0, filePath.lastIndexOf(".")) + "_reg.res";
		try {
			fileStream = new FileOutputStream(filePathLocal);
			for (int i = 0; i < reg.length; i++) {
				fileStream.write(intToByteArray(reg[i]));
				System.out.println("x" + i + " : " + reg[i]);
			}
		} catch (IOException e) {
			 Logger.getLogger(CPU.class.getName()).log(Level.SEVERE, null, e);
		} finally {
			if (fileStream != null) {
				fileStream.close();
			}
		}
		System.out.println("Binary register content is in file " + filePathLocal);
	}

	// From https://javadeveloperzone.com/java-basic/java-convert-int-to-byte-array/#2_int_to_byte_array 
	public static byte[] intToByteArray(int value) {
		ByteBuffer buffer = ByteBuffer.allocate(4);
		buffer.putInt(Integer.reverseBytes(value));
		return buffer.array();
	}

	public static void printFile(String filePath) throws IOException {
		PrintWriter writer = null;
		FileInputStream fileStream = null;
		DataInputStream dataStream = null;
		String filePathLocal = filePath.substring(0, filePath.lastIndexOf(".")) + "_reg.txt";
		if (DEBUGGING) {
			System.out.println("Printing register content to .txt");
		}
		try {
			writer = new PrintWriter(filePathLocal, "UTF-8");
			writer.println("Post-execution register content");
			for (int i = 0; i < reg.length; i++) {
				writer.println("x" + i + " : " + reg[i]);
			}
			fileStream = new FileInputStream(filePath.substring(0, filePath.indexOf(".")) + ".res");
			dataStream = new DataInputStream(fileStream);
			writer.println("\nExpected post-execution register content");
			for (int i = 0; i < reg.length; i++) {
				writer.println("x" + i + " : " + Integer.reverseBytes(dataStream.readInt()));
			}
		} catch (IOException e) {
			 Logger.getLogger(CPU.class.getName()).log(Level.SEVERE, null, e);
		} finally {
			if (writer != null) {
				writer.close();
			}
			if (dataStream != null) {
				dataStream.close();
			}
			if (fileStream != null) {
				fileStream.close();
			}
		}
		if (DEBUGGING) {
			System.out.println("Finished printing register content to .txt");
		}
		System.out.println("Register content is in file " + filePathLocal);
	}
}
