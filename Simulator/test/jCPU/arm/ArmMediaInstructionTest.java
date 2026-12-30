package jCPU.arm;

import static jCPU.arm.ARMConstants.*;
import static org.junit.Assert.*;
import org.junit.Test;

/** Media instructions in ARM page 23: saturation, packing, parallel and dual multiply. */
public class ArmMediaInstructionTest {

    private static CPU cpu() throws Exception {
        CPU cpu = new CPU();
        cpu.reset();
        return cpu;
    }

    private static boolean flagQ(CPU cpu) {
        return (cpu.readCPSR() & (1 << CPSR_BIT_Q)) != 0;
    }

    private static void clearQ(CPU cpu) {
        cpu.writeCPSR(cpu.readCPSR() & ~(1 << CPSR_BIT_Q));
    }

    private static boolean ge(CPU cpu, int bit) {
        return (cpu.readCPSR() & (1 << (CPSR_SHIFT_GE + bit))) != 0;
    }

    @Test
    public void testUsatClampsAndSetsQ() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, 0x123);
        cpu.executeARM(0xE6E80011); // usat r0, #8, r1
        assertEquals(0xFF, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, 0x80);
        cpu.executeARM(0xE6E80011);
        assertEquals(0x80, cpu.r(0));
        assertFalse(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, -1);
        cpu.executeARM(0xE6E80011);
        assertEquals(0, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, 0x10);
        cpu.executeARM(0xE6E80211); // usat r0, #8, r1, lsl #4
        assertEquals(0xFF, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, 0x1000);
        cpu.executeARM(0xE6E80251); // usat r0, #8, r1, asr #4
        assertEquals(0xFF, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, -16);
        cpu.executeARM(0xE6E80251);
        assertEquals(0, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, 0x7FFFFFFF);
        cpu.executeARM(0xE6FF0011); // usat r0, #31, r1
        assertEquals(0x7FFFFFFF, cpu.r(0));
        assertFalse(flagQ(cpu));
    }

    @Test
    public void testSsatClampsAndSetsQ() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, 200);
        cpu.executeARM(0xE6A70011); // ssat r0, #8, r1
        assertEquals(127, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, -200);
        cpu.executeARM(0xE6A70011);
        assertEquals(-128, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, -50);
        cpu.executeARM(0xE6A70011);
        assertEquals(-50, cpu.r(0));
        assertFalse(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, 10);
        cpu.executeARM(0xE6A70211); // ssat r0, #8, r1, lsl #4
        assertEquals(127, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, -1024);
        cpu.executeARM(0xE6A70251); // ssat r0, #8, r1, asr #4
        assertEquals(-64, cpu.r(0));
        assertFalse(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, 0x80000000);
        cpu.executeARM(0xE6BF0011); // ssat r0, #32, r1
        assertEquals(0x80000000, cpu.r(0));
        assertFalse(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, 1);
        cpu.executeARM(0xE6A00011); // ssat r0, #1, r1 -> range [-1,0]
        assertEquals(0, cpu.r(0));
        assertTrue(flagQ(cpu));
    }

    @Test
    public void testSat16() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, (200 << 16) | (-200 & 0xFFFF));
        cpu.executeARM(0xE6A70F31); // ssat16 r0, #8, r1
        assertEquals(0x007FFF80, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, (300 << 16) | (-5 & 0xFFFF));
        cpu.executeARM(0xE6E80F31); // usat16 r0, #8, r1
        assertEquals(0x00FF0000, cpu.r(0));
        assertTrue(flagQ(cpu));

        cpu = cpu();
        cpu.writeRegister(1, (100 << 16) | 50);
        cpu.executeARM(0xE6E80F31);
        assertEquals((100 << 16) | 50, cpu.r(0));
        assertFalse(flagQ(cpu));
    }

    @Test
    public void testExtendByte16() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, 0x0080007F);
        cpu.executeARM(0xE68F0071); // sxtb16 r0, r1
        assertEquals(0xFF80007F, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x0080007F);
        cpu.executeARM(0xE6CF0071); // uxtb16 r0, r1
        assertEquals(0x0080007F, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x7F228011);
        cpu.executeARM(0xE68F0471); // sxtb16 r0, r1, ror #8
        assertEquals(0x007FFF80, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x01020304);
        cpu.writeRegister(2, 0x000000FF);
        cpu.executeARM(0xE6810072); // sxtab16 r0, r1, r2
        assertEquals(0x01020303, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x01020304);
        cpu.writeRegister(2, 0x00FF00FF);
        cpu.executeARM(0xE6C10072); // uxtab16 r0, r1, r2
        assertEquals(0x02010403, cpu.r(0));
    }

    @Test
    public void testSelUsesGEBits() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, 0x11223344);
        cpu.writeRegister(2, 0xAABBCCDD);
        int cpsr = cpu.readCPSR() & ~(CPSR_MASK_GE << CPSR_SHIFT_GE);
        cpsr |= 0b0101 << CPSR_SHIFT_GE;
        cpu.writeCPSR(cpsr);
        cpu.executeARM(0xE6810FB2); // sel r0, r1, r2
        assertEquals(0xAA22CC44, cpu.r(0));
    }

    @Test
    public void testParallelAddSubSetsGEAndQ() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, 0xFF000080);
        cpu.writeRegister(2, 0x01000090);
        cpu.executeARM(0xE6510F92); // uadd8 r0, r1, r2
        assertEquals(0x00000010, cpu.r(0));
        assertTrue(ge(cpu, 0));
        assertFalse(ge(cpu, 1));
        assertFalse(ge(cpu, 2));
        assertTrue(ge(cpu, 3));

        cpu = cpu();
        cpu.writeRegister(1, 0x00000005);
        cpu.writeRegister(2, 0x00000007);
        cpu.executeARM(0xE6510FF2); // usub8 r0, r1, r2
        assertEquals(0x000000FE, cpu.r(0));
        assertFalse(ge(cpu, 0));
        assertTrue(ge(cpu, 1));

        cpu = cpu();
        cpu.writeRegister(1, 0x000000F0);
        cpu.writeRegister(2, 0x00000020);
        cpu.executeARM(0xE6610F92); // uqadd8 r0, r1, r2
        assertEquals(0x000000FF, cpu.r(0));
        assertTrue(flagQ(cpu));
        assertTrue(ge(cpu, 0));
    }

    @Test
    public void testUsad8AndUsada8() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, 0x01020304);
        cpu.writeRegister(2, 0x04030201);
        cpu.executeARM(0xE780F211); // usad8 r0, r1, r2
        assertEquals(8, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x00000001);
        cpu.writeRegister(2, 0x00000004);
        cpu.writeRegister(3, 0x10);
        cpu.executeARM(0xE7803211); // usada8 r0, r1, r2, r3
        assertEquals(0x13, cpu.r(0));
    }

    @Test
    public void testDualMultiply() throws Exception {
        CPU setup = cpu();
        setup.writeRegister(1, (2 << 16) | 3);
        setup.writeRegister(2, (5 << 16) | 7);
        setup.writeRegister(3, 10);

        CPU cpu = cpu();
        cpu.writeRegister(1, setup.r(1));
        cpu.writeRegister(2, setup.r(2));
        cpu.writeRegister(3, setup.r(3));
        cpu.executeARM(0xE7003211); // smlad r0, r1, r2, r3
        assertEquals(41, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, setup.r(1));
        cpu.writeRegister(2, setup.r(2));
        cpu.writeRegister(3, setup.r(3));
        cpu.executeARM(0xE7003231); // smladx r0, r1, r2, r3
        assertEquals(39, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, setup.r(1));
        cpu.writeRegister(2, setup.r(2));
        cpu.executeARM(0xE700F211); // smuad r0, r1, r2
        assertEquals(31, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, setup.r(1));
        cpu.writeRegister(2, setup.r(2));
        cpu.writeRegister(3, 10);
        cpu.executeARM(0xE7003251); // smlsd r0, r1, r2, r3
        assertEquals(21, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, setup.r(1));
        cpu.writeRegister(2, setup.r(2));
        cpu.executeARM(0xE700F251); // smusd r0, r1, r2
        assertEquals(11, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x80008000);
        cpu.writeRegister(2, 0x80008000);
        cpu.writeRegister(3, 0);
        cpu.executeARM(0xE7003211); // smlad overflow
        assertEquals(0x80000000, cpu.r(0));
        assertTrue(flagQ(cpu));
    }

    @Test
    public void testLongDualMultiply() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(2, (2 << 16) | 3);
        cpu.writeRegister(3, (5 << 16) | 7);
        cpu.writeRegister(0, 5);
        cpu.writeRegister(1, 0);
        cpu.executeARM(0xE7410312); // smlald r0, r1, r2, r3
        assertEquals(36, cpu.r(0));
        assertEquals(0, cpu.r(1));

        cpu = cpu();
        cpu.writeRegister(2, (2 << 16) | 3);
        cpu.writeRegister(3, (5 << 16) | 7);
        cpu.writeRegister(0, 5);
        cpu.writeRegister(1, 0);
        cpu.executeARM(0xE7410332); // smlaldx r0, r1, r2, r3
        assertEquals(34, cpu.r(0));
        assertEquals(0, cpu.r(1));

        cpu = cpu();
        cpu.writeRegister(2, (2 << 16) | 3);
        cpu.writeRegister(3, (5 << 16) | 7);
        cpu.writeRegister(0, 5);
        cpu.writeRegister(1, 0);
        cpu.executeARM(0xE7410352); // smlsld r0, r1, r2, r3
        assertEquals(0xFFFFFFE6, cpu.r(0));
        assertEquals(0xFFFFFFFF, cpu.r(1));
    }

    @Test
    public void testMostSignificantWordMultiply() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, 0x40000000);
        cpu.writeRegister(2, 4);
        cpu.executeARM(0xE750F211); // smmul r0, r1, r2
        assertEquals(1, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x40000000);
        cpu.writeRegister(2, 2);
        cpu.executeARM(0xE750F231); // smmulr r0, r1, r2
        assertEquals(1, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x10000000);
        cpu.writeRegister(2, 0x10);
        cpu.writeRegister(3, 5);
        cpu.executeARM(0xE7503211); // smmla r0, r1, r2, r3
        assertEquals(6, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x40000000);
        cpu.writeRegister(2, 2);
        cpu.writeRegister(3, 5);
        cpu.executeARM(0xE7503231); // smmlar r0, r1, r2, r3
        assertEquals(6, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x10000000);
        cpu.writeRegister(2, 0x10);
        cpu.writeRegister(3, 5);
        cpu.executeARM(0xE75032D1); // smmls r0, r1, r2, r3
        assertEquals(4, cpu.r(0));
    }

    @Test
    public void testDivideInstructions() throws Exception {
        CPU cpu = cpu();
        cpu.writeRegister(1, 10);
        cpu.writeRegister(2, -2);
        cpu.executeARM(0xE710F211); // sdiv r0, r1, r2
        assertEquals(-5, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, 0x80000000);
        cpu.writeRegister(2, -1);
        cpu.executeARM(0xE710F211); // sdiv overflow returns Integer.MIN_VALUE
        assertEquals(Integer.MIN_VALUE, cpu.r(0));

        cpu = cpu();
        cpu.writeRegister(1, -1);
        cpu.writeRegister(2, 2);
        cpu.executeARM(0xE730F211); // udiv r0, r1, r2
        assertEquals(0x7FFFFFFF, cpu.r(0));
    }

    @Test
    public void testUndefinedInstructionTakesVectorFromGo() throws Exception {
        CPU cpu = cpu();
        cpu.instructionWriteWord(0, 0xE7F000F0); // udf #0
        cpu.go(1);
        // pc() reports the ARM pipeline PC (+4 from the next instruction).
        assertEquals(ARMConstants.EXCEPTION_VECTOR_UNDEFINED * 4 + 4, cpu.pc());
    }

    @Test
    public void testPreviouslyUndefinedMediaInstructionsDecode() throws Exception {
        // USAT, UXTB16 and UXTAB16 used to fall through to UndefinedException at the
        // end of executeARMPage23. Make sure all three execute cleanly.
        CPU cpu = cpu();
        for(int word : new int[] {0xE6E80011, 0xE6CF0071, 0xE6C10072}) {
            cpu.executeARM(word);
        }
    }
}
