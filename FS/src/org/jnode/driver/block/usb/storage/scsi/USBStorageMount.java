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
 
package org.jnode.driver.block.usb.storage.scsi;

import jx.devices.bio.BlockIO;
import jx.fs.FileSystem;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;

import org.jnode.driver.block.usb.storage.USBStorageConstants;
import org.jnode.driver.block.usb.storage.USBStorageSCSIHostDriver;
import org.jnode.driver.bus.usb.InterfaceDescriptor;
import org.jnode.driver.bus.usb.USBDevice;
import org.jnode.driver.bus.usb.USBHubMonitor;
import org.jnode.fs.jfat.FatFileSystem;
import vfs.FSImpl;

/**
 * An attach listener that wires a USB mass storage device (Bulk-Only Transport,
 * SCSI transparent command set) through the storage driver chain and mounts a
 * {@link FatFileSystem} on it via the VFS.
 *
 * <p>Registered with {@link USBHubMonitor#addAttachListener(USBHubMonitor.USBDeviceAttachListener)}.
 * On attach it runs:
 * <pre>
 * USBStorageSCSIHostDriver --startDevice(USBDevice)--&gt; USBStorageSCSIDevice
 * USBStorageSCSIDriver    --startDevice(SCSIDevice)--&gt; block ops
 * USBStorageBlockIO       --wraps USBStorageSCSIDriver--&gt; jx.devices.bio.BlockIO
 * FatFileSystem           --over BlockIO--&gt; jx.fs.FileSystem
 * FSImpl.mountRoot(fat)   --VFS root--&gt; registered as "USBFS" portal
 * </pre>
 *
 * <p>One device is mounted at a time, so use one instance for all controllers. Without its device
 * the file system stays registered, but each access to the device fails. The next device gets a new
 * FatFileSystem, because its content can be different, below the same "USBFS" portal. The
 * "USBBlockIO" portal belongs to the first device only.
 *
 * @author Fabien Lesire
 */
public class USBStorageMount implements USBHubMonitor.USBDeviceAttachListener {

    /**
     * Name of the VFS portal registered after a successful mount.
     */
    public static final String FS_PORTAL_NAME = "USBFS";
    /**
     * Name of the BlockIO portal registered after a successful mount.
     */
    public static final String BIO_PORTAL_NAME = "USBBlockIO";

    /** The registered file system, null before the first mount */
    private FSImpl fs;
    /** The device that is mounted now */
    private USBDevice mounted;
    /** Counts the mounts, see getMountCount() */
    private volatile int mounts;

    @Override
    public void deviceAttached(USBDevice device) {
        if (mounted != null) {
            return;
        }
        if (!isMassStorageBulkOnly(device)) {
            return;
        }
        final Naming naming = InitialNaming.getInitialNaming();
        try {
            final USBStorageSCSIHostDriver hostDriver = new USBStorageSCSIHostDriver();
            hostDriver.startDevice(device);
            final USBStorageSCSIDriver scsiDriver = new USBStorageSCSIDriver();
            scsiDriver.startDevice(hostDriver.getScsiDevice());

            final BlockIO wholeDisk = new USBStorageBlockIO(scsiDriver);
            final int[] partition = findFatPartition(wholeDisk);
            final BlockIO bio = new USBPartitionBlockIO(wholeDisk, partition[0], partition[1]);
            Debug.out.println("USBStorageMount: capacity " + bio.getCapacity()
                + " sectors x " + bio.getSectorSize() + " bytes");

            final FileSystem fat = new FatFileSystem(bio);
            if (fs != null) {
                fs.replaceRoot(fat);
                mounted = device;
                mounts++;
                Debug.out.println("USBStorageMount: FatFileSystem mounted again");
                return;
            }
            final FSImpl first = new FSImpl();
            first.mountRoot(fat, false);
            naming.registerPortal(first, FS_PORTAL_NAME);
            naming.registerPortal(bio, BIO_PORTAL_NAME);
            fs = first;
            mounted = device;
            mounts++;
            Debug.out.println("USBStorageMount: FatFileSystem mounted, portals '"
                + FS_PORTAL_NAME + "' and '" + BIO_PORTAL_NAME + "' registered");
        } catch (Throwable t) {
            Debug.out.println("USBStorageMount: mount failed: " + t);
        }
    }

