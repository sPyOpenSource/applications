package jx.bluetooth;

/**
 * The way to a Bluetooth controller. A packet is a byte array without the packet type, except in
 * {@link #receive}.
 */
public interface HciTransport {

    /** The packet types, as on a serial line */
    int ACL = 2;
    int EVENT = 4;

    void sendCommand(byte[] packet) throws BluetoothException;

    void sendAcl(byte[] packet) throws BluetoothException;

    /**
     * Waits for the next packet of the controller.
     *
     * @param millis how long, at least 0
     * @return the type and the packet, or null after this time or after {@link #wake}
     * @throws BluetoothException if the controller is gone
     */
    byte[] receive(int millis) throws BluetoothException;

    /** Lets {@link #receive} return. For other threads. */
    void wake();

    /** A time in milliseconds that starts anywhere; only differences have a meaning */
    int now();
}
