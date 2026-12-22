package jx.netmanager;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.SocketTimeoutException;

import jx.net.protocol.ether.*;
import jx.net.protocol.ip.*;
import jx.net.protocol.arp.*;
import jx.net.protocol.udp.UDP;
import jx.net.protocol.bootp.*;
import jx.net.protocol.tcp.*;

import jx.net.IPAddress;
import jx.net.UnknownAddressException;
import jx.net.IPProducer;
import jx.net.EtherProducer;
import jx.net.IPv4Address;

import jx.devices.DeviceFinder;
import jx.devices.net.NetworkDevice;
import jx.devices.pci.PCIAccess;

import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.InitialNaming;
import jx.zero.Service;
import jx.zero.*;
import jx.zero.debug.Dump;

import jx.timer.TimerManager;

// --- DEVICE DRIVERS ---

// lance
import jx.net.devices.lance.*;

// emulated device
import jx.net.protocol.icmp.ICMP;
import org.jnode.net.ipv4.dhcp.DHCPClient;

public class NetInit implements jx.net.NetInit, Service {
    // Transport layer
    private TCP tcp;
    UDP udp;
    
    // Internet layer
    ICMP icmp;
    IP ip;
    ARP arp;
    private IPAddress localAddress;
    /** For addresses outside of the own network, null if there is none */
    private volatile IPv4Address gateway;
    private volatile byte[] subnetMask;
    /** The name servers of the network, from DHCP; the gateway if there are none */
    private volatile byte[][] nameServers;
    private final DNSResolver resolver = new DNSResolver(this);
    /** The time of day, from a time server */
    private NTPClient ntp;
    private static final IPAddress FALLBACK_ADDRESS =
        new IPv4Address(new byte[]{(byte)192,(byte)168,(byte)1,(byte)90});
    private static final int FIRST_ATTEMPTS = 5;
    private static final int MORE_ATTEMPTS = 15;

    /** The network that was started last, null if there is none */
    private static volatile NetInit current;
    private volatile boolean asking;
    private volatile boolean answered;

    // Data link layer
    Ether ether;
    
    MemoryManager memMgr = (MemoryManager) InitialNaming.getInitialNaming().lookup("MemoryManager");
    CPUManager cpuManager = (CPUManager) InitialNaming.getInitialNaming().lookup("CPUManager");

    public NetInit(NetworkDevice nic, TimerManager timerManager, Memory[] bufs) throws Exception {
	this(nic, timerManager, bufs, null); 
    }
    
    public NetInit(NetworkDevice nic, TimerManager timerManager, Memory[] bufs, IPAddress myAddress) throws Exception {
	// nic
	ether = new Ether(nic, nic.getMACAddress());
	nic.registerNonBlockingConsumer(ether.getNonBlockingReceiver(bufs)); // buffered

	arp = new ARP(ether, null, timerManager, false);
	; // Debug.out.println("NetInit: init IP");
	ip = new IP((EtherProducer)ether); // avoid splitting
        icmp = new ICMP(null, ether, this);
        icmp.register(ip);
        
	udp = new UDP((IPProducer)ip); //TODO: no need for transmitter
        tcp = new TCP((IPProducer)ip, this, timerManager);
        
	// connect ARP with Ether
	if (!ether.registerConsumerEther(arp, "ARP")) {
	    Debug.out.println("ARP: couldn't register at etherLayer!!");
	    throw new Error();
	}

	// now network system is configured and we can start using it (e.g. bootp)
	Debug.out.println("NetInit: Waiting 3 seconds...");
	//timerManager.unblockInMillis(cpuManager.getCPUState(), 3000);
	/* cpuManager.block(); */ // DANGER: lost-update problem (FIXME)
	for (int i = 0; i < 3000; i++) cpuManager.yield();

	// boot
        nic.open(null);
        InitialNaming.getInitialNaming().registerPortal(this, "NIC");
	if (myAddress == null)
            configure(FIRST_ATTEMPTS);
        else
            setLocalAddress(myAddress);

        arp.register(ip);
        ip.setAddressResolution(arp);
        ether.registerConsumer(ip, "IP");
        ip.registerConsumer(icmp, "ICMP");
        ether.registerConsumer(arp, "ARP");

        ntp = new NTPClient(this, timerManager);
        ntp.start();
    }

    /**
     * Ask for an address again, because the device is connected to another network now. A server
     * needs some time after the connection, so this is patient.
     * @throws Exception
     */
    public void configure() throws Exception {
        ip.changeSourceAddress(null);
        arp.clearCache();
        configure(MORE_ATTEMPTS);
        if (ntp != null) {
            ntp.networkChanged();
        }
    }

