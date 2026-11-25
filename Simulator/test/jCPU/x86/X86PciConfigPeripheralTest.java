package jCPU.x86;

import org.junit.Test;
import static org.junit.Assert.*;

public class X86PciConfigPeripheralTest
{
    @Test
    public void testConfigAddressReadWriteRoundTrip() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        pci.write(0xCF8, (byte) 0x00);
        pci.write(0xCF9, (byte) 0x00);
        pci.write(0xCFA, (byte) 0x00);
        pci.write(0xCFB, (byte) 0x80);
        assertEquals((byte) 0x00, pci.read(0xCF8));
        assertEquals((byte) 0x00, pci.read(0xCF9));
        assertEquals((byte) 0x00, pci.read(0xCFA));
        assertEquals((byte) 0x80, pci.read(0xCFB));
    }

    @Test
    public void testConfigAddressLowBitsMasked() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        pci.write(0xCF8, (byte) 0x01);
        pci.write(0xCF9, (byte) 0x00);
        pci.write(0xCFA, (byte) 0x00);
        pci.write(0xCFB, (byte) 0xFF);
        assertEquals(0xFF000000, pci.getConfigAddress());
        assertEquals((byte) 0x00, pci.read(0xCF8));
    }

    @Test
    public void testConfigDataReadsFakeDevVendorAtDevice0() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        pci.write(0xCF8, (byte) 0x00);
        pci.write(0xCF9, (byte) 0x00);
        pci.write(0xCFA, (byte) 0x00);
        pci.write(0xCFB, (byte) 0x80);
        assertEquals((byte) 0xAB, pci.read(0xCFC));
        assertEquals((byte) 0x11, pci.read(0xCFD));
        assertEquals((byte) 0x53, pci.read(0xCFE));
        assertEquals((byte) 0x43, pci.read(0xCFF));
    }

    @Test
    public void testFakeDeviceHeaderIsDiscoverableByScanBus() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        // PCIGod.scanBus() rejects class codes 0x000000 and 0xffffff.
        select(pci, 0x08);
        assertEquals(0x02000000, readConfigDataDword(pci)); // Ethernet, no sub-class
        // Header type 0 tells PCIGod this function has no siblings.
        select(pci, 0x0C);
        assertEquals(0, readConfigDataDword(pci));
        // The fake device deliberately has no usable BARs.
        select(pci, 0x10);
        assertEquals(0xFFFFFFFF, readConfigDataDword(pci));
    }

    @Test
    public void testFakeDeviceHasNoCapabilityList() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        // PCI.STATUS_CAPABILITY is bit 4 of the status word in config dword 0x04.
        select(pci, 0x04);
        assertEquals(0, readConfigDataDword(pci) & (1 << 20));
        // Even if a guest ignores the status bit, the pointer is null.
        select(pci, 0x34);
        assertEquals(0, readConfigDataDword(pci));
        // Register 63 must not masquerade as a capability: that made
        // PCIDevice.setupCapabilities() walk 0xFC -> 0x04 -> 0xFC forever.
        select(pci, 0xFC);
        assertEquals(0xFFFFFFFF, readConfigDataDword(pci));
    }

    @Test
    public void testConfigDataNoDeviceElsewhere() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        assertEquals(0xFFFFFFFF, readConfigDataDword(pci));
        pci.write(0xCF8, (byte) 0x00);
        pci.write(0xCF9, (byte) 0x08);
        pci.write(0xCFA, (byte) 0x00);
        pci.write(0xCFB, (byte) 0x80);
        assertEquals(0xFFFFFFFF, readConfigDataDword(pci));
        // Device 0 implements command/status as zero (no capability list).
        select(pci, 0x04);
        assertEquals(0, readConfigDataDword(pci));
    }

    /**
     * Replay the exact port instructions PCIGod uses, through the real x86
     * executor rather than calling the peripheral directly.  A 32-bit guest
     * uses IN/OUT DX with eAX; a broken operand-size path here would make
     * probePCI() fail even though the peripheral unit tests pass.
     */
    @Test
    public void testPcigodProbeThroughExecutor() throws Exception {
        X86Core core = new X86Core(1024 * 1024);
        core.enterProtectedMode32();
        core.setActiveExecutor(new X86Amd64());
        long[] gdt = { 0, 0x00CF9A000000FFFFL, 0x00CF92000000FFFFL };
        for (int i = 0; i < gdt.length; i++) {
            core.writeMem64(0x1000 + 8L * i, gdt[i]);
        }
        core.setGdt(0x1000, 8 * gdt.length - 1);
        core.setSegSelector(X86Core.SEG_CS, 0x08);
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        for (int port = 0xCF8; port <= 0xCFF; port++) {
            core.registerPort(port, pci);
        }

        int[] code = {
            0xBA, 0xF8, 0x0C, 0x00, 0x00,             // mov edx, 0xCF8
            0xED,                                     // in eax, dx
            0xA3, 0x00, 0x20, 0x00, 0x00,             // mov [0x2000], eax
            0xB8, 0x00, 0x00, 0x00, 0x80,             // mov eax, 0x80000000
            0xEF,                                     // out dx, eax
            0xBA, 0xFB, 0x0C, 0x00, 0x00,             // mov edx, 0xCFB
            0xB0, 0x00,                               // mov al, 0
            0xEE,                                     // out dx, al
            0xBA, 0xF8, 0x0C, 0x00, 0x00,             // mov edx, 0xCF8
            0xED,                                     // in eax, dx
            0xA3, 0x04, 0x20, 0x00, 0x00,             // mov [0x2004], eax
            0xB8, 0x01, 0x00, 0x00, 0xFF,             // mov eax, 0xFF000001 (CONF1_ENABLE_CHK1)
            0xEF,                                     // out dx, eax
            0xED,                                     // in eax, dx
            0xA3, 0x08, 0x20, 0x00, 0x00,             // mov [0x2008], eax
            0xBA, 0xF8, 0x0C, 0x00, 0x00,             // mov edx, 0xCF8
            0xB8, 0x00, 0x00, 0x00, 0x80,             // mov eax, 0x80000000
            0xEF,                                     // out dx, eax
            0xBA, 0xFC, 0x0C, 0x00, 0x00,             // mov edx, 0xCFC
            0xED,                                     // in eax, dx
            0xA3, 0x0C, 0x20, 0x00, 0x00,             // mov [0x200C], eax
        };
        for (int i = 0; i < code.length; i++) {
            core.writeMem8(0x10000 + i, code[i]);
        }
        core.setPC64(0x10000);
        for (int i = 0; i < 21; i++) {
            core.step();
        }

        assertEquals(0, core.readMem32(0x2000));                 // initial CONFIG_ADDRESS
        assertEquals(0, core.readMem32(0x2004));                 // first probe clears enable
        assertEquals(0xFF000000, core.readMem32(0x2008));        // CONF1 check passes
        assertEquals(0x435311AB, core.readMem32(0x200C));        // lookForDevices() sees a device
    }

    @Test
    public void testConfigDataWriteIsIgnored() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        pci.write(0xCFC, (byte) 0x12);
        assertEquals((byte) 0xFF, pci.read(0xCFC));
    }

    @Test
    public void testUnknownPortsReturnZero() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        assertEquals((byte) 0x00, pci.read(0xCF7));
        assertEquals((byte) 0x00, pci.read(0xD00));
        pci.write(0xCF7, (byte) 0x42);
        pci.write(0xD00, (byte) 0x42);
    }

    @Test
    public void testGetConfigAddressAssemblesLittleEndian() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        pci.write(0xCF8, (byte) 0x78);
        pci.write(0xCF9, (byte) 0x56);
        pci.write(0xCFA, (byte) 0x34);
        pci.write(0xCFB, (byte) 0x12);
        assertEquals(0x12345678, pci.getConfigAddress());
    }

    @Test
    public void testPcigodProbeSequence() {
        X86PciConfigPeripheral pci = new X86PciConfigPeripheral();
        // PCIGod probePCI(): initial inl_p(CONFIG_ADDRESS), bit31 must be 0
        assertEquals(0, pci.getConfigAddress() & 0x80000000);
        // outl_p(CONFIG_ADDRESS, ECD_MASK = 0x80000000)
        pci.write(0xCF8, (byte) 0x00);
        pci.write(0xCF9, (byte) 0x00);
        pci.write(0xCFA, (byte) 0x00);
        pci.write(0xCFB, (byte) 0x80);
        assertEquals(0x80000000, pci.getConfigAddress());
        // outb_p(CONFIG_ADDRESS + 3, 0): clears enable bit
        pci.write(0xCFB, (byte) 0x00);
        assertEquals(0, pci.getConfigAddress() & 0x80000000);

        // CONF1 check: outl_p(CONFIG_ADDRESS, 0xff000001); inl_p()
        pci.write(0xCF8, (byte) 0x01);
        pci.write(0xCF9, (byte) 0x00);
        pci.write(0xCFA, (byte) 0x00);
        pci.write(0xCFB, (byte) 0xFF);
        int mode1res = pci.getConfigAddress();
        assertEquals(0xFF000000, mode1res);
        assertEquals(0x80000000, mode1res & 0x80000001);

        // lookForDevices(): readDeviceConfig(bus0/dev0/func0/reg0) must be != INVALID_ID
        pci.write(0xCF8, (byte) 0x00);
        pci.write(0xCF9, (byte) 0x00);
        pci.write(0xCFA, (byte) 0x00);
        pci.write(0xCFB, (byte) 0x80);
        assertEquals(0x435311AB, readConfigDataDword(pci));
    }

    private static void select(X86PciConfigPeripheral pci, int register) {
        pci.write(0xCF8, (byte) register);
        pci.write(0xCF9, (byte) 0x00);
        pci.write(0xCFA, (byte) 0x00);
        pci.write(0xCFB, (byte) 0x80);
    }

    private static int readConfigDataDword(X86PciConfigPeripheral pci) {
        int value = 0;
        for (int i = 0; i < 4; i++) {
            value |= (pci.read(0xCFC + i) & 0xFF) << (i * 8);
        }
        return value;
    }
}
