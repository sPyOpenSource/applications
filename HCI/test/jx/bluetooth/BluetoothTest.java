package jx.bluetooth;

import java.util.Vector;

import jx.net.tls.P256;

/**
 * Tests of the Bluetooth protocols without hardware. Needs no test library, so it also runs on JX:
 * the compiler there is another one.
 */
public final class BluetoothTest {

    /** Where the results go */
    public interface Output {
        void println(String line);
    }

    /** The address of the computer */
    static final byte[] HOST = {0x11, 0x22, 0x33, 0x44, 0x55, 0x00};
    private static final byte[] MOUSE = {0x01, 0x02, 0x03, 0x04, 0x05, (byte) 0xC6};

    /** Keys in report 1; a mouse with 3 buttons, 5 spare bits, 12 bit x and y, wheel in report 2 */
    static final byte[] COMPOSITE = hex("05010906a1018501050719e029e71500250175019508810295057508150025650507190029"
        + "658100c0" + "05010902a10185020901a1000509190129031500250175019503810275059501810305010930093116"
        + "01f826ff07750c95028106093815812 57f750895018106c0c0");
    /** The example of the HID specification, E.10 */
    private static final byte[] SIMPLE = hex("05010902a1010901a10005091901290315002501950375018102950175058103"
        + "05010930093115812 57f750895028106c0c0");
    private static final byte[] KEYBOARD = hex("05010906a101050719e029e715002501750195088102c0");
    /** Report 2 of COMPOSITE: left button, x = -5, y = 300 */
    private static final byte[] MOVE = {0x01, (byte) 0xFB, (byte) 0xCF, 0x12, 0x00};
    private static final byte[] STILL = {0, 0, 0, 0, 0};

    private final Output out;
    private final int startTime;
    private int checks;
    private int failures;

    private BluetoothTest(Output out, int startTime) {
        this.out = out;
        this.startTime = startTime;
    }

    public static void main(String[] args) {
        final int failures = run(new Output() {
            @Override
            public void println(String line) {
                System.out.println(line);
            }
        }, 0x7ffffe00); // the clock overflows during the test
        if (failures != 0) {
            throw new Error(failures + " failures");
        }
    }

    /**
     * @param startTime of the simulated clock. No overflow on JX: its compiler makes a comparison of a
     *        and b from "a - b < 0", so there a time limit can end too early once in 25 days.
     * @return the number of failures
     */
    public static int run(Output out, int startTime) {
        final BluetoothTest t = new BluetoothTest(out, startTime);
        out.println("crypto");
        t.crypto();
        out.println("reports");
        t.reports();
        out.println("packets");
        t.packets();
        out.println("services");
        t.services();
        out.println("storage");
        t.storage();
        try {
            t.lowEnergy(false);
            t.lowEnergy(true);
            out.println("attacks");
            t.attacks();
            t.classic(false);
            t.classic(true);
            out.println("strangers");
            t.strangers();
            out.println("user");
            t.user();
            out.println("garbage");
            t.garbage();
        } catch (BluetoothException e) {
            t.check("no exception: " + e.getMessage(), false);
        }
        out.println("BluetoothTest: " + t.checks + " checks, " + t.failures + " failures");
        return t.failures;
    }

    private void check(String what, boolean ok) {
        checks++;
        if (!ok) {
            failures++;
            out.println("FAILED: " + what);
        }
    }

    static byte[] hex(String s) {
        final Packet p = new Packet();
        int high = -1;
        for (int i = 0; i < s.length(); i++) {
            final int digit = Character.digit(s.charAt(i), 16);
            if (digit >= 0) {
                if (high < 0) {
                    high = digit;
                } else {
                    p.add8(high << 4 | digit);
                    high = -1;
                }
            }
        }
        return p.toArray();
    }

    // ---------------------------------------------------------------- the vectors of the specification

