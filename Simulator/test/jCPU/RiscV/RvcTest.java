package jCPU.RiscV;

import static org.junit.Assert.*;
import org.junit.Test;

/**
 * RV32C tests. The expansion table pairs each compressed encoding with the
 * 32-bit encoding of the same instruction, both produced by llvm-mc.
 * (Rvc.expand was also checked against llvm-mc for every 16-bit encoding.)
 */
public class RvcTest {
    private static final int[][] EXPANSIONS = {
        {0x1fe0, 0x3fc10413}, // c.addi4spn s0, sp, 1020
        {0x5efc, 0x07c6a783}, // c.lw a5, 124(a3)
        {0xc0c8, 0x00a4a223}, // c.sw a0, 4(s1)
        {0x0001, 0x00000013}, // c.nop
        {0x1501, 0xfe050513}, // c.addi a0, -32
        {0x3001, 0x801ff0ef}, // c.jal -2048
        {0x42fd, 0x01f00293}, // c.li t0, 31
        {0x7101, 0xe0010113}, // c.addi16sp sp, -512
        {0x617d, 0x1f010113}, // c.addi16sp sp, 496
        {0x7581, 0xfffe05b7}, // c.lui a1, 0xfffe0
        {0x6585, 0x000015b7}, // c.lui a1, 1
        {0x807d, 0x01f45413}, // c.srli s0, 31
        {0x8785, 0x4017d793}, // c.srai a5, 1
        {0x9a7d, 0xfff67613}, // c.andi a2, -1
        {0x8c05, 0x40940433}, // c.sub s0, s1
        {0x8d2d, 0x00b54533}, // c.xor a0, a1
        {0x8f5d, 0x00f76733}, // c.or a4, a5
        {0x8cf5, 0x00d4f4b3}, // c.and s1, a3
        {0xaffd, 0x7fe0006f}, // c.j 2046
        {0xd101, 0xf00500e3}, // c.beqz a0, -256
        {0xecfd, 0x0e049f63}, // c.bnez s1, 254
        {0x0336, 0x00d31313}, // c.slli t1, 13
        {0x50fe, 0x0fc12083}, // c.lwsp ra, 252(sp)
        {0x8082, 0x00008067}, // c.jr ra
        {0x857e, 0x01f00533}, // c.mv a0, t6
        {0x9002, 0x00100073}, // c.ebreak
        {0x9282, 0x000280e7}, // c.jalr t0
        {0x9146, 0x01110133}, // c.add sp, a7
        {0xdfee, 0x0fb12e23}, // c.swsp s11, 252(sp)
    };

    @Test
    public void expandsLikeTheAssembler() {
        for (int[] e : EXPANSIONS) {
            assertEquals(String.format("0x%04x", e[0]), e[1], Rvc.expand(e[0]));
        }
    }

    @Test
    public void illegalEncodings() {
        assertEquals(Rvc.ILLEGAL, Rvc.expand(0x0000)); // all zeros
        assertEquals(Rvc.ILLEGAL, Rvc.expand(0x6101)); // c.addi16sp with imm 0
        assertEquals(Rvc.ILLEGAL, Rvc.expand(0x6501)); // c.lui with imm 0
        assertEquals(Rvc.ILLEGAL, Rvc.expand(0x4002)); // c.lwsp with rd 0
        assertEquals(Rvc.ILLEGAL, Rvc.expand(0x8002)); // c.jr with rs1 0
        assertEquals(Rvc.ILLEGAL, Rvc.expand(0x6000)); // c.flw (no F on ESP32-C3)
        assertEquals(Rvc.ILLEGAL, Rvc.expand(0x1002)); // c.slli with shamt[5] set
    }

    private static CPU load(int... halfwords) throws Exception {
        byte[] image = new byte[halfwords.length * 2 + 4];
        for (int i = 0; i < halfwords.length; i++) {
            image[i * 2] = (byte) halfwords[i];
            image[i * 2 + 1] = (byte) (halfwords[i] >> 8);
        }
        CPU sim = Esp32c3Loader.loadImage(image);
        sim.pc = Esp32c3MemoryMap.SRAM_BASE;
        return sim;
    }

    private static final int BASE = Esp32c3MemoryMap.SRAM_BASE;

    @Test
    public void runsMixedCompressedAndFullInstructions() throws Exception {
        //  0: c.li   a0, 5
        //  2: addi   a0, a0, 1      (32-bit, 2-byte aligned)
        //  6: c.addi a0, 1
        //  8: c.jal  func           (ra = 0xa)
        //  a: c.li   a2, 9
        //  c: c.j    end
        //  e: func: c.addi a0, 10
        // 10: c.jr   ra
        // 12: end: c.nop
        CPU sim = load(0x4515, 0x0513, 0x0015, 0x0505, 0x2019, 0x4625, 0xa019, 0x0529, 0x8082, 0x0001);
        for (int i = 0; i < 8; i++) {
            sim.step();
        }
        assertEquals(BASE + 0x12, sim.pc());
        assertEquals(17, sim.reg[10]);
        assertEquals(9, sim.reg[12]);
        assertEquals(BASE + 0xa, sim.reg[1]);
    }

    @Test
    public void compressedJalrLinksPcPlus2AndReadsRs1First() throws Exception {
        CPU sim = load(0x9082, 0x0001, 0x0001); // c.jalr ra  (jalr ra, 0(ra))
        sim.reg[1] = BASE + 4;
        sim.step();
        assertEquals(BASE + 4, sim.pc());
        assertEquals(BASE + 2, sim.reg[1]);
    }

    @Test
    public void jalrKeepsBitOneOfTheTarget() throws Exception {
        CPU sim = load(0x8067, 0x0002, 0x0001, 0x0001, 0x0001); // jalr x0, 0(t0)
        sim.reg[5] = BASE + 6;
        sim.step();
        assertEquals(BASE + 6, sim.pc());
    }

    @Test
    public void branchOffsetWithBit11SetIsPositive() throws Exception {
        CPU sim = load(0x00e3, 0x0000); // beq x0, x0, 2048
        sim.step();
        assertEquals(BASE + 2048, sim.pc());
    }
}