    /**
     * The time of day, from a time server on the internet (NTP).
     * @return seconds since 1970-01-01 00:00 UTC, or 0 while no server has answered
     */
    @Override
    public int currentTimeSeconds() {
        final NTPClient client = ntp;
        return client == null ? 0 : client.currentTimeSeconds();
    }

    public static NetInit getCurrent() {
        return current;
    }

    /** The addresses, some lines of text for the user */
    public String getDescription() {
        final byte[] mac = ether.getMacAddress();
        int bits = 0;
        for (int i = 0; i < mac.length; i++) {
            bits |= mac[i];
        }
        if (bits == 0) {
            return "There is no network card."; // init starts the network without one, too
        }
        final StringBuffer s = new StringBuffer();
        final IPAddress own = localAddress;
        final IPAddress router = gateway;
        final byte[][] servers = nameServers;
        if (asking) {
            s.append("Asking for an address...");
        } else {
            s.append("Address: ").append(own == null ? "none" : own.toString());
            if (!answered) {
                s.append(" (no DHCP server has answered)");
            }
        }
        if (router != null) {
            s.append("\nGateway: ").append(router.toString());
        }
        if (servers != null && servers.length > 0) {
            s.append("\nName server: ");
            for (int i = 0; i < servers.length; i++) {
                s.append(i == 0 ? "" : ", ").append(new IPv4Address(servers[i]).toString());
            }
        }
        s.append("\nCard: ");
        for (int i = 0; i < mac.length; i++) {
            s.append(i == 0 ? "" : ":").append("0123456789abcdef".charAt(mac[i] >> 4 & 15));
            s.append("0123456789abcdef".charAt(mac[i] & 15));
        }
        return s.toString();
    }

    private void configure(int attempts) throws Exception {
        asking = true;
        try {
            askForAddress(attempts);
        } finally {
            asking = false;
        }
    }

    private void askForAddress(int attempts) throws Exception {
        final int id = 2000;
        IPAddress address = null;
        gateway = null;
        nameServers = null;
        resolver.clear();
        for (int i = 1; i <= attempts && address == null; i++) {
            // With the hardware address of this moment: the device can be exchanged meanwhile
            DHCPClient dhcp = new DHCPClient(this, ether.getMacAddress());
            BOOTPFormat hdr = new BOOTPFormat(getUDPBuffer(300), 0);
            hdr.insertOp(BOOTPFormat.REQUEST);
            hdr.insertHtype((byte)1);
            hdr.insertHlen((byte)6); // ether address size
            hdr.insertXid(id);
            hdr.insertHwaddr(ether.getMacAddress());
            DatagramPacket sendPacket = dhcp.createRequestPacket(hdr);
            DatagramSocket clientSocket = new DatagramSocket(68);
            try {
                //Debug.out.println("DHCP: sending discover (attempt " + i + "/" + attempts + ")");
                clientSocket.send(sendPacket);
                byte[] receiveData = new byte[1024];
                DatagramPacket receivePacket = new DatagramPacket(receiveData, receiveData.length);
                clientSocket.setSoTimeout(2000);
                clientSocket.receive(receivePacket);
                //Debug.out.println("DHCP: received reply, len=" + receivePacket.getLength());
                Memory buf = getUDPBuffer(380);
                buf.copyFromByteArray(receivePacket.getData(), 0, 34 + 8, buf.size() - 34 - 8);
                address = dhcp.processResponse(id, buf, clientSocket);
                if (address != null) {
                    setGateway(dhcp.getSubnetMask(), dhcp.getRouter());
                    setNameServers(dhcp.getDNS());
                }
                //Debug.out.println("DHCP: processResponse returned " + (address == null ? "null" : address.toString()));
            } catch (SocketTimeoutException e) {
                Debug.out.println("DHCP: timeout waiting for offer (attempt " + i + "/" + attempts + ")");
            } finally {
                clientSocket.close();
            }
        }
        answered = address != null;
        if (address == null) {
            address = (localAddress != null) ? localAddress : FALLBACK_ADDRESS;
            Debug.out.println("BOOTP/DHCP failed, using address " + address.toString());
        }
        setLocalAddress(address);
        if (gateway != null) {
            try {
                arp.lookup(gateway); // the answer is in the cache when the first packet is sent
            } catch (UnknownAddressException ex) {
                // the question is sent now
            }
        }
    }

    private void setGateway(byte[] mask, byte[] router) {
        if (mask != null && mask.length == 4 && router != null && router.length >= 4) {
            subnetMask = mask;
            gateway = new IPv4Address(new byte[] {router[0], router[1], router[2], router[3]});
            Debug.out.println("Gateway: " + gateway);
        }
    }

    private void setNameServers(byte[] dns) {
        final int count = dns == null ? 0 : dns.length / 4;
        final byte[][] servers = new byte[count][];
        for (int i = 0; i < count; i++) {
            servers[i] = new byte[] {dns[4 * i], dns[4 * i + 1], dns[4 * i + 2], dns[4 * i + 3]};
            Debug.out.println("Name server: " + new IPv4Address(servers[i]));
        }
        nameServers = servers;
    }

