package test.net;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

import jx.certbot.Certbot;
import jx.fs.FS;
import jx.net.tls.Entropy;
import jx.net.tls.TlsIdentity;
import jx.net.tls.TlsServer;
import jx.zero.Debug;

/** The web server over TLS 1.3, on port 443. Its certificate comes from {@link Certbot}. */
final class HttpsServer {

    private static final boolean DEBUG = false;
    private static final int PORT = 443;
    /** Connections at the same time; more are closed at once */
    private static final int MAX_CONNECTIONS = 16;

    private final FS fs;
    private final Certbot certbot;
    private int connections;

    private HttpsServer(FS fs) {
        this.fs = fs;
        this.certbot = new Certbot(fs);
    }

    static void start(FS fs) {
        final HttpsServer server = new HttpsServer(fs);
        new Thread("HttpsServer") {
            @Override
            public void run() {
                try {
                    server.serve();
                } catch (Throwable t) {
                    Debug.out.println("HttpsServer: stopped: " + t.getMessage());
                }
            }
        }.start();
    }

    private void serve() throws Exception {
        certbot.prepare();
        final ServerSocket serverSocket = new ServerSocket(PORT);
        Debug.out.println("HttpsServer: ready on port " + PORT);
        new Thread("Certbot") {
            @Override
            public void run() {
                certbot.run();
            }
        }.start();
        while (true) {
            try {
                final Socket socket = serverSocket.accept();
                new Thread("HttpsWorker") {
                    @Override
                    public void run() {
                        handle(socket);
                    }
                }.start();
            } catch (Throwable t) {
                // the client has given up during the connection
            }
        }
    }

    private void handle(Socket socket) {
        connections++;
        try {
            if (connections <= MAX_CONNECTIONS) {
                socket.setSoTimeout(WebServer.READ_TIMEOUT);
                final TlsIdentity identity = certbot.identity();
                final TlsServer tls = new TlsServer(socket.getInputStream(), socket.getOutputStream(),
                    identity, Entropy.next());
                tls.handshake();
                TCPWebWorker.processRequest(socket, tls.getInputStream(), tls.getOutputStream(), fs);
            }
        } catch (Throwable t) {
            // Usually a client that does not like the certificate or does not know TLS 1.3
            if (DEBUG || !(t instanceof IOException)) {
                Debug.out.println("HttpsServer: connection failed: " + t);
            }
        }
        try {
            socket.close();
        } catch (Throwable t) {
            // closed by the client already
        }
        connections--;
    }
}