    /** RFC 4493 and Core Specification, volume 3, part H, 2.2 and appendix D; volume 2, part G, 7.1.2 */
    private void crypto() {
        final byte[] zero = new byte[16];
        final byte[] k = hex("2b7e151628aed2a6abf7158809cf4f3c");
        final byte[] m = hex("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e51"
            + "30c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710");
        same("cmac 0", PairingCrypto.cmac(k, new byte[0]), "bb1d6929e95937287fa37d129b756746");
        same("cmac 16", PairingCrypto.cmac(k, Packet.copy(m, 0, 16)), "070a16b46b4d4144f79bdd9dd04a287c");
        same("cmac 40", PairingCrypto.cmac(k, Packet.copy(m, 0, 40)), "dfa66747de9ae63030ca32611497c827");
        same("cmac 64", PairingCrypto.cmac(k, m), "51f0bebf7e3b9d92fc49741779363cfe");

        same("c1", PairingCrypto.c1(zero, hex("5783d52156ad6f0e6388274ec6702ee0"), hex("07071000000101"),
            hex("05000800000302"), 1, hex("a1a2a3a4a5a6"), 0, hex("b1b2b3b4b5b6")), "1e1e3fef878988ead2a74dc5bef13b86");
        same("s1", PairingCrypto.s1(zero, hex("000f0e0d0c0b0a091122334455667788"),
            hex("010203040506070899aabbccddeeff00")), "9a1fe1f0e8b0f49b5b4216ae796da062");
        same("ah", PairingCrypto.ah(hex("ec0234a357c8ad05341010a60a397d9b"), hex("708194")), "0dfbaa");

        final byte[] a = hex("3f49f6d4a3c55f3874c9b3e3d2103f504aff607beb40b7995899b8a6cd3c1abd");
        final byte[] b = hex("55188b3d32f6bb9a900afcfbeed4e72a59cb9ac2f19d7cfb6b4fdd49f47fc5fd");
        final byte[] publicA = P256.publicKey(a);
        final byte[] publicB = P256.publicKey(b);
        same("public key A", publicA, "0420b003d2f297be2c5e2c83a7e9f9a5b9eff49111acf4fddbcc0301480e359de6"
            + "dc809c49652aeb6d63329abf5a52155c766345c28fed3024741c8ed01589d28b");
        same("public key B", publicB, "041ea1f0f01faf1d9609592284f19e4c0047b58afd8615a69f559077b22faaa190"
            + "4c55f33e429dad377356703a9ab85160472d1130e28e36765f89aff915b1214a");
        final String secret = "ec0234a357c8ad05341010a60a397d9b99796b13b4f866f1868d34f373bfa698";
        same("shared secret A", P256.sharedSecret(a, publicB), secret);
        same("shared secret B", P256.sharedSecret(b, publicA), secret);
        publicB[64] ^= 1;
        check("invalid public key", P256.sharedSecret(a, publicB) == null);

        final byte[] n1 = hex("d5cb8454d177733effffb2ec712baeab");
        final byte[] n2 = hex("a6e8e7cc25a75f6e216583f7ff3dc4cf");
        final byte[] a1 = hex("00561237 37bfce");
        final byte[] a2 = hex("00a713702dcfc1");
        same("f4", PairingCrypto.f4(hex("20b003d2f297be2c5e2c83a7e9f9a5b9eff49111acf4fddbcc0301480e359de6"),
            hex("55188b3d32f6bb9a900afcfbeed4e72a59cb9ac2f19d7cfb6b4fdd49f47fc5fd"), n1, 0),
            "f2c916f107a9bd1cf1eda1bea974872d");
        same("f5", PairingCrypto.f5(hex(secret), n1, n2, a1, a2),
            "2965f176a1084a02fd3f6a20ce636e20" + "6986791169d7cd23980522b594750a38");
        same("f6", PairingCrypto.f6(hex("2965f176a1084a02fd3f6a20ce636e20"), n1, n2,
            hex("12a3343bb453bb5408da42d20c2d0fc8"), hex("010102"), a1, a2), "e3c473989cd0e8c5d26c0b09da958f61");
    }

    private void same(String what, byte[] value, String expected) {
        check(what, value != null && Packet.equal(value, hex(expected)));
    }

    // ---------------------------------------------------------------- reports

