package jx.netmanager;

import jx.zero.*;
import jx.net.PacketsConsumer;
import jx.net.PacketsConsumer1;
import jx.net.IPAddress;
import jx.net.UnknownAddressException;
import jx.net.protocol.ip.IP;

/**
 * UDP communication endpoint
 * @author Michael Golm
 */
class UDPSender implements jx.net.UDPSender, Service {
    PacketsConsumer udpSender;
    PacketsConsumer1 udpSender1;
    int localPort;
    IPAddress dst;
    int remotePort;

    UDPSender(NetInit net, int localPort, IPAddress dst, int remotePort) throws UnknownAddressException  {
	this.localPort = localPort;
	this.remotePort = remotePort;
	this.dst = dst;
	PacketsConsumer ipLayer;
	PacketsConsumer etherLayer;
	PacketsConsumer1 etherLayer1;
	if (net.isOwnAddress(dst)) {
	    // To this host itself: the loopback, no ARP and no network
	    etherLayer = net.ether.getLoopbackTransmitter("IP");
	    etherLayer1 = net.ether.getLoopbackTransmitter1("IP");
	} else {
	    byte dest[] = net.arp.lookup(net.getNextHop(dst));
	    etherLayer = net.ether.getTransmitter(dest, "IP");
	    etherLayer1 = net.ether.getTransmitter1(dest, "IP");
	}
	ipLayer = net.ip.getTransmitter(etherLayer, dst, "UDP");
	udpSender = net.udp.getTransmitter(ipLayer, localPort, remotePort);

	PacketsConsumer1 ipLayer1 = net.ip.getTransmitter1(etherLayer1, dst, IP.PROTO_UDP);
	udpSender1 = net.udp.getTransmitter1(ipLayer1, localPort, remotePort);
    }      

    @Override
    public Memory send1(Memory m, int offset, int size) {
	return udpSender1.processMemory(m, offset, size);
    }
    
    @Override
    public Memory send(Memory m) {
	//if (1 == 1) throw new Error("temporarily disabled. use send1");
	return udpSender.processMemory(m);
    }

    @Override
    public void close() {
    }

    @Override
    public int getLocalPort() { return localPort; }
    
    @Override
    public int getRemotePort() { return remotePort; }
    
    @Override
    public IPAddress getDestination() { return dst; }

}
