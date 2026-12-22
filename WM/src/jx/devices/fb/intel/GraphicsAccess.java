package jx.devices.fb.intel;

/**
 * All that the driver does with the hardware, so that its logic can be tested without it.
 */
interface GraphicsAccess {

    /** A 32 bit register, by its byte offset */
    int read(int register);

    void write(int register, int value);

    /** Entry of the graphics translation table for this 4 KB page of the aperture */
    int readTranslation(int page);

    /** Graphics memory through the aperture, by byte offset, 32 bits at a time */
    int readMemory(int offset);

    void writeMemory(int offset, int value);

    /** Fills this many bytes, a multiple of 4 */
    void fillMemory(int offset, int bytes, int value);

    /** Bit 5 of the VGA register SR01: the VGA part does not read the memory. @return the old state */
    boolean setVGAScreenOff(boolean off);

    /** Real time in milliseconds, 30 bits */
    int millis();

    /** Lets other threads run while waiting */
    void yield();

    void log(String text);
}