    private void reports() {
        MouseReport[] r = MouseReport.parse(SIMPLE);
        check("simple mouse", r.length == 1 && r[0].id == 0 && r[0].moves());
        if (r.length == 1) {
            check("simple report", r[0].decode(new byte[]{0x06, 0x7F, (byte) 0x81}, 0, 3)
                && r[0].buttons == 6 && r[0].dx == 127 && r[0].dy == -127);
            check("short report", !r[0].decode(new byte[]{1, 1}, 0, 2));
        }
        r = MouseReport.parse(COMPOSITE);
        check("composite device: only the mouse", r.length == 1 && r[0].id == 2);
        if (r.length == 1) {
            check("12 bit movement", r[0].decode(MOVE, 0, MOVE.length)
                && r[0].buttons == 1 && r[0].dx == -5 && r[0].dy == 300);
        }
        check("keyboard", MouseReport.parse(KEYBOARD).length == 0);
        // Two 16 bit values, more than an event can carry
        r = MouseReport.parse(hex("05010902a10109301501260100093116008026ff7f7510950281 06c0"));
        check("16 bit movement", r.length == 1 && r[0].decode(new byte[]{0, 0x40, 0, (byte) 0x80}, 0, 4)
            && r[0].dx == 2047 && r[0].dy == -2047);
        // Absolute positions: a tablet
        check("tablet", MouseReport.parse(hex("05010902a1010930093116000026ff7f751095028102c0")).length == 0);
        for (int n = 0; n < COMPOSITE.length; n++) {
            MouseReport.parse(Packet.copy(COMPOSITE, 0, n)); // no exception
        }
        final MouseReport boot = MouseReport.boot(2);
        check("boot protocol", boot.decode(new byte[]{9, 9, 2, 1, -1}, 2, 3) && boot.buttons == 2 && boot.dx == 1
            && boot.dy == -1);
    }

    // ---------------------------------------------------------------- packets

    private void packets() {
        final Vector packets = new Vector();
        final PacketAssembler events = new PacketAssembler(HciTransport.EVENT, packets);
        final byte[] stream = hex("0e0401030c00" + "1000" + "0f0400010504");
        for (int size = 1; size <= stream.length; size++) {
            packets.removeAllElements();
            for (int at = 0; at < stream.length; at += size) {
                events.add(stream, at, Math.min(size, stream.length - at));
            }
            check("events in pieces of " + size, packets.size() == 3
                && Packet.equal((byte[]) packets.elementAt(0), hex("040e0401030c00"))
                && Packet.equal((byte[]) packets.elementAt(1), hex("041000"))
                && Packet.equal((byte[]) packets.elementAt(2), hex("040f0400010504")));
        }
        packets.removeAllElements();
        final PacketAssembler data = new PacketAssembler(HciTransport.ACL, packets);
        final byte[] big = new Packet().add16(0x2040).add16(1000).addZeros(1000).toArray();
        data.add(big, 0, 64);
        data.add(big, 64, big.length - 64);
        check("data packet", packets.size() == 1 && ((byte[]) packets.elementAt(0)).length == 1005);
        check("numbers", Packet.get16(new byte[]{(byte) 0x80, (byte) 0xFF}, 0) == 0xFF80
            && Packet.hex(0xBEEF, 4).equals("BEEF") && Packet.address(HOST).equals("00:55:44:33:22:11"));
        check("connection parameters", L2cap.validParameters(hex("060006000000c800"), 0)
            && !L2cap.validParameters(hex("050006000000c800"), 0) && !L2cap.validParameters(hex("0600800c64000a00"), 0));
    }

    private void services() {
        check("request", Packet.equal(ServiceDiscovery.request(1, new byte[]{0}),
            hex("0600010 00d 3503191124 0200 3503090206 00")));
        final byte[] record = FakeClassicMouse.record(SIMPLE);
        check("service record", Packet.equal(ServiceDiscovery.find(record), SIMPLE));
        for (int n = 0; n < record.length; n++) {
            check("part of a service record", ServiceDiscovery.find(Packet.copy(record, 0, n)).length == 0);
        }
    }

