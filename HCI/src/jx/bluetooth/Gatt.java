package jx.bluetooth;

/**
 * The Attribute Protocol, and the part of the HID over GATT profile that a mouse needs: it reads the
 * description of the reports and switches their notifications on.
 */
final class Gatt {

    private static final int ERROR_RESPONSE = 0x01;
    private static final int MTU_REQUEST = 0x02;
    private static final int MTU_RESPONSE = 0x03;
    private static final int FIND_INFORMATION = 0x04;
    private static final int FIND_BY_TYPE_VALUE = 0x06;
    private static final int READ_BY_TYPE = 0x08;
    private static final int READ = 0x0A;
    private static final int READ_BLOB = 0x0C;
    private static final int WRITE = 0x12;
    private static final int NOTIFICATION = 0x1B;
    private static final int INDICATION = 0x1D;
    private static final int CONFIRMATION = 0x1E;
    private static final int WRITE_COMMAND = 0x52;

    private static final int REQUEST_NOT_SUPPORTED = 0x06;

    private static final int PRIMARY_SERVICE = 0x2800;
    private static final int CHARACTERISTIC = 0x2803;
    private static final int CLIENT_CONFIGURATION = 0x2902;
    private static final int REPORT_REFERENCE = 0x2908;
    private static final int DEVICE_NAME = 0x2A00;
    private static final int BOOT_MOUSE_INPUT = 0x2A33;
    private static final int REPORT_MAP = 0x2A4B;
    private static final int REPORT = 0x2A4D;
    private static final int PROTOCOL_MODE = 0x2A4E;
    private static final int SERVICE_HID = 0x1812;

    private static final int PROPERTY_NOTIFY = 0x10;
    private static final int INPUT_REPORT = 1;

    private static final int MTU = 185;
    private static final int DEFAULT_MTU = 23;
    private static final int TIMEOUT = 30000;
    private static final int MAX_SERVICES = 8;
    private static final int MAX_CHARACTERISTICS = 64;
    private static final int MAX_MAP = 4096;

    private final BluetoothHost host;

    Gatt(BluetoothHost host) {
        this.host = host;
    }

    // ---------------------------------------------------------------- what the device sends

    void received(Link link, byte[] p) throws BluetoothException {
        if (p.length == 0) {
            return;
        }
        final int code = p[0] & 0xff;
        if (code == NOTIFICATION && p.length >= 3) {
            report(link, Packet.get16(p, 1), p);
        } else if (code == INDICATION) {
            send(link, new byte[]{CONFIRMATION});
        } else if (code == MTU_REQUEST) {
            send(link, new Packet().add8(MTU_RESPONSE).add16(MTU).toArray());
        } else if ((code & 1) != 0) {
            link.attributeResponse = p;
        } else if ((code & 0x40) == 0) { // a request: there are no attributes here
            send(link, new Packet().add8(ERROR_RESPONSE).add8(code)
                .add16(p.length >= 3 ? Packet.get16(p, 1) : 0).add8(REQUEST_NOT_SUPPORTED).toArray());
        }
    }

    private void report(Link link, int handle, byte[] p) {
        if (!link.secure || link.reports == null) {
            return;
        }
        for (int i = 0; i < link.reportHandles.length; i++) {
            if (link.reportHandles[i] == handle) {
                host.mouseReport(link, link.handleReports[i], p, 3);
                return;
            }
        }
    }

    // ---------------------------------------------------------------- requests

    private void send(Link link, byte[] p) throws BluetoothException {
        host.hci.send(link, L2cap.CID_ATTRIBUTES, p);
    }

    /** @return the response, or null if the device has answered with an error */
    private byte[] request(Link link, byte[] p) throws BluetoothException {
        link.attributeResponse = null;
        send(link, p);
        final int deadline = host.hci.now() + TIMEOUT;
        while (true) {
            while (link.attributeResponse == null) {
                host.pump(link, deadline);
            }
            final byte[] r = link.attributeResponse;
            link.attributeResponse = null;
            if (r[0] == ERROR_RESPONSE && r.length >= 5 && r[1] == p[0]) {
                return null;
            }
            if (r[0] == p[0] + 1) {
                return r;
            }
        }
    }

    private static byte[] range(int code, int from, int to, int type) {
        return new Packet().add8(code).add16(from).add16(to).add16(type).toArray();
    }

    /** The value of an attribute, also if it is longer than a packet. Empty after an error. */
    private byte[] read(Link link, int handle) throws BluetoothException {
        final Packet all = new Packet();
        byte[] r = request(link, new Packet().add8(READ).add16(handle).toArray());
        int size = 0;
        while (r != null) {
            all.add(r, 1, r.length - 1);
            size += r.length - 1;
            if (r.length < link.attributeMtu || size >= MAX_MAP) {
                break;
            }
            r = request(link, new Packet().add8(READ_BLOB).add16(handle).add16(size).toArray());
        }
        return all.toArray();
    }

    private boolean write(Link link, int handle, byte[] value) throws BluetoothException {
        return request(link, new Packet().add8(WRITE).add16(handle).add(value).toArray()) != null;
    }

    // ---------------------------------------------------------------- HID over GATT

    /** @return the name that the device gives itself, or "" */
    String name(Link link) throws BluetoothException {
        final byte[] r = request(link, range(READ_BY_TYPE, 1, 0xffff, DEVICE_NAME));
        return r == null || r.length < 4 ? "" : Packet.text(r, 4, (r[1] & 0xff) - 2);
    }

