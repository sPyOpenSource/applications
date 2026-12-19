package jCPU.RiscV;
import jCPU.Peripheral;
import java.io.InputStream;
import java.io.PrintStream;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * ESP32-C3 UART0, reduced to what console code needs.
 * <ul>
 *   <li>0x00 UART_FIFO_REG: a write transmits the byte, a read pops received input.</li>
 *   <li>0x1C UART_STATUS_REG: RXFIFO_CNT (bits 9:0) is the number of bytes waiting;
 *       TXFIFO_CNT (bits 25:16) is always 0, so the TX FIFO never looks full.</li>
 *   <li>Every other register reads back the last value written.</li>
 * </ul>
 */
public class UartPeripheral implements Peripheral {
    public static final int FIFO_REG = 0x00;
    public static final int STATUS_REG = 0x1C;

    private final PrintStream out;
    private final ConcurrentLinkedQueue<Byte> input = new ConcurrentLinkedQueue<>();
    private final byte[] registers = new byte[0x100];
    private Thread reader;
    private java.util.function.IntConsumer inputTap;   // guarded by this
    private final java.util.List<Integer> untapped = new java.util.ArrayList<>();
    public UartPeripheral() { this(System.in, System.out); }
    public UartPeripheral(InputStream in) { this(in, System.out); }
    public UartPeripheral(InputStream in, PrintStream out) {
        this.out = out;
        this.reader = new Thread(() -> { try { int b; while ((b = in.read()) != -1) received(b); } catch (Exception e) { System.err.println("UART reader error: " + e.getMessage()); } }, "uart-input-reader");
        this.reader.setDaemon(true); this.reader.start();
    }
    @Override public byte read(int offset) {
        if (offset == FIFO_REG) {
            Byte b = input.poll();
            return b == null ? 0 : b;
        }
        if (offset == STATUS_REG) {
            return (byte) Math.min(input.size(), 0xFF);
        }
        if (offset > STATUS_REG && offset < STATUS_REG + 4) {
            return 0;
        }
        return offset >= 0 && offset < registers.length ? registers[offset] : 0;
    }
    private synchronized void received(int b) {
        input.offer((byte) b);
        if (inputTap != null) {
            inputTap.accept(b);
        } else {
            untapped.add(b);
        }
    }

    /**
     * Also hands every byte read from this UART's input stream to {@code tap}
     * (e.g. another console), starting with any that arrived before.
     */
    public synchronized void tapInput(java.util.function.IntConsumer tap) {
        inputTap = tap;
        for (int b : untapped) {
            tap.accept(b);
        }
        untapped.clear();
    }

    /** The console stream this UART transmits to. */
    public PrintStream output() {
        return out;
    }

    /** Sends one byte out of the UART (what a write to the FIFO register does). */
    public void transmit(byte value) {
        out.print((char) (value & 0xFF));
        out.flush();
    }
    @Override public void write(int offset, byte value) {
        if (offset == FIFO_REG) {
            transmit(value);
        } else if (offset > 0 && offset < 4) {
            // upper bytes of a word store to the FIFO register: ignored
        } else if (offset >= 0 && offset < registers.length) {
            registers[offset] = value;
        }
    }
}
