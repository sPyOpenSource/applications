package org.jnode.fs.jfat;

/**
 * One change of the file system at a time. "synchronized" has no effect on this system, and a
 * thread that waits for the device gives the processor to others, which could take the same free
 * cluster. Threads are not preempted, so a variable is enough.
 */
final class FatLock {

    private static boolean locked;

    private FatLock() {
    }

    static void lock() {
        while (locked) {
            Thread.yield();
        }
        locked = true;
    }

    static void unlock() {
        locked = false;
    }
}
