package jx.netmanager;

import jx.zero.*;
import jx.net.PacketsConsumer;
import jx.net.PacketsConsumer1;
import jx.net.IPAddress;
import jx.net.UnknownAddressException;

/**
 * IP communication endpoint
 * @author Michael Golm
 */
class IPSender implements jx.net.IPSender, Service {
    PacketsConsumer etherLayer;
    PacketsConsumer ipSender;
    PacketsConsumer1 ipSender1;
    IPAddress dst;

/*
    IPSender(NetInit net, IPAddress dst) throws UnknownAddressException  {
	this.dst = dst;
	byte dest[] = net.arp.lookup(dst);
	etherLayer = net.ether.getTransmitter(dest, "IP");
	ipSender = net.ip.getTransmitter(etherLayer, dst, 0x801);

	PacketsConsumer1 etherLayer1 = net.ether.getTransmitter1(dest, "IP");
	ipSender1 = net.ip.getTransmitter1(etherLayer1, dst, 0x801);
    }      
*/

    IPSender(NetInit net, IPAddress dst, int id) throws UnknownAddressException  {
        this.dst = dst;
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
        ipSender = net.ip.getTransmitter(etherLayer, dst, id);

	ipSender1 = net.ip.getTransmitter1(etherLayer1, dst, id);
    }


    @Override
    public Memory send(Memory m, int offset, int size) {
	return ipSender1.processMemory(m, offset, size);
    }

    @Override
    public Memory send(Memory m) {
	return ipSender.processMemory(m/*m.revoke()*/);
    }

    @Override
    public void close() {
    }

    @Override
    public IPAddress getDestination() { return dst; }

}