    /**
     * The IPv4 address of a host name, from the name servers of the network.
     * @return the address, or null if the name has none or no server answers
     */
    @Override
    public IPAddress resolve(String name) {
        return resolve(name, true);
    }

    /** As {@link #resolve(String)}, but without a message when no server answers. */
    IPAddress resolveQuietly(String name) {
        return resolve(name, false);
    }

    private IPAddress resolve(String name, boolean report) {
        // This host itself: its own address, which its sockets and server sockets use
        final IPAddress own = localAddress;
        final String n = name == null ? "" : name.trim().toLowerCase();
        if (own != null && (n.equals("localhost") || n.startsWith("127."))) {
            return own;
        }
        // The servers from DHCP, then the gateway, which often is one too, then public
        // servers: a router may hand out a name server that does not answer
        final byte[][] dhcp = nameServers;
        final IPv4Address router = gateway;
        final int count = dhcp == null ? 0 : dhcp.length;
        final byte[][] all = new byte[count + 1 + PUBLIC_NAME_SERVERS.length][];
        int found = 0;
        for (int i = 0; i < count; i++) {
            found = addServer(all, found, dhcp[i]);
        }
        if (router != null) {
            found = addServer(all, found, router.getBytes());
        }
        for (int i = 0; i < PUBLIC_NAME_SERVERS.length; i++) {
            found = addServer(all, found, PUBLIC_NAME_SERVERS[i]);
        }
        final byte[][] servers = new byte[found][];
        for (int i = 0; i < found; i++) {
            servers[i] = all[i];
        }
        return resolver.resolve(name, servers, report);
    }

    /** Name servers on the internet, asked when the local ones do not answer. */
    private static final byte[][] PUBLIC_NAME_SERVERS = {
        {1, 1, 1, 1},
        {8, 8, 8, 8},
    };

    /** Adds a server to the list unless it is already in it; returns the new count. */
    private static int addServer(byte[][] list, int n, byte[] server) {
        if (server == null || server.length != 4) {
            return n;
        }
        for (int i = 0; i < n; i++) {
            if (sameAddress(list[i], server)) {
                return n;
            }
        }
        list[n] = server;
        return n + 1;
    }

    private static boolean sameAddress(byte[] a, byte[] b) {
        return a[0] == b[0] && a[1] == b[1] && a[2] == b[2] && a[3] == b[3];
    }

    /** Is the address this host's own one? Packets for it take the loopback. */
    boolean isOwnAddress(IPAddress address) {
        final IPAddress own = localAddress;
        return own != null && address != null && own.getAddress() == address.getAddress();
    }

    /** @return the address in the own network that gets the packets for an address */
    IPAddress getNextHop(IPAddress dst) {
        final IPAddress router = gateway;
        final IPAddress local = ip.getOwnAddress();
        final byte[] mask = subnetMask;
        if (router == null || local == null) return dst;
        final byte[] a = dst.getBytes();
        final byte[] b = local.getBytes();
        boolean broadcast = true;
        boolean same = true;
        for (int i = 0; i < 4; i++) {
            if (a[i] != (byte) 255) broadcast = false;
            if (((a[i] ^ b[i]) & mask[i]) != 0) same = false;
        }
        return (same || broadcast) ? dst : router;
    }

    private void setLocalAddress(IPAddress address) {
        Debug.out.println("IP address: " + address.toString());
        localAddress = address;
        ip.changeSourceAddress(address);
        tcp.changeLocalAddress(address);
    }

    public jx.net.protocol.tcp.TCP getTCP() {
        return tcp;
    }

    @Override
    public jx.net.TCPSocket getTCPSocket(int port, IPAddress ip, Memory[] bufs) {
        return new TCPSocket(tcp, port, ip, bufs);
    }

    @Override
    public jx.net.UDPReceiver getUDPReceiver(int port, Memory[] bufs) { 
	return new UDPReceiver(this, port, bufs, false); // avoidSplitting 
    }
    
    @Override
    public jx.net.UDPSender getUDPSender(int localPort, IPAddress dst, int remotePort) {
        try {
            return new UDPSender(this, localPort, dst, remotePort);
        } catch (UnknownAddressException ex) {
            //Logger.getLogger(NetInit.class.getName()).log(Level.SEVERE, null, ex);
            return null;
        }
    }

    @Override
    public jx.net.IPReceiver getIPReceiver(Memory[] bufs) { 
	return new IPReceiver(this, bufs); 
    }
    
    @Override
    public jx.net.IPReceiver getIPReceiver(Memory[] bufs, String proto) { 
	return new IPReceiver(this, bufs, proto); 
    }

