package jCPU.RiscV;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * ESP32-C3 USB Serial/JTAG controller (0x60043000) as a console, per ESP-IDF's
 * {@code usb_serial_jtag_reg.h}. The USB host is always attached and drains
 * output at once.
 * <ul>
 *   <li>0x00 EP1: a write sends a byte to the console, a read pops input.</li>
 *   <li>0x04 EP1_CONF: writing bit 0 (WR_DONE) flushes; bit 1
 *       (IN_EP_DATA_FREE) always reads 1; bit 2 (OUT_EP_DATA_AVAIL) is set
 *       while input is waiting.</li>
 *   <li>0x08 INT_RAW, 0x0C INT_ST, 0x10 INT_ENA, 0x14 INT_CLR: bit 3
 *       SERIAL_IN_EMPTY is raised at reset and by every flush; bit 2
 *       SERIAL_OUT_RECV_PKT is high while input is waiting.</li>
 *   <li>0x20 JFIFO_ST reads both JTAG FIFOs empty; 0x24 FRAM_NUM counts USB
 *       frames (one per millisecond), so the port looks connected.</li>
 *   <li>Every other register reads back the last value written.</li>
 * </ul>
 * Output goes to the console stream, or to a host attached with
 * {@link #attach} (e.g. a TCP client, see {@link Esp32c3TcpConsole}); a host
 * gets bytes when the firmware flushes (WR_DONE) or fills the 64-byte FIFO.
 */
public final class Esp32c3UsbSerialJtag implements RegisterPeripheral {
    public static final int EP1 = 0x00, EP1_CONF = 0x04, INT_RAW = 0x08, INT_ST = 0x0C;
    public static final int INT_ENA = 0x10, INT_CLR = 0x14, JFIFO_ST = 0x20, FRAM_NUM = 0x24;
    public static final int WR_DONE = 1, IN_EP_DATA_FREE = 1 << 1, OUT_EP_DATA_AVAIL = 1 << 2;
    public static final int INT_SERIAL_OUT_RECV_PKT = 1 << 2, INT_SERIAL_IN_EMPTY = 1 << 3;
    public static final int IN_FIFO_EMPTY = 1 << 2, OUT_FIFO_EMPTY = 1 << 6;

    private final PrintStream out;
    private final Esp32c3Clock clock;
    private final ConcurrentLinkedQueue<Byte> input = new ConcurrentLinkedQueue<>();
    private final int[] regs = new int[0x100 / 4];
    private int intRaw = INT_SERIAL_IN_EMPTY;
    public static final int FIFO_SIZE = 64;
    private volatile OutputStream host;
    private int unflushed;

    public Esp32c3UsbSerialJtag(PrintStream out, Esp32c3Clock clock) {
        this.out = out;
        this.clock = clock;
    }

    /** Sends output to {@code host} instead of the console stream, until {@link #detach}. */
    public void attach(OutputStream host) {
        this.host = host;
        unflushed = 0;
    }

    /** Output goes back to the console stream. */
    public void detach() {
        host = null;
    }

    public boolean attached() {
        return host != null;
    }

    private void send(int b) {
        OutputStream h = host;
        if (h == null) {
            out.write(b);
            out.flush();
            return;
        }
        try {
            h.write(b);
            if (++unflushed >= FIFO_SIZE) {
                flushHost();
            }
        } catch (IOException e) {
            detach();   // the host went away
        }
    }

    private void flushHost() {
        OutputStream h = host;
        unflushed = 0;
        if (h != null) {
            try {
                h.flush();
            } catch (IOException e) {
                detach();
            }
        }
    }

    /** Queues bytes as if the host had sent them. */
    public void receive(byte[] bytes) {
        for (byte b : bytes) {
            input.offer(b);
        }
    }

    private int raw() {
        return intRaw | (input.isEmpty() ? 0 : INT_SERIAL_OUT_RECV_PKT);
    }

    public boolean interruptPending() {
        return (raw() & regs[INT_ENA >> 2]) != 0;
    }

    @Override
    public int readWord(int offset) {
        switch (offset) {
        case EP1: {
            Byte b = input.poll();
            return b == null ? 0 : b & 0xFF;
        }
        case EP1_CONF: return IN_EP_DATA_FREE | (input.isEmpty() ? 0 : OUT_EP_DATA_AVAIL);
        case INT_RAW: return raw();
        case INT_ST: return raw() & regs[INT_ENA >> 2];
        case INT_CLR: return 0;
        case JFIFO_ST: return IN_FIFO_EMPTY | OUT_FIFO_EMPTY;
        case FRAM_NUM: return (int) (clock.ticks(1000) & 0x7FF);
        default: return offset >= 0 && offset < 0x100 ? regs[offset >> 2] : 0;
        }
    }

    @Override
    public void writeWord(int offset, int value) {
        switch (offset) {
        case EP1:
            send(value & 0xFF);
            break;
        case EP1_CONF:
            if ((value & WR_DONE) != 0) {
                flushHost();
                intRaw |= INT_SERIAL_IN_EMPTY;
            }
            break;
        case INT_CLR: intRaw &= ~value; break;
        case INT_RAW: case INT_ST: case JFIFO_ST: case FRAM_NUM: break; // read-only
        default:
            if (offset >= 0 && offset < 0x100) {
                regs[offset >> 2] = value;
            }
        }
    }
}
