package AI;

import jx.fs.FS;
import jx.fs.InodeImpl;
import jx.fs.Node;
import jx.timer.TimerHandler;
import jx.timer.TimerManager;
import jx.zero.AtomicVariable;
import jx.zero.CPUManager;
import jx.zero.Clock;
import jx.zero.Debug;
import jx.zero.Memory;
import jx.zero.MemoryManager;
import jx.zero.Naming;
import jx.zero.debug.DebugChannel;

import org.jnode.driver.block.usb.storage.scsi.USBStorageMount;

/**
 * Saves the console output in bootlog.txt on the USB stick.
 *
 * The kernel keeps a copy of everything written to the console since boot (the
 * last 512 KB, see DebugChannel.readLog). When the stick is mounted, the log of
 * the previous boot is copied to bootlog-previous.txt and this boot's log is
 * written to bootlog.txt from the start; after that the new output is appended
 * every two seconds, so the file holds the messages up to shortly before a hang
 * or a crash. A machine without a serial port has no other record of them.
 */
public final class BootLogSaver implements Runnable, TimerHandler {

    public static final String FILE_NAME = "bootlog.txt";
    public static final String PREVIOUS_NAME = "bootlog-previous.txt";

    private static final int INTERVAL = 2000;
    private static final int CHUNK = 32768;
    private static final int RETRY_DELAY = 5;
    private static final int MAX_FAILURES = 5;
    /** Of the file that saveError() makes */
    private static final int MAX_NAME = 100;
    private static final int MODE = InodeImpl.S_IWUSR | InodeImpl.S_IRUGO;

    private static final Object WAITING = new Object();
    private static final Object SIGNAL = new Object();

    private final USBStorageMount storage;
    private final DebugChannel log;
    private final TimerManager timerManager;
    private final CPUManager cpuManager;
    private final Clock clock;
    private final AtomicVariable wakeup;
    private final byte[] buf = new byte[CHUNK];
    private final Memory mem;

    /** The log of the previous boot has been moved away: once per boot */
    private boolean rotated;
    /** The open file, or null */
    private Node file;
    /** The mount the file belongs to */
    private int fileMount = -1;
    /** Failed tries on the mount fileMount; the next try after RETRY_DELAY intervals */
    private int failures;
    private int delay;
    /** The next position in the kernel's log to save */
    private int logPos;
    /** The length of the file, as written by us */
    private int filePos;

    public BootLogSaver(Naming naming, USBStorageMount storage, TimerManager timerManager) {
        this.storage = storage;
        this.timerManager = timerManager;
        this.log = (DebugChannel) naming.lookup("DebugChannel0");
        this.cpuManager = (CPUManager) naming.lookup("CPUManager");
        this.clock = (Clock) naming.lookup("Clock");
        this.mem = ((MemoryManager) naming.lookup("MemoryManager")).alloc(CHUNK);
        this.wakeup = cpuManager.getAtomicVariable();
        this.wakeup.set(SIGNAL);
        this.wakeup.activateListMode();
    }

    /**
     * Saves what is there first, in the calling thread: the window manager and its graphics driver
     * start after this, and if they hang the machine the log of the boot is on the stick.
     */
    public void start() {
        save();
        new Thread(this, "BootLog").start();
    }

    @Override
    public void timer(Object arg) {
        wakeup.atomicUpdateUnblock(SIGNAL, null);
    }

    @Override
    public void run() {
        final int firstTick = timerManager.getCurrentTime();
        boolean timer = false;
        while (true) {
            save();
            // The timer interrupt may not run yet early in the boot
            if (!timer && timerManager.getCurrentTime() != firstTick) {
                timerManager.addMillisIntervalTimer(INTERVAL, INTERVAL, this, null);
                timer = true;
            }
            if (timer) {
                wakeup.set(WAITING);
                wakeup.blockIfEqual(WAITING);
            } else {
                final int start = clock.getTimeInMillis();
                while (clock.getTimeInMillis() - start < INTERVAL) {
                    cpuManager.yield();
                }
            }
        }
    }

