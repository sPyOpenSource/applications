package jCPU.RiscV;

import jCPU.Peripheral;

/**
 * A peripheral made of 32-bit registers. Aligned word loads and stores reach
 * it as whole words (so a store that sets a trigger bit acts once, with the
 * full value); byte and halfword accesses are mapped onto the word.
 */
public interface RegisterPeripheral extends Peripheral {
    int readWord(int offset);

    void writeWord(int offset, int value);

    @Override
    default byte read(int offset) {
        return (byte) (readWord(offset & ~3) >>> (8 * (offset & 3)));
    }

    @Override
    default void write(int offset, byte value) {
        int shift = 8 * (offset & 3);
        int word = readWord(offset & ~3);
        writeWord(offset & ~3, (word & ~(0xFF << shift)) | ((value & 0xFF) << shift));
    }
}
