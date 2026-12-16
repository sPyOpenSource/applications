/*
 * $Id$
 *
 * Copyright (C) 2003-2015 JNode.org
 *
 * This library is free software; you can redistribute it and/or modify it
 * under the terms of the GNU Lesser General Public License as published
 * by the Free Software Foundation; either version 2.1 of the License, or
 * (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful, but 
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU Lesser General Public 
 * License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this library; If not, write to the Free Software Foundation, Inc., 
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 */
 
package org.jnode.driver.block.usb.storage;

import jx.devices.Bus;
import jx.devices.Device;
import jx.devices.DeviceConfiguration;
import jx.devices.DeviceConfigurationTemplate;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;

import org.jnode.driver.bus.scsi.CDB;
import org.jnode.driver.bus.scsi.SCSIDevice;
import org.jnode.driver.bus.scsi.SCSIException;
import org.jnode.driver.bus.scsi.SCSIHostControllerAPI;
import org.jnode.driver.bus.scsi.cdb.spc.CDBInquiry;
import org.jnode.driver.bus.scsi.cdb.spc.CDBRequestSense;
import org.jnode.driver.bus.scsi.cdb.spc.CDBTestUnitReady;
import org.jnode.driver.bus.scsi.cdb.spc.InquiryData;
import org.jnode.driver.bus.scsi.cdb.spc.SenseData;

import org.jnode.driver.bus.usb.USBConfiguration;
import org.jnode.driver.bus.usb.USBDataPipe;
import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBException;
import org.jnode.driver.bus.usb.USBHostControllerAPI;
import org.jnode.driver.bus.usb.USBPipeListener;
import org.jnode.driver.bus.usb.USBRequest;
import org.jnode.util.NumberUtils;
//import org.jnode.util.TimeoutException;

/**
 * @author Ewout Prangsma (epr@users.sourceforge.net)
 */
