package jx.bluetooth;

import java.util.Vector;

/**
 * Bluetooth mice, classic and Low Energy: finds and pairs them when the user asks for it, and takes
 * the paired ones back when they wake up.
 *
 * <p>Everything runs in one thread, in {@link #run}. The main loop handles one packet after the
 * other. Work with several steps, such as pairing, is started only by the main loop; while it waits
 * for a device it handles the packets of the other ones ({@link #pump}).
 */
public final class BluetoothHost {

    private static final int PAIRING_MILLIS = 90000;
    private static final int LE_SEARCH_MILLIS = 4000;
    /** In units of 1.28 s */
    private static final int INQUIRY_LENGTH = 4;
    private static final int CONNECT_TIMEOUT = 8000;
    private static final int SECURITY_TIMEOUT = 30000;
    private static final int CHANNEL_TIMEOUT = 5000;
    private static final int POLL_MILLIS = 1000;
    private static final int RETRY_MILLIS = 15000;
    private static final int MAX_LINKS = 4;
    private static final int MAX_ATTEMPTS = 2;

    private static final int SCAN_OFF = 0;
    private static final int SCAN_PAIRED = 1;
    private static final int SCAN_NEW = 2;

    private static final int NO_INPUT_NO_OUTPUT = 3;
    private static final int GENERAL_BONDING = 4;
    private static final int ERROR_PAIRING_NOT_ALLOWED = 0x18;
    private static final int ERROR_UNACCEPTABLE_ADDRESS = 0x0F;
    private static final int ERROR_KEY_MISSING = 0x06;
    private static final int ERROR_UNSUPPORTED_REMOTE_FEATURE = 0x1A;
    private static final int REASON_USER = 0x13;
    private static final int REASON_AUTHENTICATION = 0x05;

    private static final int APPEARANCE_HID = 0x03C0;
    private static final int APPEARANCE_MOUSE = 0x03C2;
    private static final int SERVICE_HID = 0x1812;

    private static final byte[] NONE = new byte[0];

    /** A device that could be the mouse that the user wants to pair */
    static final class Candidate {
        boolean le;
        int addressType;
        byte[] address;
        String name = "";
        int pageMode;
        int clockOffset;
        /** Low Energy: is it ready to be paired, and is it a mouse? The answers can come in two packets. */
        boolean discoverable;
        boolean mouse;
        int attempts;
    }

    final Hci hci;
    final L2cap l2cap;
    final Gatt gatt;
    private final HciTransport transport;
    private final BluetoothPlatform platform;
    private final LePairing lePairing;
    private final Bonds bonds;

    // Set by other threads
    private volatile boolean pairingWanted;
    private volatile boolean cancelWanted;
    private volatile boolean forgetWanted;
    private volatile boolean stopWanted;

    private byte[] ownAddress = new byte[6];
    private boolean classic;
    private boolean le;
    private String message = "";
    private String shown;

    private int scan = SCAN_OFF;
    private boolean pageScan;
    private boolean inquiry;
    private Vector candidates = new Vector();
    /** A paired Low Energy mouse that is calling: its address now */
    private byte[] callingAddress;
    private int callingType;
    private Bond calling;
    /** The result of the connection that is being made: -1 until it is there */
    private int connectStatus;
    private byte[] connectAddress;
    private Link connected;
    /** Classic: the device that may be paired now, and its new key */
    private byte[] pairingAddress;
    private byte[] newKey;

    public BluetoothHost(HciTransport transport, BluetoothPlatform platform) {
        this.transport = transport;
        this.platform = platform;
        this.hci = new Hci(transport);
        this.l2cap = new L2cap(hci, this);
        this.gatt = new Gatt(this);
        this.lePairing = new LePairing(this, platform);
        this.bonds = new Bonds(platform);
    }

    /** Is this a complete file with paired devices? */
    public static boolean isBondFile(byte[] data) {
        return Bonds.decode(data) != null;
    }

    // ---------------------------------------------------------------- for other threads

    /** Looks for a new mouse for some time */
    public void startPairing() {
        cancelWanted = false;
        pairingWanted = true;
        transport.wake();
    }

    public void cancelPairing() {
        pairingWanted = false;
        cancelWanted = true;
        transport.wake();
    }

    /** Removes all paired mice and their keys */
    public void forgetAll() {
        forgetWanted = true;
        transport.wake();
    }

    public void stop() {
        stopWanted = true;
        transport.wake();
    }

    // ---------------------------------------------------------------- the main loop