    /* akbp
    public jx.net.IPSender getIPSender(IPAddress dst) throws UnknownAddressException {
	return new IPSender(this, dst);
    }
    */

    @Override
    public jx.net.IPSender getIPSender(IPAddress dst, int id) {
        try {
            return new IPSender(this, dst, id);
        } catch (UnknownAddressException ex) {
            //Logger.getLogger(NetInit.class.getName()).log(Level.SEVERE, null, ex);
            return null;
        }
    }

    @Override
    public Memory getTCPBuffer() {
        return memMgr.alloc(1514);
    }

    @Override
    public Memory getUDPBuffer() {
        return memMgr.alloc(1514);
    }

    /*@Override
    public Memory getTCPBuffer() {
        return getTCPBuffer(1514 - (14 + 20 + 20));
    }*/

    public Memory getTCPBuffer(int size) {
        Memory buf = getIPBuffer(size + 20);
        return buf;
    }

    // TODO: make this independent from Ethernet
    /*@Override
    public Memory getUDPBuffer() {
	return getUDPBuffer(1514 - (14 + 20 + 8));
    }*/
    
    @Override
    public Memory getUDPBuffer(int size) {
	Memory buf = memMgr.alloc(size);// ETHER FRAME SIZE   // 14+20+8 + size);
	return buf;
    }

    // TODO: make this independent from Ethernet
    @Override
    public Memory getIPBuffer() {
	return getIPBuffer(1514 - (14 + 20));
    }
    
    @Override
    public Memory getIPBuffer(int size) {
	Memory buf = memMgr.alloc(1514);// ETHER FRAME SIZE   // 14+20+8 + size);
	Memory[] arr = new Memory[3];
	buf.split3(14 + 20, size, arr); /* parts size: 14+20, size, rest */
	Memory[] arr1 = new Memory[2];
	arr[0].split2(14, arr1); /* parts size: 14, 20 */
	//cpuManager.dump("IPBUFFER: ", arr[1]);
	return arr[1];
    }


    @Override
    public IPAddress getLocalAddress() {
	return localAddress;
    }


    public static void init(final Naming naming, String[] args) {
	//final SleepManager sleepManager = new SleepManagerImpl();
	
	//final CPUManager cpuManager = (CPUManager) naming.lookup("CPUManager");
	PCIAccess bus = (PCIAccess)LookupHelper.waitUntilPortalAvailable(naming, "PCIAccess");
	//bus.dumpDevices();
	; // Debug.out.println("scanning PCIBus for network devices...");

	DeviceFinder[] finders = { 
	    //new EmulNetFinder(args[1], args[2]),
	    //new ComInit(timerManager, /*sleepManager*/null, null),
	    new LanceFinder(),
	};
        
	NetworkDevice[] nics = null;
        for (DeviceFinder finder : finders) {
            nics = (NetworkDevice[]) finder.find(naming);
            if (nics != null && nics.length != 0) break;
        }
	if (nics == null || nics.length == 0) {
	    throw new RuntimeException("no supported PCI network card (there is only a driver for AMD PCnet, PCI 1022:2000)");
	}
	start(naming, nics[0], args[0]);
    }

    /**
     * Start the network protocols on a network device.
     * @param naming
     * @param nic
     * @param portalName the name of the portal to register
     */
    public static void start(Naming naming, NetworkDevice nic, String portalName) {
        start(naming, nic, portalName, true);
    }

    /**
     * Start the network protocols on a network device.
     * @param naming
     * @param nic
     * @param portalName the name of the portal to register
     * @param connected false if there is no network yet. Call {@link #configure()} later.
     * @return the network
     */
    public static NetInit start(Naming naming, NetworkDevice nic, String portalName, boolean connected) {
        final MemoryManager memMgr = (MemoryManager) naming.lookup("MemoryManager");
	final TimerManager timerManager = (TimerManager)LookupHelper.waitUntilPortalAvailable(naming, "TimerManager");

	nic.setReceiveMode(NetworkDevice.RECEIVE_MODE_INDIVIDUAL);

	Debug.out.print("Ethernet address: ");
	Dump.xdump(nic.getMACAddress(), 6);

	jx.netmanager.NetInit netinstance;
	try {
	    Memory[] bufs = new Memory[30];
	    for(int i = 0; i < bufs.length; i++) {
		bufs[i] = memMgr.alloc(1514);
	    }
	    netinstance = new jx.netmanager.NetInit(nic, timerManager, bufs, connected ? null : FALLBACK_ADDRESS);
	    current = netinstance;
	    InitialNaming.getInitialNaming().registerPortal(netinstance, portalName);
	    return netinstance;
	} catch(Exception e) {
	    throw new Error("Could not setup");
        }
    }
}