    @Override
    public void deviceDetached(USBDevice device) {
        if (device == mounted) {
            mounted = null;
            Debug.out.println("USBStorageMount: the mounted device has been removed");
        }
    }

    /** Is a FAT file system mounted at the moment? */
    public boolean isMounted() {
        return mounted != null;
    }

    /** The file system of the USBFS portal, or null while nothing is mounted */
    public FSImpl getFileSystem() {
        return mounted != null ? fs : null;
    }

    /** A new value means that the root of the USBFS portal is a newly mounted file system. */
    public int getMountCount() {
        return mounts;
    }

    /**
     * Locate the first FAT primary partition in an MBR.  Returns a pair of
     * {startSector, sectorCount}; {0, wholeDiskCapacity} means either there is
     * no MBR or the whole device is a filesystem.
     */
    private static int[] findFatPartition(BlockIO wholeDisk) {
        final int wholeCapacity = wholeDisk.getCapacity();
        final MemoryManager mm = (MemoryManager) InitialNaming.getInitialNaming().lookup("MemoryManager");
        final Memory mbr = mm.allocAligned(512, 8);
        wholeDisk.readSectors(0, 1, mbr, true);
        if ((mbr.get8(510) & 0xFF) != 0x55 || (mbr.get8(511) & 0xFF) != 0xAA) {
            return new int[]{0, wholeCapacity};
        }
        for (int i = 0; i < 4; i++) {
            final int off = 446 + i * 16;
            final int type = mbr.get8(off + 4) & 0xFF;
            final int start = getLe32(mbr, off + 8);
            final int count = getLe32(mbr, off + 12);
            if (isFatPartitionType(type) && start > 0 && count > 0
                && start < wholeCapacity && count <= wholeCapacity - start) {
                return new int[]{start, count};
            }
        }
        return new int[]{0, wholeCapacity};
    }

    private static int getLe32(Memory mem, int off) {
        return (mem.get8(off) & 0xFF)
            | ((mem.get8(off + 1) & 0xFF) << 8)
            | ((mem.get8(off + 2) & 0xFF) << 16)
            | ((mem.get8(off + 3) & 0xFF) << 24);
    }

    private static boolean isFatPartitionType(int type) {
        return type == 0x01 || type == 0x04 || type == 0x06
            || type == 0x0B || type == 0x0C || type == 0x0E;
    }

    /**
     * Returns true if the device presents a Bulk-Only Transport mass storage
     * interface (class 0x08, subclass 0x06 transparent SCSI, protocol 0x50).
     *
     * @param device the enumerated device
     * @return true if it is a BOT mass storage device
     */
    private boolean isMassStorageBulkOnly(USBDevice device) {
        try {
            final org.jnode.driver.bus.usb.USBConfiguration conf = device.getConfiguration(0);
            if (conf == null) {
                return false;
            }
            final InterfaceDescriptor intf = conf.getInterface(0).getDescriptor();
            if (intf.getInterfaceClass() != USBStorageConstants.USB_CLASS_MASS_STORAGE) {
                return false;
            }
            if (intf.getInterfaceSubClass() != USBStorageConstants.US_SC_SCSI) {
                Debug.out.println("USBStorageMount: unsupported sub-class 0x"
                    + Integer.toHexString(intf.getInterfaceSubClass()));
                return false;
            }
            if (intf.getInterfaceProtocol() != USBStorageConstants.US_PR_BULK) {
                Debug.out.println("USBStorageMount: unsupported protocol 0x"
                    + Integer.toHexString(intf.getInterfaceProtocol()));
                return false;
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