    /**
     * Works until {@link #stop} is called or the adapter is gone.
     *
     * @throws BluetoothException why it has ended
     */
    public void run() throws BluetoothException {
        try {
            say("Starting the adapter...");
            initialize();
            bonds.load();
            say("Ready.");
            while (!stopWanted) {
                if (forgetWanted) {
                    forgetWanted = false;
                    forget();
                }
                if (pairingWanted) {
                    pairingWanted = false;
                    search();
                }
                if (bonds.load()) {
                    show();
                }
                listen();
                final byte[] p = hci.next(POLL_MILLIS);
                if (p != null) {
                    dispatch(p);
                }
                work();
            }
        } finally {
            for (int i = 0; i < hci.links.size(); i++) {
                release((Link) hci.links.elementAt(i));
            }
        }
    }

    /** The work that the events have left for the main loop */
    private void work() throws BluetoothException {
        if (calling != null) {
            final Bond bond = calling;
            calling = null;
            if (link(bond) == null && hci.links.size() < MAX_LINKS) {
                reconnectLe(bond);
            }
        }
        for (int i = 0; i < hci.links.size(); i++) {
            final Link link = (Link) hci.links.elementAt(i);
            if (link.task == Link.RECONNECTED) {
                link.task = Link.IDLE;
                reconnectedClassic(link);
                return; // the list may have changed
            }
        }
    }

    /**
     * Handles one packet while the main loop waits for a device.
     *
     * @param link the connection that must stay, or null
     * @param deadline the end of the patience, compared with {@link Hci#now}
     */
    void pump(Link link, int deadline) throws BluetoothException {
        final int left = deadline - hci.now();
        if (left <= 0) {
            throw new BluetoothException("no answer from the device");
        }
        final byte[] p = hci.next(Math.min(left, POLL_MILLIS));
        if (p != null) {
            dispatch(p);
        }
        if (link != null && link.closed) {
            throw new BluetoothException("the connection is lost, reason " + Packet.hex(link.closeReason, 2));
        }
        if (stopWanted) {
            throw new BluetoothException("stopped");
        }
    }

    // ---------------------------------------------------------------- the status for the user

    private void say(String text) {
        if (!text.equals(message)) {
            platform.log(text);
        }
        message = text;
        show();
    }

    private void show() {
        final StringBuffer s = new StringBuffer(message);
        for (int i = 0; i < bonds.size(); i++) {
            final Bond bond = bonds.get(i);
            final Link link = link(bond);
            s.append('\n').append(bond.label())
                .append(link != null && link.reports != null ? ": connected" : ": not connected");
        }
        final String text = s.toString();
        if (!text.equals(shown)) {
            shown = text;
            platform.status(text);
        }
    }

    private static String because(BluetoothException e) {
        return e.getMessage();
    }

    // ---------------------------------------------------------------- the adapter

    private void initialize() throws BluetoothException {
        hci.require(Hci.RESET, NONE);
        ownAddress = Packet.copy(hci.require(Hci.READ_ADDRESS, NONE), 1, 6);
        final byte[] version = hci.require(Hci.READ_LOCAL_VERSION, NONE);
        final byte[] features = Packet.copy(hci.require(Hci.READ_LOCAL_FEATURES, NONE), 1, 8);
        classic = (features[4] & 0x20) == 0;
        le = (features[4] & 0x40) != 0;
        platform.log("adapter " + Packet.address(ownAddress) + ", version " + (version[1] & 0xff)
            + ", manufacturer " + Packet.get16(version, 5) + (classic ? ", classic" : "") + (le ? ", Low Energy" : ""));
        final byte[] buffers = hci.command(Hci.READ_BUFFER_SIZE, NONE);
        if (buffers[0] == 0 && buffers.length >= 8) {
            hci.setBuffers(Packet.get16(buffers, 1), Packet.get16(buffers, 4));
        }
        // All events that are used here, with those for secure simple pairing and Low Energy
        hci.command(Hci.SET_EVENT_MASK, new byte[]{-1, -1, -5, -1, 0x07, -8, -65, 0x3D});
        if (classic) {
            if ((features[6] & 0x08) != 0) {
                hci.command(Hci.WRITE_SIMPLE_PAIRING_MODE, new byte[]{1});
            }
            if ((features[6] & 0x01) == 0 || hci.command(Hci.WRITE_INQUIRY_MODE, new byte[]{2})[0] != 0) {
                hci.command(Hci.WRITE_INQUIRY_MODE, new byte[]{0});
            }
            hci.command(Hci.WRITE_CLASS_OF_DEVICE, new byte[]{0x04, 0x01, 0x00}); // a computer
            hci.command(Hci.WRITE_LOCAL_NAME, new Packet().add(new byte[]{'J', 'a', 'v', 'a', 'O', 'S'})
                .addZeros(242).toArray());
            // A mouse saves its battery with the sniff mode
            hci.command(Hci.WRITE_DEFAULT_LINK_POLICY, new byte[]{0x05, 0});
        }
        if (le) {
            if (classic) {
                hci.command(Hci.WRITE_LE_HOST_SUPPORT, new byte[]{1, 0});
            }
            hci.command(Hci.LE_SET_EVENT_MASK, new Packet().add8(0x3F).addZeros(7).toArray());
            final byte[] own = hci.command(Hci.LE_READ_BUFFER_SIZE, NONE);
            if (own[0] == 0 && own.length >= 4 && Packet.get16(own, 1) > 0 && own[3] != 0) {
                hci.setLeBuffers(Packet.get16(own, 1), own[3] & 0xff);
            }
        }
        scan = SCAN_OFF;
        pageScan = false;
    }

