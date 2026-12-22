package jx.bluetooth;

/** A request to the controller or to a device has failed, was refused, or had no answer in time. */
public final class BluetoothException extends Exception {

    public BluetoothException(String message) {
        super(message);
    }
}
