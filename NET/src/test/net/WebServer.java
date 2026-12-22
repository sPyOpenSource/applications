package test.net;

import jx.zero.*;
import jx.net.NetInit;
import java.net.Socket;
import java.net.ServerSocket;

import jx.fs.*;

public class WebServer {

    private static final boolean debug = false;

    /** A client that says nothing for so long is gone, in milliseconds */
    static final int READ_TIMEOUT = 30000;

    static NetInit net;
    static Memory fileBuf;
    static byte[] fbytes;
    Memory buffer;

    Naming naming = InitialNaming.getInitialNaming();
    FS fs = null;

    public static void main (String[] args) throws Exception {
	new WebServer(args);
    }

    static void usage() {
	Debug.out.println("[-verbose] [-port <port>] [-fs <FSName>] [-threads] [-dummyfiles] [-nohttps]");
    }

    public WebServer(String[] args) throws Exception {
	int port = 80;
	boolean opt_threads = true;
	String fsname = "USBFS";
	boolean opt_use_fs = true;
	boolean opt_dummyfiles = false;
	boolean opt_https = true;

        int length = 0;
        if(args != null) length = args.length;
        OUTER:
        for (int argc = 0; argc < length; argc++) {
            switch (args[argc]) {
                case "-fs":
                    argc++;
                    opt_use_fs = true;
                    fsname = args[argc];
                    break;
                case "-threads":
                    opt_threads = true;
                    break;
                case "-port":
                    argc++;
                    port = Integer.parseInt(args[argc]);
                    break;
                case "-nohttps":
                    opt_https = false;
                    break;
                case "-dummyfiles":
                    argc++;
                    opt_dummyfiles = true;
                    break;
                default:
                    Debug.out.println("Unknown option ignored: " + args[argc]);
                    break OUTER;
            }
        }

	// The network is set up before the components start, also if an adapter is plugged in later
	if (naming.lookup("NET") == null) {
	    Debug.out.println("WebServer: no network, not starting");
	    return;
	}

	if (opt_use_fs)	{
	    ; // Debug.out.println("Webserver: use filesystem with name " + fsname);
	    fs = (FS)LookupHelper.waitUntilPortalAvailable(naming, fsname);

	    // create buffer
	    MemoryManager memoryManager = (MemoryManager)InitialNaming.getInitialNaming().lookup("MemoryManager");
	    if (memoryManager == null) {
		Debug.out.println("WebServer: MemoryManager portal not available, waiting...");
		memoryManager = (MemoryManager)LookupHelper.waitUntilPortalAvailable(InitialNaming.getInitialNaming(), "MemoryManager");
	    }
	    buffer = memoryManager.alloc(1024);

	    if (opt_dummyfiles) {
		// create files
		createFile(fs, "index.html", 
			   "<html><head><title>JX index.html Testseite (FILEXX)</title><body bgcolor=ffffff>\n\n" +
			   "<center><h2>Herzlich willkommen auf der JX-FILE-Testseite</h2></center><br><br>\n" +
			   "Link zur <a href=page2.html>zweiten</a> Seite</body></html>\n");
		
		createFile(fs, "page2.html", 
			   "<html><head><title>JX Page2 (FILE)</title><body bgcolor=ffffff>\n\n" +
			   "<center><h2>Herzlich willkommen auf der JX-FILEXX-Testseite</h2></center><br><br>\n" +
			   "Link zur <a href=index.html>ersten</a> Seite</body></html>\n");
	    }
	}

	ServerSocket ssock = null;
	try {
	    ssock = new ServerSocket(port);
	} catch (Throwable t) {
	    Debug.out.println("WebServer: could not create ServerSocket on port " + port + ": " + t.getClass().getName() + ": " + t.getMessage());
	    throw new Error("WebServer: could not create ServerSocket on port " + port, t);
	}

	// Certificates come with the help of the server above, so it is there first
	if (opt_https && fs != null) HttpsServer.start(fs);

	if (!opt_threads) Debug.out.println("Webserver: use one domain per connection");

	// accept conections
	while (true) {
	    if (debug) Debug.out.println("Network: accept() called");
            try{
                final Socket sock = ssock.accept();
                if (debug) Debug.out.println("Network: got new connection");
                if (opt_threads)
                    startWorkerThread(sock);
                else
                    startWorkerDomain(sock);
            } catch (Throwable t){
                Debug.out.println("WebServer: accept() failed: " + t.getClass().getName() + ": " + t.getMessage() + "; continuing");
            }
	}
    }

    private void createFile(FS fs, String name, String contents) throws Exception {
	fs.create(name, InodeImpl.S_IWUSR|InodeImpl.S_IRUGO);
	Node inode = (Node)fs.lookup(name);
	byte[] b = contents.getBytes();
	buffer.copyFromByteArray(b, 0, 0, b.length);
	inode.write(buffer, 0, b.length);
	inode.decUseCount();
    }
         
    private void startWorkerThread(final Socket sock)  {
        new Thread ("WebWorker"){
            @Override
            public void run() {
                try {
                    sock.setSoTimeout(READ_TIMEOUT);
                    TCPWebWorker.processRequest(sock, fs);
                } catch(Throwable e) {
                    Debug.out.println("WebServer: worker thread failed: " + e.getMessage());
                    try {
                        sock.close();
                    } catch (Throwable t) {
                        // the connection is gone already
                    }
                }
            }
        }.start();
    }

    private void startWorkerDomain(final Socket sock){
	String domainName = "Servlet";
	String mainLib = "init2.jll";
	String startClass = "test/net/TCPWebWorker";
	String[] argv = new String[0];
	Object[] portals = new Object [] { sock, fs };
	boolean useChunkedGC = false;
	int codesize = 10000;
	try {
	    if (useChunkedGC) {
		int HeapInitialSize = 40000;
		int HeapChunkSize = 10000;
		int StartGCSize = 80000;
		Domain domain = DomainStarter.createDomain(domainName, mainLib, startClass, (String)null, HeapInitialSize, HeapChunkSize, StartGCSize, argv, portals);
	    } else {
		int HeapSize = 400000;
		Domain domain = DomainStarter.createDomain(domainName, mainLib, startClass, HeapSize, codesize, argv, portals);
	    }
	} catch (Exception e) {
	    Debug.out.println("WebServer: could not start worker domain: " + e.getMessage());
	}
    }

}