    private void storage() {
        final Bond b = new Bond();
        b.le = true;
        b.addressType = 1;
        b.address = MOUSE;
        b.key = hex("00112233445566778899aabbccddeeff");
        b.name = "One";
        b.descriptor = SIMPLE;
        final Vector v = new Vector();
        v.addElement(b);
        v.addElement(b);
        final byte[] file = Bonds.encode(v);
        final Vector back = Bonds.decode(file);
        check("two bonds", back != null && back.size() == 2);
        if (back != null) {
            final Bond c = (Bond) back.elementAt(1);
            check("bond", c.is(true, 1, MOUSE) && Packet.equal(c.key, b.key) && c.name.equals("One")
                && Packet.equal(c.descriptor, SIMPLE));
        }
        for (int i = 0; i < file.length; i += 7) {
            final byte[] damaged = Packet.copy(file, 0, file.length);
            damaged[i] ^= 0x10;
            check("damaged file", Bonds.decode(damaged) == null);
        }
        check("empty file", Bonds.decode(new byte[0]) == null);
        check("the key is not printed", b.toString().indexOf("0011") < 0);
    }

    // ---------------------------------------------------------------- whole sessions

    /** The system around the host */
    private static final class Platform implements BluetoothPlatform {
        byte[] file = new byte[0];
        boolean stick = true;
        String status = "";
        final StringBuffer log = new StringBuffer();
        int buttons;
        int x;
        int y;
        int events;
        private int seed;

        @Override
        public byte[] random() {
            final byte[] b = new byte[32];
            for (int i = 0; i < 32; i++) {
                seed = seed * 1103515245 + 12345;
                b[i] = (byte) (seed >> 16);
            }
            return b;
        }

        @Override
        public void log(String message) {
            log.append(message).append('\n');
        }

        @Override
        public void status(String text) {
            status = text;
        }

        @Override
        public void mouse(int buttons, int dx, int dy) {
            this.buttons = buttons;
            x += dx;
            y += dy;
            events++;
        }

        @Override
        public byte[] loadBonds() {
            return stick ? file : null;
        }

        @Override
        public boolean saveBonds(byte[] data) {
            if (stick) {
                file = data;
            }
            return stick;
        }
    }

    /** Runs a host with this controller for some time */
    private void session(final FakeController c, Platform p, final boolean pair, int millis) {
        final BluetoothHost host = new BluetoothHost(c, p);
        if (pair) {
            c.at(500, new FakeController.Action() {
                @Override
                void run() {
                    host.startPairing();
                }
            });
        }
        c.at(millis, new FakeController.Action() {
            @Override
            void run() {
                host.stop();
            }
        });
        try {
            host.run();
        } catch (BluetoothException e) {
            check("session: " + e.getMessage(), e.getMessage().equals("stopped"));
        }
        check("controller: " + c.violation, c.violation == null);
    }

    private static void reportAt(FakeController c, int millis, final FakeMouse mouse, final byte[] report) {
        c.at(millis, new FakeController.Action() {
            @Override
            void run() {
                mouse.report(report);
            }
        });
    }

    /** Moves with the left button down, then the connection breaks */
    private static void useAndLeave(final FakeController c, final FakeMouse mouse, int from) {
        reportAt(c, from, mouse, MOVE);
        reportAt(c, from + 10, mouse, MOVE);
        c.at(from + 500, new FakeController.Action() {
            @Override
            void run() {
                mouse.asleep = true;
                c.disconnect(mouse, 8);
            }
        });
    }

    private boolean used(Platform p) {
        return p.x == -10 && p.y == 600 && p.buttons == 0 && p.events == 3;
    }