    /** Lets the paired mice come back: classic ones call us, Low Energy ones only show that they are there */
    private void listen() throws BluetoothException {
        boolean wantPageScan = false;
        boolean wantScan = false;
        boolean again = false;
        for (int i = 0; i < bonds.size(); i++) {
            final Bond bond = bonds.get(i);
            wantPageScan |= !bond.le;
            if (bond.paused && hci.now() - bond.pausedAt >= RETRY_MILLIS) {
                bond.paused = false;
                again = true;
            }
            wantScan |= bond.le && !bond.paused && link(bond) == null;
        }
        if (classic && wantPageScan != pageScan) {
            hci.command(Hci.WRITE_SCAN_ENABLE, new byte[]{(byte) (wantPageScan ? 2 : 0)});
            pageScan = wantPageScan;
        }
        if (le) {
            if (again) {
                scan(SCAN_OFF); // the controller reports each device once per scan
            }
            scan(wantScan && hci.links.size() < MAX_LINKS ? SCAN_PAIRED : SCAN_OFF);
        }
    }

    private void scan(int mode) throws BluetoothException {
        if (mode == scan) {
            return;
        }
        if (scan != SCAN_OFF) {
            hci.command(Hci.LE_SET_SCAN_ENABLE, new byte[]{0, 0});
            scan = SCAN_OFF;
        }
        if (mode != SCAN_OFF) {
            // For new devices all the time and with their names; else 30 of 60 ms and only listening
            final boolean search = mode == SCAN_NEW;
            hci.command(Hci.LE_SET_SCAN_PARAMETERS, new Packet().add8(search ? 1 : 0)
                .add16(0x60).add16(search ? 0x60 : 0x30).add8(0).add8(0).toArray());
            hci.command(Hci.LE_SET_SCAN_ENABLE, new byte[]{1, 1});
            scan = mode;
        }
    }

    // ---------------------------------------------------------------- finding a new mouse

    private void search() throws BluetoothException {
        candidates = new Vector();
        lePairing.prepare();
        say("Looking for a mouse. Switch it on and hold its pairing button until its light blinks.");
        final int end = hci.now() + PAIRING_MILLIS;
        boolean found = false;
        String problem = null;
        while (!found && !cancelWanted && !stopWanted && end - hci.now() > 0) {
            if (le) {
                scan(SCAN_NEW);
                collect(Math.min(end, hci.now() + LE_SEARCH_MILLIS));
                scan(SCAN_OFF);
            }
            if (classic && candidate() == null && !cancelWanted) {
                inquiry = true;
                if (hci.command(Hci.INQUIRY, new byte[]{0x33, (byte) 0x8B, (byte) 0x9E, INQUIRY_LENGTH, 0})[0] != 0) {
                    inquiry = false;
                }
                collect(hci.now() + 1280 * INQUIRY_LENGTH + 2000);
                if (inquiry) {
                    hci.command(Hci.INQUIRY_CANCEL, NONE);
                    inquiry = false;
                }
            }
            final Candidate c = candidate();
            if (c != null) {
                c.attempts++;
                try {
                    found = pair(c);
                } catch (BluetoothException e) {
                    problem = because(e);
                    say("Pairing failed: " + problem + ". Trying again.");
                }
            }
        }
        final boolean cancelled = cancelWanted;
        cancelWanted = false;
        if (!found) {
            say(cancelled ? "Ready." : problem != null ? "Pairing failed: " + problem + "."
                : "No mouse found. Is it in its pairing mode, and near the computer?");
        }
    }

    /** Waits until there is a candidate, the inquiry is over, or the time is */
    private void collect(int deadline) throws BluetoothException {
        final boolean inquiring = inquiry;
        while (candidate() == null && deadline - hci.now() > 0 && !cancelWanted && !stopWanted
            && (!inquiring || inquiry)) {
            final byte[] p = hci.next(Math.max(1, Math.min(deadline - hci.now(), POLL_MILLIS)));
            if (p != null) {
                dispatch(p);
            }
        }
    }

    /** The next device to try */
    private Candidate candidate() {
        for (int i = 0; i < candidates.size(); i++) {
            final Candidate c = (Candidate) candidates.elementAt(i);
            if (c.mouse && c.discoverable && c.attempts < MAX_ATTEMPTS) {
                return c;
            }
        }
        return null;
    }

