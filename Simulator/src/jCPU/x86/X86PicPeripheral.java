package jCPU.x86;

import jCPU.Peripheral;

/**
 * The two cascaded Intel 8259A programmable interrupt controllers of a PC:
 * the master at ports 0x20/0x21 with IRQ 0-7, the slave at 0xA0/0xA1 with
 * IRQ 8-15 on the master's IRQ 2.
 *
 * <p>Devices drive their IRQ line with {@link #setIrq(int, boolean)}, or send
 * an edge with {@link #pulseIrq(int)} (the timer).  A rising edge sets the
 * line's bit in the IRR; when an unmasked request has a higher priority than
 * every interrupt in service, the core is told an interrupt is pending, and
 * the CPU takes its vector with {@link #acknowledge()} (INTA) before it runs
 * the next instruction with IF set.  The guest ends the interrupt with an EOI
 * (OCW2), unless it chose automatic EOI in ICW4.</p>
 *
 * <p>Implemented: the ICW1-ICW4 initialisation sequence, the mask (OCW1),
 * specific and non-specific EOI (OCW2), reading IRR or ISR (OCW3) and fully
 * nested priorities.  Not implemented: priority rotation, special mask mode,
 * level-triggered mode and polling.</p>
 */
public class X86PicPeripheral implements Peripheral, X86Core.InterruptController
{
    public static final int MASTER = 0x20;
    public static final int SLAVE = 0xA0;
    private static final int CASCADE = 2;

    private final X86Core core;
    private final Chip master = new Chip(0x08);     // the BIOS's real-mode vectors
    private final Chip slave = new Chip(0x70);

    private static final class Chip
    {
        int irr;            // requests
        int isr;            // in service
        int imr = 0xFF;     // masked; everything until the guest unmasks it
        int lines;          // current level of each input
        int base;           // vector of IRQ 0 of this chip
        int initStep;       // 0 = ready, 1-3 = expecting ICW2-ICW4
        boolean needIcw4;
        boolean single;
        boolean autoEoi;
        boolean readIsr;

        Chip(int base)
        {
            this.base = base;
        }

        /** The IRQ this chip would raise now, or -1: fully nested priorities, 0 highest. */
        int pending(int extraRequests)
        {
            int req = (irr | extraRequests) & ~imr;
            if (req == 0) {
                return -1;
            }
            for (int i = 0; i < 8; i++) {
                int bit = 1 << i;
                if ((isr & bit) != 0) {
                    return -1;          // something of higher priority is in service
                }
                if ((req & bit) != 0) {
                    return i;
                }
            }
            return -1;
        }

        void eoi(int irq)
        {
            isr &= ~(1 << irq);
        }

        void nonSpecificEoi()
        {
            if (isr != 0) {
                isr &= isr - 1;         // the highest priority in service is the lowest bit
            }
        }
    }

    public X86PicPeripheral(X86Core core)
    {
        this.core = core;
    }

    /* ---------------- device side ---------------- */

    /** Drive IRQ line {@code irq} (0-15); a rising edge makes a request. */
    public synchronized void setIrq(int irq, boolean high)
    {
        Chip c = irq < 8 ? master : slave;
        int bit = 1 << (irq & 7);
        boolean was = (c.lines & bit) != 0;
        if (high && !was) {
            c.lines |= bit;
            c.irr |= bit;
        } else if (!high && was) {
            c.lines &= ~bit;
            c.irr &= ~bit;              // the request went away before it was taken
        }
        update();
    }

    /** A short pulse on IRQ line {@code irq}: a request even if nobody lowers the line. */
    public synchronized void pulseIrq(int irq)
    {
        Chip c = irq < 8 ? master : slave;
        c.irr |= 1 << (irq & 7);
        update();
    }

    private int slaveRequest()
    {
        return slave.pending(0) >= 0 ? 1 << CASCADE : 0;
    }

    private int masterPending()
    {
        return master.pending(master.single ? 0 : slaveRequest());
    }

    private void update()
    {
        core.setInterruptPending(masterPending() >= 0);
    }

    /* ---------------- CPU side ---------------- */

    @Override
    public synchronized int acknowledge()
    {
        int irq = masterPending();
        int vector;
        if (irq < 0) {
            vector = -1;
        } else if (irq == CASCADE && !master.single && slave.pending(0) >= 0) {
            int s = slave.pending(0);
            slave.irr &= ~(1 << s);
            if (!slave.autoEoi) {
                slave.isr |= 1 << s;
            }
            if (!master.autoEoi) {
                master.isr |= 1 << CASCADE;
            }
            vector = slave.base + s;
        } else {
            master.irr &= ~(1 << irq);
            if (!master.autoEoi) {
                master.isr |= 1 << irq;
            }
            vector = master.base + irq;
        }
        update();
        return vector;
    }

    /* ---------------- I/O ports ---------------- */

    @Override
    public synchronized byte read(int port)
    {
        Chip c = (port & 0xF0) == SLAVE ? slave : master;
        if ((port & 1) == 0) {
            return (byte) (c.readIsr ? c.isr : c.irr);
        }
        return (byte) c.imr;
    }

    @Override
    public synchronized void write(int port, byte value)
    {
        Chip c = (port & 0xF0) == SLAVE ? slave : master;
        int v = value & 0xFF;
        if ((port & 1) == 0) {
            if ((v & 0x10) != 0) {              // ICW1: start initialisation
                c.initStep = 1;
                c.needIcw4 = (v & 0x01) != 0;
                c.single = (v & 0x02) != 0;
                c.imr = 0;
                c.isr = 0;
                c.irr = 0;
                c.autoEoi = false;
                c.readIsr = false;
            } else if ((v & 0x08) != 0) {       // OCW3
                if ((v & 0x02) != 0) {
                    c.readIsr = (v & 0x01) != 0;
                }
            } else {                            // OCW2
                switch (v >> 5) {
                    case 1:                     // non-specific EOI
                    case 5:                     // rotate on non-specific EOI
                        c.nonSpecificEoi();
                        break;
                    case 3:                     // specific EOI
                    case 7:                     // rotate on specific EOI
                        c.eoi(v & 7);
                        break;
                    default:
                        break;
                }
            }
        } else {
            switch (c.initStep) {
                case 1:                         // ICW2: vector base
                    c.base = v & 0xF8;
                    c.initStep = c.single ? (c.needIcw4 ? 3 : 0) : 2;
                    break;
                case 2:                         // ICW3: cascade wiring
                    c.initStep = c.needIcw4 ? 3 : 0;
                    break;
                case 3:                         // ICW4
                    c.autoEoi = (v & 0x02) != 0;
                    c.initStep = 0;
                    break;
                default:                        // OCW1: mask
                    c.imr = v;
                    break;
            }
        }
        update();
    }
}