    private void lowEnergy(boolean secureConnections) throws BluetoothException {
        final String kind = secureConnections ? "LE Secure Connections: " : "LE legacy: ";
        final Platform p = new Platform();
        FakeController c = new FakeController(startTime);
        final FakeLeMouse m = new FakeLeMouse(c, MOUSE, secureConnections);
        useAndLeave(c, m, 20000);
        session(c, p, true, 25000);
        check(kind + "paired, " + p.status, p.status.indexOf("BLE is ready.") == 0);
        check(kind + "used", used(p));
        check(kind + "parameters", m.updateAnswered);
        check(kind + "stored", p.file.length > 0);

        // After a restart, and with a new private address
        c = new FakeController(1000);
        final FakeLeMouse again = new FakeLeMouse(c, MOUSE, secureConnections);
        again.longTermKey = m.longTermKey;
        again.pairingMode = false;
        if (secureConnections) {
            again.newPrivateAddress(5);
        }
        final Platform q = new Platform();
        q.file = p.file;
        useAndLeave(c, again, 5000);
        c.at(7000, new FakeController.Action() {
            @Override
            void run() {
                q.x = 0;
                q.y = 0;
                q.events = 0;
                again.asleep = false;
                again.advertise();
            }
        });
        useAndLeave(c, again, 12000);
        session(c, q, false, 15000);
        check(kind + "back after a restart, " + q.log, used(q));

        // Somebody else with the same address, but without the key
        c = new FakeController(0);
        final FakeLeMouse other = new FakeLeMouse(c, MOUSE, secureConnections);
        other.pairingMode = false;
        final Platform r = new Platform();
        r.file = p.file;
        for (int i = 1; i < 20; i++) {
            c.at(i * 100, new FakeController.Action() {
                @Override
                void run() {
                    other.intrude(MOVE);
                }
            });
        }
        session(c, r, false, 5000);
        check(kind + "wrong key " + r.log + r.status, r.events == 0 && r.status.indexOf("pair it again") >= 0);

        final String all = p.log.toString() + q.log + r.log + p.status;
        final String key = jx.net.tls.Bytes.hex(Packet.reversed(m.longTermKey));
        check(kind + "no key in the log", all.toLowerCase().indexOf(key.substring(0, 8)) < 0
            && all.toLowerCase().indexOf(jx.net.tls.Bytes.hex(m.longTermKey).substring(0, 8)) < 0);
    }

    private void attacks() {
        for (int i = 0; i < 4; i++) {
            final Platform p = new Platform();
            final FakeController c = new FakeController(0);
            final FakeLeMouse m = new FakeLeMouse(c, MOUSE, i == 1);
            m.cheats = i == 0;
            m.invalidKey = i == 1;
            if (i == 2) {
                m.reportMap = KEYBOARD; // calls itself a mouse
            } else if (i == 3) {
                m.appearance = 0x03C1;
            }
            session(c, p, true, 100000);
            check("bad device " + i + ": " + p.status, p.events == 0 && p.file.length == 0 && !m.connected
                && p.status.indexOf(i == 3 ? "No mouse found" : "Pairing failed") == 0);
        }
    }

    private void classic(boolean old) throws BluetoothException {
        final String kind = old ? "classic with PIN and boot protocol: " : "classic: ";
        final Platform p = new Platform();
        FakeController c = new FakeController(0);
        c.legacyOnly = old;
        final FakeClassicMouse m = new FakeClassicMouse(c, MOUSE, old);
        if (old) {
            m.descriptor = new byte[0];
        }
        final byte[] move = old ? new byte[]{1, -5, 100} : MOVE;
        reportAt(c, 20000, m, move);
        session(c, p, true, 25000);
        check(kind + "paired, " + p.status, p.status.indexOf(old ? "Old is ready." : "BT 1 is ready.") == 0);
        check(kind + "used", p.x == -5 && p.y == (old ? 100 : 300) && p.events == 2 && p.buttons == 0);
        check(kind + "boot protocol", m.boot == old);
        check(kind + "encrypted first", !m.unprotected);

        for (int i = 0; i < 2; i++) { // with and without channels that the mouse opens
            c = new FakeController(0);
            final FakeClassicMouse again = new FakeClassicMouse(c, MOUSE, old);
            again.descriptor = m.descriptor;
            again.linkKey = m.linkKey;
            again.opensChannels = i == 0;
            final Platform q = new Platform();
            q.file = p.file;
            c.at(3000, new FakeController.Action() {
                @Override
                void run() {
                    again.call();
                }
            });
            reportAt(c, 15000, again, move);
            session(c, q, false, 17000);
            check(kind + "back after a restart " + i + ", " + q.log, q.x == -5 && !again.unprotected);
            check(kind + "had to wait for the encryption", i == 1 || again.pendingSeen);
        }

        c = new FakeController(0);
        final FakeClassicMouse other = new FakeClassicMouse(c, MOUSE, old);
        other.opensChannels = true;
        final Platform r = new Platform();
        r.file = p.file;
        c.at(3000, new FakeController.Action() {
            @Override
            void run() {
                other.call();
            }
        });
        reportAt(c, 8000, other, move);
        session(c, r, false, 10000);
        check(kind + "wrong key", r.events == 0 && !other.connected && !other.unprotected);
    }

