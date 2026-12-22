package org.jnode.driver.bluetooth;

import jx.devices.BluetoothControl;
import jx.zero.Service;

/** The portal for the desktop. The objects of this class exist also while there is no adapter. */
final class BluetoothService implements BluetoothControl, Service {

    private final BluetoothStarter starter;

    BluetoothService(BluetoothStarter starter) {
        this.starter = starter;
    }

    @Override
    public void startPairing() {
        starter.startPairing();
    }

    @Override
    public void cancelPairing() {
        starter.cancelPairing();
    }

    @Override
    public void forgetAll() {
        starter.forgetAll();
    }

    @Override
    public String getStatus() {
        return starter.status.get();
    }

    @Override
    public String waitForStatus(String last) {
        return starter.status.waitForAnother(last);
    }
}
