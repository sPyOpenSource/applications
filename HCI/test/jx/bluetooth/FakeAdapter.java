package jx.bluetooth;

/** The simulated controller and one mouse for the tests of the USB driver, in real time. */
public final class FakeAdapter {

    private static final byte[] ADDRESS = {0x01, 0x02, 0x03, 0x04, 0x05, (byte) 0xC6};

    private final FakeController controller = new FakeController(0);
    private FakeMouse mouse;

    /** @param before the adapter whose mouse is used again, with its key, or null */
    public FakeAdapter(boolean classic, FakeAdapter before) {
        if (classic) {
            final FakeClassicMouse m = new FakeClassicMouse(controller, ADDRESS, false);
            if (before != null) {
                m.linkKey = ((FakeClassicMouse) before.mouse).linkKey;
            }
            mouse = m;
        } else {
            final FakeLeMouse m = new FakeLeMouse(controller, ADDRESS, true);
            if (before != null) {
                m.longTermKey = ((FakeLeMouse) before.mouse).longTermKey;
            }
            mouse = m;
        }
        mouse.pairingMode = before == null;
    }

    public void command(byte[] p) throws BluetoothException {
        controller.sendCommand(p);
    }

    public void data(byte[] p) throws BluetoothException {
        controller.sendAcl(p);
    }

    /** @return the next packet with its type, or null if there is none up to this time */
    public byte[] next(int millis) throws BluetoothException {
        final int wait = millis - controller.now();
        return wait < 0 ? null : controller.receive(wait);
    }

    public boolean isReady() {
        return mouse.connected && mouse.encrypted;
    }

    public void move(int buttons, int dx, int dy) {
        mouse.report(new byte[]{(byte) buttons, (byte) dx, (byte) (((dx >> 8) & 15) | (dy & 15) << 4),
            (byte) (dy >> 4), 0});
    }

    public String violation() {
        return controller.violation;
    }
}