public class USBStorageSCSIHostDriver
    implements USBStorageConstants {

    /**
     * My logger
     */
    //private static final Logger log = Logger.getLogger(USBStorageSCSIHostDriver.class);

    /**
     * Storage specific device data
     */
    private USBStorageDeviceData storageDeviceData;

    private static final int READY_ATTEMPTS = 60;
    private static final int READY_DELAY = 500;
    private static final int ASC_NO_MEDIUM = 0x3A;

    /**
     * The SCSI device that i'm host of
     */
    private USBStorageSCSIDevice scsiDevice;

    /**
     * Initialize this instance.
     */
    public USBStorageSCSIHostDriver() {
    }

    public void startDevice(USBDevice usbDevice) throws Exception {
        try {
            //USBDevice usbDevice = (USBDevice) getDevice();
            USBConfiguration conf = usbDevice.getConfiguration(0);
            usbDevice.setConfiguration(conf);
            // Set usb mass storage informations.
            this.storageDeviceData = new USBStorageDeviceData(usbDevice);
            USBDataPipe pipe;
            pipe = (USBDataPipe) this.storageDeviceData.getBulkOutEndPoint().getPipe();
            //pipe.addListener(this);
            pipe.open();

            pipe = (USBDataPipe) this.storageDeviceData.getBulkInEndPoint().getPipe();
            //pipe.addListener(this);
            pipe.open();

            //usbDevice.registerAPI(SCSIHostControllerAPI.class, this);
            final Bus hostBus = new USBStorageSCSIHostBus(usbDevice);
            scsiDevice = new USBStorageSCSIDevice(hostBus, "_sg");

            // Execute INQUIRY
            try {
                scsiDevice.inquiry();
            } catch (InterruptedException ex) {
                throw new Exception("Interrupted while INQUIRY device", ex);
            }
            waitUntilReady(usbDevice);
            // Register the generic SCSI device.
            /*try {
                final DeviceManager dm = usbDevice.getManager();
                dm.rename(scsiDevice, "sg", true);
                dm.register(scsiDevice);
                dm.rename(usbDevice, SCSIHostControllerAPI.DEVICE_PREFIX, true);
            } catch (DeviceAlreadyRegisteredException ex) {
                throw new DriverException(ex);
            }*/
        } catch (USBException e) {
            throw new Exception(e);
        }

    }

    /**
     * The first commands after the start of a device fail: it reports that it has been reset, and
     * it may need some seconds until it is ready.
     */
    private void waitUntilReady(USBDevice usbDevice) throws Exception {
        final USBHostControllerAPI hc = usbDevice.getUSBBus().getHcApi();
        Exception last = null;
        for (int i = 0; i < READY_ATTEMPTS; i++) {
            try {
                scsiDevice.testUnit();
                return;
            } catch (SCSIException ex) {
                last = ex;
                final SenseData sense = ex.getSenseData();
                if (sense != null && sense.getSenseKey().isNotReady() && sense.getASC() == ASC_NO_MEDIUM) {
                    throw new Exception("no medium");
                }
                // no delay after the message about the reset
                if (sense != null && sense.getSenseKey().isUnitAttention()) {
                    continue;
                }
            } catch (USBException ex) {
                last = ex;
            }
            if (!usbDevice.isConnected()) {
                throw new Exception("device removed");
            }
            hc.delay(READY_DELAY);
        }
        throw new Exception("device not ready: " + last);
    }

    public USBStorageSCSIDevice getScsiDevice() {
        return scsiDevice;
    }

    public void stopDevice() throws Exception {
        //final Device dev = getDevice();

        // Unregister the SCSI device that we host
        //dev.getManager().unregister(scsiDevice);
        //dev.unregisterAPI(SCSIHostControllerAPI.class);
    }

    public void requestCompleted(USBRequest request) {
        //log.debug("USBStorageSCSIHostDriver completed with status:" + request.getStatus());
    }

    public void requestFailed(USBRequest request) {
        //log.debug("USBStorageSCSIHostDriver failed with status:" + request.getStatus());
    }

    private final class USBStorageSCSIHostBus implements Bus {

        /**
         * @param parent
         */
        public USBStorageSCSIHostBus(Device parent) {
            //super(parent);
        }

        @Override
        public Device getChild(int index) {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }

        @Override
        public DeviceConfigurationTemplate[] getSupportedConfigurations() {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }

        @Override
        public void open(DeviceConfiguration conf) {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }

        @Override
        public void close() {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }

        @Override
        public int getId() {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }
    }

    /**
     * @author Fabien Lesire
     */
    public final class USBStorageSCSIDevice extends SCSIDevice {

        private InquiryData inquiryResult;

        public USBStorageSCSIDevice(Bus bus, String id) {
            super(bus, id);
        }

        @Override
        public int executeCommand(CDB cdb, Memory data, int dataOffset, int timeout)
            throws Exception, InterruptedException {
            //log.debug("*** execute command ***");
            ITransport t = storageDeviceData.getTransport();
            try {
                t.transport(cdb, data, dataOffset, timeout);
                return 0;
            } catch (SCSICommandFailedException e) {
                // Don't auto-request sense when REQUEST SENSE itself fails
                if (cdb instanceof CDBRequestSense) {
                    throw new SCSIException("REQUEST SENSE failed, CSW status: 0x"
                        + NumberUtils.hex(e.getStatus(), 2));
                }
                SenseData sense = this.requestSense();
                throw new SCSIException("SCSI command failed", sense);
            }
        }

        protected final void testUnit() throws Exception, InterruptedException {
            //log.info("*** Test unit ready ***");
            int res = this.executeCommand(new CDBTestUnitReady(), null, 0, 50000);
            //log.debug("*** result : 0x" + NumberUtils.hex(res) + " ***");
        }

        /**
         * Execute an INQUIRY command.
         *
         * @throws SCSIException
         * @throws Exception
         * @throws InterruptedException
         */
        protected final void inquiry() throws Exception,
            InterruptedException {
            //log.info("*** INQUIRY ***");
            MemoryManager rm = (MemoryManager)InitialNaming.getInitialNaming().lookup("MemoryManager");
            // Every device has 36 bytes; some do not like a request for more
            final Memory inqData = rm.alloc(36);

            ITransport t = storageDeviceData.getTransport();
            t.transport(new CDBInquiry(inqData.size()), inqData, 0, 50000);

            inquiryResult = new InquiryData(inqData);
            //log.debug("INQUIRY Data : " + inquiryResult.toString());
        }

        /*protected final void capacity() throws SCSIException, TimeoutException, InterruptedException {
            log.info("*** Read capacity ***");
            CapacityData cd = MMCUtils.readCapacity(this);
            log.debug("Capacity Data : " + cd.toString());

        }*/

        /**
         * @see org.jnode.driver.bus.scsi.SCSIDeviceAPI#getDescriptor()
         */
        public final InquiryData getDescriptor() {
            return inquiryResult;
        }

        @Override
        public DeviceConfigurationTemplate[] getSupportedConfigurations() {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }

        @Override
        public void open(DeviceConfiguration conf) {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }

        @Override
        public void close() {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }

        @Override
        public int getId() {
            throw new UnsupportedOperationException("Not supported yet."); // Generated from nbfs://nbhost/SystemFileSystem/Templates/Classes/Code/GeneratedMethodBody
        }
    }
}
