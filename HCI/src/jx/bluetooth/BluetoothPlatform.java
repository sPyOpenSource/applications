package jx.bluetooth;

/** What the Bluetooth protocols need from the system. */
public interface BluetoothPlatform {

    /** @return 32 random bytes that nobody can guess */
    byte[] random();

    /** A line for the console. The console is saved on the USB stick: never a key. */
    void log(String message);

    /** What the user sees in the Bluetooth window */
    void status(String text);

    /**
     * @param buttons bit 0 left, bit 1 right, bit 2 middle
     * @param dx to the right
     * @param dy down
     */
    void mouse(int buttons, int dx, int dy);

    /** @return the saved bonds, an empty array if there are none, or null if the storage is not there (yet) */
    byte[] loadBonds();

    /** @return is it stored? */
    boolean saveBonds(byte[] data);
}