    private void save() {
        if (!storage.isMounted()) {
            file = null;
            return;
        }
        final int mount = storage.getMountCount();
        if (mount != fileMount) {
            file = null;
            fileMount = mount;
            failures = 0;
            delay = 0;
        }
        if (failures >= MAX_FAILURES) {
            return;
        }
        if (delay > 0) {
            delay--;
            return;
        }
        try {
            if (file == null) {
                open();
            }
            append();
        } catch (Throwable t) {
            file = null;
            failures++;
            delay = RETRY_DELAY;
            if (failures == 1 || failures == MAX_FAILURES) {
                Debug.out.println("BootLog: cannot write " + FILE_NAME + ": " + t
                    + (failures == MAX_FAILURES ? ", giving up on this stick" : ", trying again"));
                saveError(t);
            }
        }
    }

    /**
     * A stick can take a directory entry and still refuse the data, so the reason goes into the
     * name of an empty file.
     */
    private void saveError(Throwable t) {
        final String reason = " " + t.getMessage();
        final StringBuffer name = new StringBuffer("bootlog-error");
        for (int i = 0; i < reason.length() && name.length() < MAX_NAME; i++) {
            final char c = reason.charAt(i);
            final boolean plain = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9');
            name.append(plain ? c : '-');
        }
        try {
            storage.getFileSystem().getCwdNode().create(name.toString() + ".txt", MODE);
        } catch (Throwable t2) {
            Debug.out.println("BootLog: cannot save the reason either: " + t2);
        }
    }

    private void open() throws Exception {
        final FS fs = storage.getFileSystem();
        if (fs == null) {
            throw new Exception("nothing mounted");
        }
        final Node root = fs.getCwdNode();
        final Node existing = root.getNode(FILE_NAME);
        if (rotated && existing != null && existing.isFile() && existing.getLength() == filePos) {
            // The same stick again: go on where we stopped
            file = existing;
            return;
        }
        // The first stick of this boot, or another one: keep its old log, write the whole log again
        if (existing != null && existing.isFile() && existing.getLength() > 0) {
            copy(existing, root.create(PREVIOUS_NAME, MODE));
        }
        file = root.create(FILE_NAME, MODE);
        filePos = 0;
        // From the start of the boot: if the kernel no longer has it, append() notes how much is lost
        logPos = 0;
        if (!rotated) {
            rotated = true;
            Debug.out.println("BootLog: saving the console output in " + FILE_NAME
                + " (the previous boot's in " + PREVIOUS_NAME + ")");
        }
    }

    private void copy(Node from, Node to) throws Exception {
        final int length = from.getLength();
        int pos = 0;
        while (pos < length) {
            final int n = from.read(mem, pos, Math.min(CHUNK, length - pos));
            if (n <= 0) {
                break;
            }
            to.write(mem, pos, n);
            pos += n;
        }
    }

    private void append() throws Exception {
        while (true) {
            int next = logPos;
            int n = log.readLog(logPos, buf, 0, CHUNK);
            if (n < 0) {
                // More output than the kernel keeps came between two saves
                final int start = log.getLogStart();
                n = toBytes("\n[BootLog: " + (start - logPos) + " bytes of the log are lost]\n");
                next = start;
            } else if (n == 0) {
                return;
            } else {
                next += n;
            }
            mem.copyFromByteArray(buf, 0, 0, n);
            final int written = file.write(mem, filePos, n);
            if (written != n) {
                throw new Exception("wrote " + written + " of " + n + " bytes");
            }
            filePos += n;
            // Only now: after a failed write the same text is written again
            logPos = next;
        }
    }

    private int toBytes(String s) {
        final int n = Math.min(s.length(), CHUNK);
        for (int i = 0; i < n; i++) {
            buf[i] = (byte) s.charAt(i);
        }
        return n;
    }
}