    private Candidate candidate(boolean le, int type, byte[] address) {
        for (int i = 0; i < candidates.size(); i++) {
            final Candidate c = (Candidate) candidates.elementAt(i);
            if (c.le == le && c.addressType == type && Packet.equal(c.address, address)) {
                return c;
            }
        }
        final Candidate c = new Candidate();
        c.le = le;
        c.addressType = type;
        c.address = address;
        if (candidates.size() < 200) {
            candidates.addElement(c);
        }
        return c;
    }

    /** Classic: a device has answered the inquiry */
    private void inquiryResult(byte[] address, int pageMode, int deviceClass, int clockOffset, byte[] data) {
        // A peripheral with the bit for pointing devices
        if ((deviceClass & 0x1F00) != 0x0500 || (deviceClass & 0x80) == 0) {
            return;
        }
        final Candidate c = candidate(false, 0, address);
        c.mouse = true;
        c.discoverable = true;
        c.pageMode = pageMode;
        c.clockOffset = clockOffset;
        readData(c, data);
    }

    /** The names, services and flags in an advertisement or in an extended inquiry result */
    private static void readData(Candidate c, byte[] d) {
        int at = 0;
        while (at + 1 < d.length && d[at] != 0) {
            final int length = d[at] & 0xff; // with the type
            if (at + 1 + length > d.length) {
                return;
            }
            final int type = d[at + 1] & 0xff;
            if (type == 0x01 && length >= 2) {
                c.discoverable |= (d[at + 2] & 3) != 0;
            } else if (type == 0x08 || type == 0x09) {
                c.name = Packet.text(d, at + 2, length - 1);
            } else if (type == 0x19 && length >= 3) {
                final int appearance = Packet.get16(d, at + 2);
                if (appearance == APPEARANCE_MOUSE) {
                    c.mouse = true;
                } else if ((appearance & 0xFFC0) == APPEARANCE_HID && appearance != APPEARANCE_HID) {
                    c.attempts = MAX_ATTEMPTS; // a keyboard or a game pad
                }
            } else if (c.le && (type == 0x02 || type == 0x03)) {
                for (int i = at + 2; i + 1 < at + 1 + length; i += 2) {
                    // Without an appearance: the reports will show whether it is a mouse
                    c.mouse |= Packet.get16(d, i) == SERVICE_HID;
                }
            }
            at += 1 + length;
        }
    }

    private void advertised(int event, int type, byte[] address, byte[] data) {
        if (scan == SCAN_NEW) {
            readData(candidate(true, type, address), data);
        } else if (scan == SCAN_PAIRED && calling == null && (event == 0 || event == 1)) {
            final Bond bond = bonds.find(true, type, address);
            if (bond != null && !bond.paused && link(bond) == null) {
                calling = bond;
                callingAddress = address;
                callingType = type;
            }
        }
    }

    // ---------------------------------------------------------------- pairing

    private boolean pair(Candidate c) throws BluetoothException {
        final String label = c.name.length() > 0 ? c.name : Packet.address(c.address);
        say("Pairing with " + label + "...");
        Link link = null;
        boolean ok = false;
        try {
            final Bond bond;
            if (c.le) {
                link = connectLe(c.addressType, c.address);
                bond = lePairing.pair(link, ownAddress);
                link.secure = true;
                bond.name = c.name.length() > 0 ? c.name : gatt.name(link);
                gatt.start(link);
            } else {
                bond = new Bond();
                bond.address = c.address;
                bond.name = c.name;
                link = pairClassic(c, bond);
            }
            link.bond = bond;
            ok = true;
            final boolean stored = bonds.put(bond);
            ready(link);
            say(bond.label() + " is ready." + (stored ? ""
                : " Without the USB stick the pairing is lost when the computer is restarted."));
        } finally {
            pairingAddress = null;
            newKey = null;
            if (!ok && link != null) {
                disconnect(link, REASON_USER);
            }
        }
        return true;
    }

    private Link pairClassic(Candidate c, Bond bond) throws BluetoothException {
        pairingAddress = c.address;
        newKey = null;
        final Link link = connectClassic(c);
        boolean ok = false;
        try {
            secureClassic(link);
            if (newKey == null) {
                throw new BluetoothException("the mouse does not remember pairings");
            }
            bond.key = newKey;
            pairingAddress = null;
            if (bond.name.length() == 0) {
                bond.name = remoteName(c);
            }
            bond.descriptor = ServiceDiscovery.reportDescriptor(this, link);
            openInput(link, bond);
            ok = true;
        } finally {
            if (!ok) {
                disconnect(link, REASON_USER);
            }
        }
        return link;
    }

    private String remoteName;

