package jx.bluetooth;

/** A device around the {@link FakeController}. */
abstract class FakeMouse {

    final FakeController controller;
    final boolean le;
    byte[] address;
    int addressType;
    int handle;
    boolean connected;
    boolean encrypted;
    boolean asleep;
    boolean rejected;
    boolean pairingMode = true;
    /** Packets of the host on their way */
    int waiting;
    byte[] frame = new byte[0];

    FakeMouse(FakeController controller, boolean le, int addressType, byte[] address) {
        this.controller = controller;
        this.le = le;
        this.addressType = addressType;
        this.address = address;
        controller.mice.addElement(this);
    }

    void advertise() {
    }

    void inquired() {
    }

    abstract void connected();

    abstract void command(int opcode, byte[] d);

    abstract void frame(int channel, byte[] d);

    /** A movement, as the device sends it */
    abstract void report(byte[] report);

    /** The end of the encryption setup */
    void encryption(int status) {
        encrypted = status == 0;
        controller.event(0x08, new Packet().add8(status).add16(handle).add8(status == 0 ? 1 : 0).toArray());
    }
}