    /**
     * Finds the reports of the mouse and switches them on. The connection must be encrypted.
     *
     * @throws BluetoothException if the device is no mouse
     */
    void start(Link link) throws BluetoothException {
        final byte[] mtu = request(link, new Packet().add8(MTU_REQUEST).add16(MTU).toArray());
        if (mtu != null && mtu.length >= 3) {
            link.attributeMtu = Math.max(DEFAULT_MTU, Math.min(MTU, Packet.get16(mtu, 1)));
        }
        int from = 1;
        for (int i = 0; i < MAX_SERVICES && from != 0; i++) {
            final byte[] r = request(link, new Packet().add8(FIND_BY_TYPE_VALUE).add16(from).add16(0xffff)
                .add16(PRIMARY_SERVICE).add16(SERVICE_HID).toArray());
            from = 0;
            if (r != null) {
                for (int at = 1; at + 4 <= r.length; at += 4) {
                    final int end = Packet.get16(r, at + 2);
                    service(link, Packet.get16(r, at), end);
                    from = end == 0xffff ? 0 : end + 1;
                }
            }
        }
        if (link.reportHandles.length == 0) {
            throw new BluetoothException("the device is no mouse");
        }
    }

    private void service(Link link, int start, int end) throws BluetoothException {
        // The characteristics: value handle, properties, UUID
        final int[] handles = new int[MAX_CHARACTERISTICS];
        final int[] properties = new int[MAX_CHARACTERISTICS];
        final int[] uuids = new int[MAX_CHARACTERISTICS];
        int count = 0;
        int from = start;
        while (from != 0 && from <= end) {
            final byte[] r = request(link, range(READ_BY_TYPE, from, end, CHARACTERISTIC));
            from = 0;
            if (r == null || r.length < 2) {
                break;
            }
            final int size = r[1] & 0xff;
            for (int at = 2; size >= 7 && at + size <= r.length && count < MAX_CHARACTERISTICS; at += size) {
                properties[count] = r[at + 2] & 0xff;
                handles[count] = Packet.get16(r, at + 3);
                uuids[count] = size == 7 ? Packet.get16(r, at + 5) : 0;
                from = handles[count] >= 0xffff || count == MAX_CHARACTERISTICS - 1 ? 0 : handles[count] + 1;
                count++;
            }
        }

        int bootMouse = -1;
        int protocolMode = -1;
        MouseReport[] reports = new MouseReport[0];
        for (int i = 0; i < count; i++) {
            if (uuids[i] == REPORT_MAP) {
                reports = MouseReport.parse(read(link, handles[i]));
            } else if (uuids[i] == BOOT_MOUSE_INPUT) {
                bootMouse = i;
            } else if (uuids[i] == PROTOCOL_MODE) {
                protocolMode = handles[i];
            }
        }
        boolean moves = false;
        for (int i = 0; i < count && reports.length > 0; i++) {
            if (uuids[i] != REPORT || (properties[i] & PROPERTY_NOTIFY) == 0) {
                continue;
            }
            final int[] d = descriptors(link, handles[i] + 1, last(handles, count, i, end));
            byte[] reference = d[1] == 0 ? new byte[0] : read(link, d[1]);
            if (reference.length < 2) {
                reference = new byte[]{0, INPUT_REPORT};
            }
            for (int j = 0; j < reports.length && reference[1] == INPUT_REPORT; j++) {
                if (reports[j].id == (reference[0] & 0xff) && enable(link, d[0], handles[i], reports[j])) {
                    moves |= reports[j].moves();
                }
            }
        }
        if (!moves && bootMouse >= 0 && protocolMode >= 0) {
            // The description is not usable, but the fixed format of the boot protocol is
            send(link, new Packet().add8(WRITE_COMMAND).add16(protocolMode).add8(0).toArray());
            final int[] d = descriptors(link, handles[bootMouse] + 1, last(handles, count, bootMouse, end));
            enable(link, d[0], handles[bootMouse], MouseReport.boot(0));
        }
    }

    /** The last attribute of a characteristic: before the declaration of the next one */
    private static int last(int[] handles, int count, int i, int end) {
        return i + 1 < count ? handles[i + 1] - 2 : end;
    }

    /** @return the handles of the client configuration and of the report reference, 0 if there is none */
    private int[] descriptors(Link link, int from, int to) throws BluetoothException {
        final int[] found = new int[2];
        int next = from;
        while (next <= to) {
            final byte[] r = request(link, new Packet().add8(FIND_INFORMATION).add16(next).add16(to).toArray());
            if (r == null || r.length < 6 || r[1] != 1) {
                break; // none, or only those with long UUIDs
            }
            for (int at = 2; at + 4 <= r.length; at += 4) {
                final int handle = Packet.get16(r, at);
                final int uuid = Packet.get16(r, at + 2);
                if (uuid == CLIENT_CONFIGURATION) {
                    found[0] = handle;
                } else if (uuid == REPORT_REFERENCE) {
                    found[1] = handle;
                }
                next = Math.max(next, handle) + 1;
            }
        }
        return found;
    }

    private boolean enable(Link link, int configuration, int handle, MouseReport report) throws BluetoothException {
        if (configuration == 0 || !write(link, configuration, new byte[]{1, 0})) {
            return false;
        }
        final int n = link.reportHandles.length;
        final int[] handles = new int[n + 1];
        final MouseReport[] reports = new MouseReport[n + 1];
        System.arraycopy(link.reportHandles, 0, handles, 0, n);
        System.arraycopy(link.handleReports, 0, reports, 0, n);
        handles[n] = handle;
        reports[n] = report;
        link.handleReports = reports;
        link.reportHandles = handles;
        return true;
    }
}
