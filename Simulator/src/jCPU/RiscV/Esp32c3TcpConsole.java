package jCPU.RiscV;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;

/**
 * Serves the simulated USB Serial/JTAG console on a TCP port, as if the
 * client were the USB host: what the client sends is received by the
 * firmware, what the firmware writes goes to the client. One client at a
 * time; while none is connected, output goes to the console stream. Listens
 * on the loopback interface only.
 * <p>
 * To talk to it with a serial-port tool, bridge the port to a pseudo
 * terminal, e.g. {@code socat pty,link=/tmp/esp32c3,raw,echo=0 tcp:127.0.0.1:PORT}.
 */
public final class Esp32c3TcpConsole implements Closeable {
    private final Esp32c3UsbSerialJtag usb;
    private final ServerSocket server;
    private final Thread acceptor;
    private volatile Socket client;

    /** Starts listening on {@code port} (0 picks a free port; see {@link #port()}).
     * @param usb
     * @param port
     * @throws java.io.IOException */
    public Esp32c3TcpConsole(Esp32c3UsbSerialJtag usb, int port) throws IOException {
        this.usb = usb;
        this.server = new ServerSocket(port, 1, InetAddress.getLoopbackAddress());
        this.acceptor = new Thread(this::serve, "usb-serial-jtag-tcp");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    public int port() {
        return server.getLocalPort();
    }

    public boolean connected() {
        return client != null;
    }

    private void serve() {
        while (!server.isClosed()) {
            try (Socket s = server.accept()) {
                s.setTcpNoDelay(true);
                client = s;
                usb.attach(new BufferedOutputStream(s.getOutputStream(), Esp32c3UsbSerialJtag.FIFO_SIZE));
                InputStream in = s.getInputStream();
                byte[] buf = new byte[256];
                int n;
                while ((n = in.read(buf)) > 0) {
                    usb.receive(java.util.Arrays.copyOf(buf, n));
                }
            } catch (IOException e) {
                // client gone or server closed: wait for the next client
            } finally {
                usb.detach();
                client = null;
            }
        }
    }

    @Override
    public void close() throws IOException {
        server.close();
        Socket c = client;
        if (c != null) {
            c.close();
        }
    }
}