    /** A device that was never paired calls */
    private void strangers() {
        final FakeController c = new FakeController(0);
        final FakeClassicMouse m = new FakeClassicMouse(c, MOUSE, false);
        final Platform p = new Platform();
        c.at(1000, new FakeController.Action() {
            @Override
            void run() {
                c.pageScan = true;
                m.call();
            }
        });
        session(c, p, false, 5000);
        check("stranger rejected", m.rejected && !m.connected);
    }

    /** Cancel, forget, and a USB stick that comes later */
    private void user() {
        final FakeController c = new FakeController(0);
        final FakeLeMouse m = new FakeLeMouse(c, MOUSE, false);
        m.asleep = true;
        final Platform p = new Platform();
        p.stick = false;
        final BluetoothHost host = new BluetoothHost(c, p);
        c.at(1000, new FakeController.Action() {
            @Override
            void run() {
                host.startPairing();
            }
        });
        c.at(8000, new FakeController.Action() {
            @Override
            void run() {
                host.cancelPairing();
            }
        });
        c.at(16000, new FakeController.Action() {
            @Override
            void run() {
                check("cancelled: " + p.status, p.status.equals("Ready."));
                m.asleep = false;
                host.startPairing();
            }
        });
        c.at(30000, new FakeController.Action() {
            @Override
            void run() {
                check("paired without a stick: " + p.status, m.connected && p.file.length == 0
                    && p.status.indexOf("Without the USB stick") > 0);
                p.stick = true;
            }
        });
        c.at(35000, new FakeController.Action() {
            @Override
            void run() {
                check("stored later", p.file.length > 0);
                host.forgetAll();
            }
        });
        c.at(40000, new FakeController.Action() {
            @Override
            void run() {
                check("forgotten", !m.connected && Bonds.decode(p.file).size() == 0);
                c.gone = true;
            }
        });
        try {
            host.run();
            check("end without the adapter", false);
        } catch (BluetoothException e) {
            check("adapter gone", e.getMessage().equals("the adapter is gone"));
        }
        check("controller: " + c.violation, c.violation == null);
    }

    /** Damaged packets must not stop the host */
    private void garbage() {
        final FakeController c = new FakeController(0);
        final FakeLeMouse m = new FakeLeMouse(c, MOUSE, false);
        final Platform p = new Platform();
        final byte[] skip = {0x05, 0x08, 0x0E, 0x0F, 0x13, 0x30}; // they would end the connection
        c.at(20000, new FakeController.Action() {
            private int rounds;

            @Override
            void run() {
                final byte[] r = p.random();
                final int code = r[0] & 0x3f;
                boolean ok = true;
                for (int i = 0; i < skip.length; i++) {
                    ok &= code != skip[i];
                }
                if (ok) {
                    c.raw(HciTransport.EVENT, new Packet().add8(code).add8(r[1] & 15).add(r, 2, r[1] & 15).toArray());
                }
                final int n = r[2] & 15;
                c.raw(HciTransport.ACL, new Packet().add16(m.handle | (r[3] & 0x30) << 8).add16(n).add8(r[4] & 15)
                    .add8(0).add8(r[5] & 7).add8(0).add(r, 8, n).toArray());
                rounds++;
                if (rounds < 3000) {
                    c.at(1, this);
                }
            }
        });
        c.at(60000, new FakeController.Action() {
            @Override
            void run() {
                p.x = 0;
            }
        });
        reportAt(c, 61000, m, STILL);
        reportAt(c, 61010, m, MOVE);
        session(c, p, true, 65000);
        check("alive after damaged packets, " + p.status, p.x == -5);
    }
}
