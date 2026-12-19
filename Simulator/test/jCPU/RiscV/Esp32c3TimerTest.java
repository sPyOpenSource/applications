package jCPU.RiscV;

import static org.junit.Assert.*;
import org.junit.Test;

public class Esp32c3TimerTest {
    private long cycles;
    private final Esp32c3Clock clock = new Esp32c3Clock(() -> cycles);

    private void advanceMicros(long us) {
        cycles += us * (Esp32c3Clock.CPU_HZ / 1_000_000);
    }

    @Test
    public void clockConvertsCpuCyclesToTicks() {
        cycles = Esp32c3Clock.CPU_HZ; // one second
        assertEquals(16_000_000, clock.ticks(Esp32c3Clock.SYSTIMER_HZ));
        assertEquals(40_000_000, clock.ticks(Esp32c3Clock.XTAL_HZ));
        cycles = 10;
        assertEquals(1, clock.ticks(Esp32c3Clock.SYSTIMER_HZ));
    }

    /* ----------------------------- SYSTIMER ---------------------------- */

    private static long readUnit(Esp32c3Systimer t, int unit) {
        int op = unit == 0 ? Esp32c3Systimer.UNIT0_OP : Esp32c3Systimer.UNIT1_OP;
        int hi = unit == 0 ? Esp32c3Systimer.UNIT0_VALUE_HI : Esp32c3Systimer.UNIT1_VALUE_HI;
        t.writeWord(op, Esp32c3Systimer.UPDATE);
        assertTrue((t.readWord(op) & Esp32c3Systimer.VALUE_VALID) != 0);
        return ((long) t.readWord(hi) << 32) | (t.readWord(hi + 4) & 0xFFFFFFFFL);
    }

    @Test
    public void systimerUnit0CountsAt16MHz() {
        Esp32c3Systimer t = new Esp32c3Systimer(clock);
        advanceMicros(1000);
        assertEquals(16_000, readUnit(t, 0));
        advanceMicros(1);
        assertEquals(16_016, readUnit(t, 0));
    }

    @Test
    public void systimerUnit1RunsOnlyWhenEnabled() {
        Esp32c3Systimer t = new Esp32c3Systimer(clock);
        advanceMicros(100);
        assertEquals(0, readUnit(t, 1));
        t.writeWord(Esp32c3Systimer.CONF, Esp32c3Systimer.UNIT0_WORK_EN | Esp32c3Systimer.UNIT1_WORK_EN);
        advanceMicros(100);
        assertEquals(1600, readUnit(t, 1));
        t.writeWord(Esp32c3Systimer.CONF, Esp32c3Systimer.UNIT0_WORK_EN);
        advanceMicros(100);
        assertEquals(1600, readUnit(t, 1));
    }

    @Test
    public void systimerLoad() {
        Esp32c3Systimer t = new Esp32c3Systimer(clock);
        t.writeWord(Esp32c3Systimer.UNIT0_LOAD_HI, 0x1);
        t.writeWord(Esp32c3Systimer.UNIT0_LOAD_LO, 0x10);
        t.writeWord(Esp32c3Systimer.UNIT0_LOAD, 1);
        advanceMicros(1);
        assertEquals(0x1_0000_0010L + 16, readUnit(t, 0));
    }

    @Test
    public void systimerOneShotComparator() {
        Esp32c3Systimer t = new Esp32c3Systimer(clock);
        t.writeWord(Esp32c3Systimer.TARGET0_HI, 0);
        t.writeWord(Esp32c3Systimer.TARGET0_HI + 4, 16_000);   // 1 ms
        t.writeWord(Esp32c3Systimer.TARGET0_CONF, 0);          // one-shot, unit 0
        t.writeWord(Esp32c3Systimer.COMP0_LOAD, 1);
        t.writeWord(Esp32c3Systimer.CONF, Esp32c3Systimer.UNIT0_WORK_EN | (1 << 24)); // target0 work en
        t.writeWord(Esp32c3Systimer.INT_ENA, 1);
        advanceMicros(999);
        assertFalse(t.interruptPending());
        advanceMicros(1);
        assertTrue(t.interruptPending());
        assertEquals(1, t.readWord(Esp32c3Systimer.INT_ST));
        t.writeWord(Esp32c3Systimer.INT_CLR, 1);
        advanceMicros(5000);
        assertFalse("one-shot fires once", t.interruptPending());
    }

    @Test
    public void systimerPeriodicComparator() {
        Esp32c3Systimer t = new Esp32c3Systimer(clock);
        t.writeWord(Esp32c3Systimer.TARGET0_CONF + 4, Esp32c3Systimer.PERIOD_MODE | 16_000); // target1, 1 ms
        t.writeWord(Esp32c3Systimer.COMP0_LOAD + 4, 1);
        t.writeWord(Esp32c3Systimer.CONF, Esp32c3Systimer.UNIT0_WORK_EN | (1 << 23));
        t.writeWord(Esp32c3Systimer.INT_ENA, 2);
        for (int i = 0; i < 3; i++) {
            advanceMicros(1000);
            assertTrue("tick " + i, t.interruptPending());
            t.writeWord(Esp32c3Systimer.INT_CLR, 2);
            assertFalse(t.interruptPending());
        }
    }