    private String remoteName(Candidate c) throws BluetoothException {
        remoteName = null;
        if (hci.command(Hci.REMOTE_NAME_REQUEST, new Packet().add(c.address).add8(c.pageMode).add8(0)
            .add16(c.clockOffset | 0x8000).toArray())[0] == 0) {
            final int deadline = hci.now() + CONNECT_TIMEOUT;
            while (remoteName == null && deadline - hci.now() > 0) {
                pump(null, deadline);
            }
        }
        return remoteName == null ? "" : remoteName;
    }

    /** Checks the identity of the device and encrypts the connection; pairs if that is allowed now */
    private void secureClassic(Link link) throws BluetoothException {
        final byte[] handle = new Packet().add16(link.handle).toArray();
        link.authenticationStatus = Link.UNKNOWN;
        hci.require(Hci.AUTHENTICATION_REQUESTED, handle);
        int deadline = hci.now() + SECURITY_TIMEOUT;
        while (link.authenticationStatus == Link.UNKNOWN) {
            pump(link, deadline);
        }
        if (link.authenticationStatus != 0) {
            throw new BluetoothException(link.authenticationStatus == ERROR_KEY_MISSING
                ? "the mouse has forgotten this computer, pair it again"
                : "authentication error " + Packet.hex(link.authenticationStatus, 2));
        }
        if (!link.encrypted) {
            link.encryptionStatus = Link.UNKNOWN;
            hci.require(Hci.SET_CONNECTION_ENCRYPTION, new Packet().add(handle).add8(1).toArray());
            deadline = hci.now() + SECURITY_TIMEOUT;
            while (link.encryptionStatus == Link.UNKNOWN) {
                pump(link, deadline);
            }
            // Some old mice can not encrypt; their identity is checked nevertheless
            if (link.encryptionStatus != 0 && link.encryptionStatus != ERROR_UNSUPPORTED_REMOTE_FEATURE) {
                throw new BluetoothException("encryption error " + Packet.hex(link.encryptionStatus, 2));
            }
        }
        if (link.encrypted) {
            final byte[] size = hci.command(Hci.READ_ENCRYPTION_KEY_SIZE, handle);
            if (size[0] == 0 && size.length >= 4 && size[3] < 7) {
                throw new BluetoothException("the encryption is too weak");
            }
        }
        link.secure = true;
        link.identified = true;
        l2cap.secured(link);
    }

    /** Opens the channels for the input, if the mouse has not done it */
    private void openInput(Link link, Bond bond) throws BluetoothException {
        final Link.Channel control = l2cap.ensure(link, L2cap.PSM_HID_CONTROL);
        l2cap.ensure(link, L2cap.PSM_HID_INTERRUPT);
        MouseReport[] reports = MouseReport.parse(bond.descriptor);
        if (reports.length == 0) {
            // Without a usable description: the boot protocol, which has a fixed format
            link.handshake = Link.UNKNOWN;
            hci.send(link, control.remote, new byte[]{0x70});
            final int deadline = hci.now() + CHANNEL_TIMEOUT;
            while (link.handshake == Link.UNKNOWN && deadline - hci.now() > 100) {
                pump(link, deadline);
            }
            if (link.handshake != 0) {
                throw new BluetoothException("the reports of the mouse are not understood");
            }
            reports = new MouseReport[]{MouseReport.boot(2)};
        }
        link.reports = reports;
    }

    private void ready(Link link) {
        if (link.le) {
            link.reports = link.handleReports;
        }
        platform.log(link.bond.label() + " connected (" + (link.le ? "Low Energy" : "classic") + ")");
        show();
    }

    // ---------------------------------------------------------------- connections

    /** The connection to this device, or null */
    private Link link(Bond bond) {
        for (int i = 0; i < hci.links.size(); i++) {
            final Link link = (Link) hci.links.elementAt(i);
            if (link.bond != null && link.bond.is(bond.le, bond.addressType, bond.address)) {
                return link;
            }
        }
        return null;
    }

    private Link connectClassic(Candidate c) throws BluetoothException {
        connectAddress = c.address;
        connectStatus = Link.UNKNOWN;
        connected = null;
        // All packet types without EDR restrictions, and the mouse may ask to change the roles
        hci.require(Hci.CREATE_CONNECTION, new Packet().add(c.address).add16(0xCC18).add8(c.pageMode).add8(0)
            .add16(c.clockOffset | 0x8000).add8(1).toArray());
        final int deadline = hci.now() + SECURITY_TIMEOUT;
        while (connectStatus == Link.UNKNOWN) {
            pump(null, deadline);
        }
        return result();
    }

    private Link result() throws BluetoothException {
        final Link link = connected;
        connectAddress = null;
        connected = null;
        if (connectStatus != 0 || link == null) {
            throw new BluetoothException("no connection, error " + Packet.hex(connectStatus, 2));
        }
        return link;
    }

