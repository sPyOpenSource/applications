package jx.net;

import jx.zero.Memory;

public interface NetInit extends jx.zero.Portal {
    TCPSocket getTCPSocket(int port, IPAddress ip, Memory[] bufs);
    public Memory getTCPBuffer();

    UDPReceiver getUDPReceiver(int port, Memory[] bufs);
    UDPSender getUDPSender(int localPort, IPAddress dst, int remotePort);
    public Memory getUDPBuffer(int size);
    public Memory getUDPBuffer();

    IPReceiver getIPReceiver(Memory[] bufs);
    IPReceiver getIPReceiver(Memory[] bufs, String proto);
    //IPSender getIPSender(IPAddress dst) throws jx.net.UnknownAddressException;
    IPSender getIPSender(IPAddress dst, int id);
    public Memory getIPBuffer(int size);
    public Memory getIPBuffer();

    public IPAddress getLocalAddress();

    /**
     * The IPv4 address of a host name, asked from the name servers of the network (DNS).
     * A dotted address such as "10.0.2.2" is returned as it is.
     * @return the address, or null if the name has none or no server answers
     */
    IPAddress resolve(String name);

    /**
     * The time of day, from a time server on the internet (NTP).
     * The system compiler has no long arithmetic (no -x:long), so this is an int: until 2038.
     * @return seconds since 1970-01-01 00:00 UTC, or 0 while no server has answered
     */
    int currentTimeSeconds();
}
