package jCPU.x86;

import jCPU.Peripheral;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.io.InputStream;

public class X86UartPeripheral implements Peripheral {
    private static final int COM1_BASE = 0x3F8;
    private final ConcurrentLinkedQueue<Byte> inputBuffer = new ConcurrentLinkedQueue<>();
    private final int basePort;

    public X86UartPeripheral() {
        this(COM1_BASE);
    }

    public X86UartPeripheral(int basePort) {
        this.basePort = basePort;
        Thread readerThread = new Thread(() -> {
            // A serial line carries bytes: pass them on without decoding them as text.
            try (InputStream in = System.in) {
                while (true) {
                    int c = in.read();
                    if (c == -1) break;
                    inputBuffer.add((byte) c);
                }
            } catch (Exception e) {
                System.err.println("UART reader error: " + e.getMessage());
            }
        });
        readerThread.setDaemon(true);
        readerThread.start();
    }

    /* 16550 registers that software writes and reads back.  Operating
     * systems look for a UART by writing the scratch register and reading
     * it again, and set the baud rate with DLAB (LCR bit 7) set, when
     * offsets 0 and 1 are the divisor latch instead of data and IER. */
    private int ier;            // interrupt enable (offset 1)
    private int lcr;            // line control (offset 3)
    private int mcr;            // modem control (offset 4)
    private int scratch;        // scratch (offset 7)
    private int divisor = 12;   // 9600 baud
    private boolean fifo;       // FCR bit 0

    private boolean dlab() {
        return (lcr & 0x80) != 0;
    }

    @Override
    public synchronized byte read(int port) {
        int offset = port - basePort;
        switch (offset) {
            case 0:
                if (dlab()) {
                    return (byte) divisor;
                }
                Byte b = inputBuffer.poll();
                return b == null ? 0 : b;
            case 1:
                return (byte) (dlab() ? divisor >> 8 : ier);
            case 2: // interrupt identification: none pending, FIFO state
                return (byte) (0x01 | (fifo ? 0xC0 : 0));
            case 3:
                return (byte) lcr;
            case 4:
                return (byte) mcr;
            case 5: // line status: data ready, transmitter always empty
                return (byte) ((inputBuffer.isEmpty() ? 0 : 1) | 0x60);
            case 6: // modem status: CTS, DSR and DCD asserted
                return (byte) 0xB0;
            case 7:
                return (byte) scratch;
            default:
                return 0;
        }
    }

    /** @return true if a received byte is waiting to be read. */
    public boolean hasInput() {
        return !inputBuffer.isEmpty();
    }

    /**
     * Look at the next received byte without consuming it.
     *
     * @return the next byte (0-255) or -1 if the buffer is empty
     */
    public int peekInput() {
        Byte b = inputBuffer.peek();
        return b == null ? -1 : (b & 0xFF);
    }

    /**
     * Remove and return the next received byte.
     *
     * @return the byte (0-255) or -1 if the buffer is empty
     */
    public int pollInput() {
        Byte b = inputBuffer.poll();
        return b == null ? -1 : (b & 0xFF);
    }

    @Override
    public synchronized void write(int port, byte value) {
        int offset = port - basePort;
        int v = value & 0xFF;
        switch (offset) {
            case 0:
                if (dlab()) {
                    divisor = (divisor & 0xFF00) | v;
                } else {                    // transmit
                    System.out.print((char) v);
                    System.out.flush();
                }
                break;
            case 1:
                if (dlab()) {
                    divisor = (divisor & 0xFF) | (v << 8);
                } else {
                    ier = v & 0x0F;
                }
                break;
            case 2:                         // FIFO control
                fifo = (v & 1) != 0;
                break;
            case 3:
                lcr = v;
                break;
            case 4:
                mcr = v & 0x1F;
                break;
            case 7:
                scratch = v;
                break;
            default:
                break;
        }
    }
}