    private Link connectLe(int type, byte[] address) throws BluetoothException {
        scan(SCAN_OFF);
        connectAddress = address;
        connectStatus = Link.UNKNOWN;
        connected = null;
        // Intervals of 10 to 15 ms, 3 s until the connection counts as lost
        hci.require(Hci.LE_CREATE_CONNECTION, new Packet().add16(0x60).add16(0x60).add8(0).add8(type).add(address)
            .add8(0).add16(8).add16(12).add16(0).add16(300).add16(0).add16(0).toArray());
        int deadline = hci.now() + CONNECT_TIMEOUT;
        boolean cancelled = false;
        while (connectStatus == Link.UNKNOWN) {
            if (!cancelled && deadline - hci.now() <= 100) {
                // The answer to the cancellation is the event for the connection, with an error
                hci.command(Hci.LE_CREATE_CONNECTION_CANCEL, NONE);
                cancelled = true;
                deadline = hci.now() + CHANNEL_TIMEOUT;
            }
            pump(null, deadline);
        }
        return result();
    }

    void encryptLe(Link link, byte[] key, byte[] diversifier, byte[] random) throws BluetoothException {
        link.encryptionStatus = Link.UNKNOWN;
        hci.require(Hci.LE_START_ENCRYPTION, new Packet().add16(link.handle).add(random).add(diversifier)
            .add(key).toArray());
        final int deadline = hci.now() + SECURITY_TIMEOUT;
        while (link.encryptionStatus == Link.UNKNOWN) {
            pump(link, deadline);
        }
        if (link.encryptionStatus != 0 || !link.encrypted) {
            throw new BluetoothException(link.encryptionStatus == ERROR_KEY_MISSING
                ? "the mouse has forgotten this computer, pair it again"
                : "encryption error " + Packet.hex(link.encryptionStatus, 2));
        }
    }

    private void reconnectLe(Bond bond) throws BluetoothException {
        Link link = null;
        try {
            link = connectLe(callingType, callingAddress);
            link.bond = bond;
            encryptLe(link, bond.key, bond.diversifier, bond.random);
            link.secure = true;
            gatt.start(link);
            ready(link);
        } catch (BluetoothException e) {
            failed(bond, e);
            if (link != null) {
                disconnect(link, REASON_USER);
            }
        }
    }

    /** A paired classic mouse has called */
    private void reconnectedClassic(Link link) throws BluetoothException {
        try {
            secureClassic(link);
            final int deadline = hci.now() + CHANNEL_TIMEOUT;
            while (link.open(L2cap.PSM_HID_INTERRUPT) == null && deadline - hci.now() > 100) {
                pump(link, deadline);
            }
            openInput(link, link.bond);
            ready(link);
        } catch (BluetoothException e) {
            failed(link.bond, e);
            disconnect(link, REASON_AUTHENTICATION);
        }
    }

    private void failed(Bond bond, BluetoothException e) {
        bond.paused = true;
        bond.pausedAt = hci.now();
        if (!stopWanted) {
            say(bond.label() + ": " + because(e));
        }
    }

    private void disconnect(Link link, int reason) throws BluetoothException {
        if (link.closed) {
            return;
        }
        link.reports = null;
        hci.command(Hci.DISCONNECT, new Packet().add16(link.handle).add8(reason).toArray());
        final int deadline = hci.now() + CHANNEL_TIMEOUT;
        while (!link.closed && deadline - hci.now() > 0) {
            final byte[] p = hci.next(POLL_MILLIS);
            if (p != null) {
                dispatch(p);
            }
        }
        if (!link.closed) {
            closed(link, reason);
        }
    }

    private void closed(Link link, int reason) {
        link.closed = true;
        link.closeReason = reason;
        release(link);
        hci.remove(link);
        if (link.reports != null) {
            link.reports = null;
            platform.log(link.bond.label() + " disconnected, reason " + Packet.hex(reason, 2));
            show();
        }
    }

    /** No button stays down */
    private void release(Link link) {
        if (link.buttons != 0) {
            link.buttons = 0;
            platform.mouse(0, 0, 0);
        }
    }

    private void forget() throws BluetoothException {
        while (hci.links.size() > 0) {
            disconnect((Link) hci.links.elementAt(0), REASON_USER);
        }
        calling = null;
        say(bonds.clear() ? "All paired mice are removed." : "All paired mice are removed, but the USB stick is not there.");
    }

    // ---------------------------------------------------------------- input

    /** A report, without its number, from this position on */
    void mouseReport(Link link, MouseReport report, byte[] data, int offset) {
        if (!report.decode(data, offset, data.length - offset)) {
            return;
        }
        final int before = link.buttons;
        if (report.hasButton()) {
            link.buttons = report.buttons;
        }
        if (link.buttons != before || report.dx != 0 || report.dy != 0) {
            platform.mouse(link.buttons, report.dx, report.dy);
        }
    }