    /* ------------------------------- TIMG ------------------------------ */

    @Test
    public void timgT0CountsApbThroughDivider() {
        Esp32c3Timg t = new Esp32c3Timg(clock);
        // enabled, counting up, APB 80 MHz / 80 = 1 MHz
        t.writeWord(Esp32c3Timg.T0CONFIG, Esp32c3Timg.T0_EN | Esp32c3Timg.T0_INCREASE | (80 << 13));
        advanceMicros(250);
        t.writeWord(Esp32c3Timg.T0UPDATE, 1 << 31);
        assertEquals(250, t.readWord(Esp32c3Timg.T0LO));
        assertEquals(0, t.readWord(Esp32c3Timg.T0HI));
    }

    @Test
    public void timgT0LoadAndAlarm() {
        Esp32c3Timg t = new Esp32c3Timg(clock);
        t.writeWord(Esp32c3Timg.T0LOADLO, 1000);
        t.writeWord(Esp32c3Timg.T0LOAD, 1);
        t.writeWord(Esp32c3Timg.T0ALARMLO, 1100);
        t.writeWord(Esp32c3Timg.INT_ENA, 1);
        t.writeWord(Esp32c3Timg.T0CONFIG, Esp32c3Timg.T0_EN | Esp32c3Timg.T0_INCREASE
                | Esp32c3Timg.T0_ALARM_EN | Esp32c3Timg.T0_USE_XTAL | (40 << 13)); // XTAL / 40 = 1 MHz
        advanceMicros(99);
        assertFalse(t.interruptPending());
        advanceMicros(1);
        assertTrue(t.interruptPending());
        assertEquals("alarm disarms", 0, t.readWord(Esp32c3Timg.T0CONFIG) & Esp32c3Timg.T0_ALARM_EN);
    }

    @Test
    public void timgRtcCalibrationCompletesAtOnce() {
        Esp32c3Timg t = new Esp32c3Timg(clock);
        int cfg = (1024 << 16); // 1024 cycles of RC_SLOW
        t.writeWord(Esp32c3Timg.RTCCALICFG, cfg);
        assertEquals(0, t.readWord(Esp32c3Timg.RTCCALICFG) & Esp32c3Timg.RTC_CALI_RDY);
        t.writeWord(Esp32c3Timg.RTCCALICFG, cfg | Esp32c3Timg.RTC_CALI_START);
        assertNotEquals(0, t.readWord(Esp32c3Timg.RTCCALICFG) & Esp32c3Timg.RTC_CALI_RDY);
        assertEquals(0, t.readWord(Esp32c3Timg.RTCCALICFG2) & 1); // no timeout
        long xtalCycles = (t.readWord(Esp32c3Timg.RTCCALICFG1) & 0xFFFFFFFFL) >>> 7;
        assertEquals(1024L * 40_000_000 / 136_000, xtalCycles);
    }

    /* --------------------------- through the bus ----------------------- */

    @Test
    public void wordStoreReachesTimerAsOneWrite() throws Exception {
        CPU sim = Esp32c3Loader.loadImage(new byte[4]);
        int base = Esp32c3MemoryMap.TIMG0_BASE;
        sim.memoryMap.write32(base + Esp32c3Timg.RTCCALICFG, Esp32c3Timg.RTC_CALI_START | (100 << 16));
        assertNotEquals(0, sim.memoryMap.read32(base + Esp32c3Timg.RTCCALICFG) & Esp32c3Timg.RTC_CALI_RDY);
        // byte reads see the same register
        assertEquals((byte) 0x80, sim.memoryMap.readByte(base + Esp32c3Timg.RTCCALICFG + 1)); // bit 15
    }

    @Test
    public void etsDelayAdvancesSimulatedTime() throws Exception {
        CPU sim = Esp32c3Loader.loadImage(new byte[4]);
        int op = Esp32c3MemoryMap.SYSTIMER_BASE + Esp32c3Systimer.UNIT0_OP;
        sim.reg[10] = 1000; // 1 ms
        sim.reg[1] = Esp32c3MemoryMap.SRAM_BASE;
        sim.pc = Esp32c3Rom.address("ets_delay_us");
        sim.step();
        sim.memoryMap.write32(op, Esp32c3Systimer.UPDATE);
        long v = sim.memoryMap.read32(Esp32c3MemoryMap.SYSTIMER_BASE + Esp32c3Systimer.UNIT0_VALUE_LO);
        assertTrue("systimer moved ~1 ms: " + v, v >= 16_000 && v < 16_100);
    }
}
