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
	Debug.out.println("NetInit: init IP");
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
	localAddress = myAddress;
        nic.open(null);
	if (localAddress == null) {
            DHCPClient dhcp = new DHCPClient(this, ether.getMacAddress());
            BOOTPFormat hdr = new BOOTPFormat(getUDPBuffer(300), 0);
            hdr.insertOp(BOOTPFormat.REQUEST);
            hdr.insertHtype((byte)1);
            hdr.insertHlen((byte)6); // ether address size
            int id = 2000;
            hdr.insertXid(id);
            hdr.insertHwaddr(ether.getMacAddress());
            DatagramPacket sendPacket = dhcp.createRequestPacket(hdr);
            InitialNaming.getInitialNaming().registerPortal(this, "NIC");
            DatagramSocket clientSocket = new DatagramSocket(68);
            for(int i = 0; i < 5; i++){
                Debug.out.println("DHCP: sending discover (attempt " + (i+1) + "/5)");
                clientSocket.send(sendPacket);
                byte[] receiveData = new byte[1024];
                DatagramPacket receivePacket = new DatagramPacket(receiveData, receiveData.length);
                clientSocket.setSoTimeout(2000);
                try {
                    clientSocket.receive(receivePacket);
                    Debug.out.println("DHCP: received reply, len=" + receivePacket.getLength());
                } catch (SocketTimeoutException e){
                    Debug.out.println("DHCP: timeout waiting for offer (attempt " + (i+1) + "/5)");
                    continue;
                }
                Memory buf = getUDPBuffer(380);
                buf.copyFromByteArray(receivePacket.getData(), 0, 34 + 8, buf.size() - 34 - 8);
                Debug.out.print("DHCP: reply bytes at BOOTP offset 42: ");
                for (int j = 0; j < 12; j++) Debug.out.print(Integer.toHexString(buf.get8(42+j) & 0xff) + " ");
                Debug.out.println("");
                localAddress = dhcp.processResponse(id, buf, clientSocket);
                Debug.out.println("DHCP: processResponse returned " + (localAddress == null ? "null" : localAddress.toString()));
                break;
            }
            if (localAddress == null) {
                Debug.out.println("BOOTP/DHCP failed, using fallback address 192.168.1.90");
                localAddress = new IPv4Address(new byte[]{(byte)192,(byte)168,(byte)1,(byte)90});
            }
	}
        Debug.out.println("IP address: " + localAddress.toString());
        ip.changeSourceAddress(localAddress);

        arp.register(ip);
        ip.setAddressResolution(arp);
        ether.registerConsumer(ip, "IP");
        ip.registerConsumer(icmp, "ICMP");
        ether.registerConsumer(arp, "ARP");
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
	Debug.out.println("scanning PCIBus for network devices...");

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
	    netinstance = new jx.netmanager.NetInit(nic, timerManager, bufs);
	    InitialNaming.getInitialNaming().registerPortal(netinstance, portalName);
	} catch(Exception e) {
	    throw new Error("Could not setup");
        }
    }
}