    /** A frame on one of the two HID channels */
    void classicInput(Link link, Link.Channel c, byte[] d) {
        if (d.length == 0) {
            return;
        }
        if (c.psm == L2cap.PSM_HID_CONTROL) {
            if ((d[0] & 0xf0) == 0) {
                link.handshake = d[0] & 0x0f;
            } else if (d[0] == 0x15 && link.bond != null && link.secure) {
                platform.log(link.bond.label() + " has ended the pairing");
                bonds.remove(link.bond);
                show();
            }
            return;
        }
        if (d[0] != (byte) 0xA1 || !link.secure || link.reports == null) {
            return;
        }
        for (int i = 0; i < link.reports.length; i++) {
            final MouseReport r = link.reports[i];
            if (r.id == 0) {
                mouseReport(link, r, d, 1);
                return;
            }
            if (d.length >= 2 && r.id == (d[1] & 0xff)) {
                mouseReport(link, r, d, 2);
                return;
            }
        }
    }

    // ---------------------------------------------------------------- events

    private void dispatch(byte[] packet) throws BluetoothException {
        try {
            if (packet[0] == HciTransport.ACL) {
                l2cap.packet(packet);
            } else if (packet.length >= 3) {
                event(packet[1] & 0xff, Packet.tail(packet, 3));
            }
        } catch (ArrayIndexOutOfBoundsException e) {
            platform.log("damaged packet, type " + packet[0]);
        }
    }

    boolean isPairing(byte[] address) {
        return pairingAddress != null && Packet.equal(pairingAddress, address);
    }

    private void event(int code, byte[] d) throws BluetoothException {
        switch (code) {
            case Hci.EVENT_INQUIRY_COMPLETE:
                inquiry = false;
                break;
            case Hci.EVENT_INQUIRY_RESULT:
                for (int i = 0; i < d[0]; i++) {
                    final int at = 1 + 14 * i;
                    inquiryResult(Packet.copy(d, at, 6), d[at + 6], Packet.get24(d, at + 9), Packet.get16(d, at + 12), NONE);
                }
                break;
            case Hci.EVENT_INQUIRY_RESULT_RSSI:
                for (int i = 0; i < d[0]; i++) {
                    final int at = 1 + 14 * i;
                    inquiryResult(Packet.copy(d, at, 6), d[at + 6], Packet.get24(d, at + 8), Packet.get16(d, at + 11), NONE);
                }
                break;
            case Hci.EVENT_EXTENDED_INQUIRY_RESULT:
                inquiryResult(Packet.copy(d, 1, 6), d[7], Packet.get24(d, 9), Packet.get16(d, 12), Packet.tail(d, 15));
                break;
            case Hci.EVENT_CONNECTION_REQUEST:
                connectionRequest(Packet.copy(d, 0, 6), d[9]);
                break;
            case Hci.EVENT_CONNECTION_COMPLETE:
                connectionComplete(d[0] & 0xff, Packet.get16(d, 1) & 0xfff, false, 0, Packet.copy(d, 3, 6));
                break;
            case Hci.EVENT_DISCONNECTION_COMPLETE:
                if (d[0] == 0) {
                    final Link link = hci.link(Packet.get16(d, 1) & 0xfff);
                    if (link != null) {
                        closed(link, d[3] & 0xff);
                    }
                }
                break;
            case Hci.EVENT_AUTHENTICATION_COMPLETE: {
                final Link link = hci.link(Packet.get16(d, 1) & 0xfff);
                if (link != null) {
                    link.authenticationStatus = d[0] & 0xff;
                }
                break;
            }
            case Hci.EVENT_REMOTE_NAME:
                remoteName = d[0] == 0 ? Packet.text(d, 7, d.length - 7) : "";
                break;
            case Hci.EVENT_ENCRYPTION_CHANGE: {
                final Link link = hci.link(Packet.get16(d, 1) & 0xfff);
                if (link != null) {
                    if (d[0] == 0) {
                        link.encrypted = d[3] != 0;
                        link.secure = link.encrypted && (link.secure || link.identified);
                    }
                    link.encryptionStatus = d[0] & 0xff;
                }
                break;
            }
            case Hci.EVENT_ENCRYPTION_KEY_REFRESH: {
                final Link link = hci.link(Packet.get16(d, 1) & 0xfff);
                if (link != null) {
                    link.encryptionStatus = d[0] & 0xff;
                }
                break;
            }
            case Hci.EVENT_LE:
                lowEnergyEvent(d);
                break;
            default:
                securityEvent(code, d);
                break;
        }
    }

