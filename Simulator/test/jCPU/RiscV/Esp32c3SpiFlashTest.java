package jCPU.RiscV;

import static org.junit.Assert.*;
import static jCPU.RiscV.Esp32c3SpiMem.*;
import org.junit.Test;

public class Esp32c3SpiFlashTest {
    private final byte[] image = {0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77, (byte) 0x88};
    private final SpiFlashChip chip = SpiFlashChip.withImage(image, 4 << 20);
    private final Esp32c3SpiMem spi = new Esp32c3SpiMem(chip);

    /* ------------------------------- chip ------------------------------ */

    @Test
    public void chipIsErasedBeyondTheImageAndReportsItsSize() {
        assertEquals(4 << 20, chip.size());
        assertEquals((byte) 0xFF, chip.data()[image.length]);
        assertArrayEquals(new byte[] {(byte) 0xC8, 0x40, 0x16}, chip.transfer(0x9F, 0, new byte[0], 3));
    }

    @Test
    public void programNeedsWriteEnableAndOnlyClearsBits() {
        chip.program(0x1000, new byte[] {0x0F}, 1);
        assertEquals((byte) 0xFF, chip.data()[0x1000]); // no WEL: ignored
        chip.writeEnable();
        chip.program(0x1000, new byte[] {0x0F}, 1);
        assertEquals(0x0F, chip.data()[0x1000]);
        assertEquals(0, chip.status() & SpiFlashChip.WEL);
        chip.writeEnable();
        chip.program(0x1000, new byte[] {(byte) 0xF3}, 1);
        assertEquals(0x03, chip.data()[0x1000]);
    }

    @Test
    public void pageProgramWrapsWithinThePage() {
        chip.writeEnable();
        chip.program(0x20FF, new byte[] {0x01, 0x02}, 2);
        assertEquals(0x01, chip.data()[0x20FF]);
        assertEquals(0x02, chip.data()[0x2000]);
        assertEquals((byte) 0xFF, chip.data()[0x2100]);
    }

    @Test
    public void sectorErase() {
        chip.writeEnable();
        chip.erase(0x0003, 0x1000);
        for (int i = 0; i < image.length; i++) assertEquals((byte) 0xFF, chip.data()[i]);
    }

    @Test
    public void statusRegisterWrite() {
        chip.transfer(0x06, 0, new byte[0], 0);
        chip.transfer(0x01, 0, new byte[] {0x00, 0x02}, 0); // set QE (SR2 bit 1)
        assertEquals(0x02, chip.transfer(0x35, 0, new byte[0], 1)[0]);
        assertEquals(0, chip.status() & SpiFlashChip.WEL);
    }

    /* ---------------------------- controller --------------------------- */

    private void userCommand(int opcode, int addrBits, int addr, int mosiBits, int misoBits) {
        int user = USR_COMMAND;
        if (addrBits > 0) user |= USR_ADDR;
        if (mosiBits > 0) user |= USR_MOSI;
        if (misoBits > 0) user |= USR_MISO;
        spi.writeWord(USER, user);
        spi.writeWord(USER1, addrBits > 0 ? (addrBits - 1) << 26 : 0);
        spi.writeWord(USER2, (7 << 28) | opcode);   // 8-bit command
        spi.writeWord(ADDR, addr);
        spi.writeWord(MOSI_DLEN, Math.max(mosiBits - 1, 0));
        spi.writeWord(MISO_DLEN, Math.max(misoBits - 1, 0));
        spi.writeWord(CMD, USR);
        assertEquals("USR clears when done", 0, spi.readWord(CMD) & USR);
    }

    @Test
    public void userReadIdAndData() {
        userCommand(0x9F, 0, 0, 0, 24);
        assertEquals(0x1640C8, spi.readWord(W0) & 0xFFFFFF);
        userCommand(0x03, 24, 0x000002, 0, 32);
        assertEquals(0x66554433, spi.readWord(W0));
    }

    @Test
    public void userWriteEnableAndStatus() {
        userCommand(0x06, 0, 0, 0, 0);
        userCommand(0x05, 0, 0, 0, 8);
        assertEquals(SpiFlashChip.WEL, spi.readWord(W0) & 0xFF);
    }

    @Test
    public void builtInStatusProgramAndErase() {
        spi.writeWord(CMD, FLASH_WREN);
        spi.writeWord(CMD, FLASH_RDSR);
        assertEquals(SpiFlashChip.WEL, spi.readWord(RD_STATUS) & 0xFFFF);

        spi.writeWord(W0, 0x04030201);
        spi.writeWord(ADDR, 0x3000 | (4 << 24));        // 4 bytes at 0x3000
        spi.writeWord(CMD, FLASH_PP);
        assertEquals(0, spi.readWord(CMD) & FLASH_PP);
        assertEquals(0x01, chip.data()[0x3000]);
        assertEquals(0x04, chip.data()[0x3003]);

        spi.writeWord(ADDR, 0x3000 | (4 << 24));
        spi.writeWord(CMD, FLASH_READ);
        assertEquals(0x04030201, spi.readWord(W0));

        spi.writeWord(CMD, FLASH_WREN);
        spi.writeWord(ADDR, 0x3000);
        spi.writeWord(CMD, FLASH_SE);
        assertEquals((byte) 0xFF, chip.data()[0x3000]);
    }

    @Test
    public void controllerReadsIdle() {
        spi.writeWord(CMD, 0x0000000F);
        assertEquals(0, spi.readWord(CMD) & 0xFF);
        assertEquals(0, spi.readWord(FSM));
        assertEquals(0, spi.readWord(SUS_STATUS));
    }

    @Test
    public void flashWritesShowThroughTheCacheWindow() throws Exception {
        Esp32c3MemoryMap mem = new Esp32c3MemoryMap();
        mem.setFlash(chip.data());
        mem.mapFlash(Esp32c3MemoryMap.DROM_BASE, 0, 0x10000);
        mem.registerPeripheral(Esp32c3MemoryMap.SPI1_BASE, 0x1000, spi);
        assertEquals(0x11, mem.readByte(Esp32c3MemoryMap.DROM_BASE));
        mem.write32(Esp32c3MemoryMap.SPI1_BASE + CMD, FLASH_WREN);
        mem.write32(Esp32c3MemoryMap.SPI1_BASE + ADDR, 0);
        mem.write32(Esp32c3MemoryMap.SPI1_BASE + CMD, FLASH_SE);
        assertEquals((byte) 0xFF, mem.readByte(Esp32c3MemoryMap.DROM_BASE));
    }
}