    /** Classic: what the controller asks during authentication and pairing */
    private void securityEvent(int code, byte[] d) throws BluetoothException {
        switch (code) {
            case Hci.EVENT_LINK_KEY_REQUEST: {
                final byte[] address = Packet.copy(d, 0, 6);
                final Bond bond = isPairing(address) ? null : bonds.find(false, 0, address);
                if (bond != null) {
                    hci.command(Hci.LINK_KEY_REPLY, new Packet().add(address).add(bond.key).toArray());
                } else {
                    hci.command(Hci.LINK_KEY_NEGATIVE_REPLY, address);
                }
                break;
            }
            case Hci.EVENT_LINK_KEY_NOTIFICATION:
                if (isPairing(Packet.copy(d, 0, 6))) {
                    newKey = Packet.copy(d, 6, 16);
                }
                break;
            case Hci.EVENT_PIN_CODE_REQUEST: {
                final byte[] address = Packet.copy(d, 0, 6);
                if (isPairing(address)) { // before Bluetooth 2.1 every mouse had this number
                    hci.command(Hci.PIN_CODE_REPLY, new Packet().add(address).add8(4)
                        .add(new byte[]{'0', '0', '0', '0'}).addZeros(12).toArray());
                } else {
                    hci.command(Hci.PIN_CODE_NEGATIVE_REPLY, address);
                }
                break;
            }
            case Hci.EVENT_IO_CAPABILITY_REQUEST: {
                final byte[] address = Packet.copy(d, 0, 6);
                if (isPairing(address)) {
                    hci.command(Hci.IO_CAPABILITY_REPLY, new Packet().add(address).add8(NO_INPUT_NO_OUTPUT).add8(0)
                        .add8(GENERAL_BONDING).toArray());
                } else {
                    hci.command(Hci.IO_CAPABILITY_NEGATIVE_REPLY,
                        new Packet().add(address).add8(ERROR_PAIRING_NOT_ALLOWED).toArray());
                }
                break;
            }
            case Hci.EVENT_USER_CONFIRMATION_REQUEST: {
                final byte[] address = Packet.copy(d, 0, 6);
                hci.command(isPairing(address) ? Hci.USER_CONFIRMATION_REPLY : Hci.USER_CONFIRMATION_NEGATIVE_REPLY,
                    address);
                break;
            }
            case Hci.EVENT_USER_PASSKEY_REQUEST:
                hci.command(Hci.USER_PASSKEY_NEGATIVE_REPLY, Packet.copy(d, 0, 6));
                break;
            case Hci.EVENT_REMOTE_OOB_REQUEST:
                hci.command(Hci.REMOTE_OOB_NEGATIVE_REPLY, Packet.copy(d, 0, 6));
                break;
            default:
                break;
        }
    }

    private void lowEnergyEvent(byte[] d) throws BluetoothException {
        switch (d[0]) {
            case 0x01: // connection complete
                connectionComplete(d[1] & 0xff, Packet.get16(d, 2) & 0xfff, true, d[5] & 1, Packet.copy(d, 6, 6));
                break;
            case 0x02: { // advertising reports
                int at = 2;
                for (int i = 0; i < d[1]; i++) {
                    final int length = d[at + 8] & 0xff;
                    advertised(d[at], d[at + 1] & 1, Packet.copy(d, at + 2, 6), Packet.copy(d, at + 9, length));
                    at += 10 + length;
                }
                break;
            }
            case 0x06: // the mouse wants another connection interval
                if (L2cap.validParameters(d, 3)) {
                    hci.command(Hci.LE_CONNECTION_PARAMETER_REPLY,
                        new Packet().add(d, 1, 10).add16(0).add16(0).toArray());
                }
                break;
            default:
                break;
        }
    }

    private void connectionRequest(byte[] address, int linkType) throws BluetoothException {
        if (linkType == 1 && bonds.find(false, 0, address) != null && hci.links.size() < MAX_LINKS) {
            hci.command(Hci.ACCEPT_CONNECTION, new Packet().add(address).add8(0).toArray());
        } else {
            hci.command(Hci.REJECT_CONNECTION, new Packet().add(address).add8(ERROR_UNACCEPTABLE_ADDRESS).toArray());
        }
    }

    private void connectionComplete(int status, int handle, boolean le, int type, byte[] address)
        throws BluetoothException {
        final boolean ours = connectAddress != null && (status != 0 && le || Packet.equal(connectAddress, address));
        if (status == 0) {
            final Link link = new Link(handle, le, type, address);
            hci.links.addElement(link);
            if (ours) {
                connected = link;
            } else if (!le) {
                link.bond = bonds.find(false, 0, address);
                if (link.bond != null) {
                    link.task = Link.RECONNECTED;
                } else {
                    hci.command(Hci.DISCONNECT, new Packet().add16(handle).add8(REASON_USER).toArray());
                }
            } else {
                hci.command(Hci.DISCONNECT, new Packet().add16(handle).add8(REASON_USER).toArray());
            }
        }
        if (ours) {
            connectStatus = status;
        }
    }
}
