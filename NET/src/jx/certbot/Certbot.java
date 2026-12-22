package jx.certbot;

import java.io.IOException;
import java.util.Vector;

import jx.fs.FS;
import jx.net.NetInit;
import jx.timer.AlarmClock;
import jx.net.tls.Bytes;
import jx.net.tls.Certificates;
import jx.net.tls.Entropy;
import jx.net.tls.P256;
import jx.net.tls.Pem;
import jx.net.tls.TlsIdentity;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Naming;

/**
 * Takes care of the certificate of the HTTPS server, as certbot does on other systems.
 *
 * Without a certificate it makes one that is signed with its own key; browsers warn about that. If
 * the file certbot/config.txt on the USB stick names domains (see {@link CertStore.Config}), it
 * gets a certificate for them from Let's Encrypt and renews it in time.
 */
public final class Certbot implements AcmeClient.Waiter {

    private static final int DAY = 86400;
    /** 397 days is the longest time that browsers accept */
    private static final int SELF_SIGNED_DAYS = 397;
    /** 2026-01-01 and 2037-12-31, for a computer that does not know the time */
    private static final int EARLY = 1767225600;
    private static final int LATE = 2145830400;
    private static final int WAIT_FOR_TIME = 20;
    private static final int CHECK_SECONDS = 12 * 3600;
    private static final int FIRST_RETRY_SECONDS = 3600;
    private static final int KEY_SAMPLES = 2048;

    private final CertStore store;
    private final NetInit net;
    private AlarmClock alarm;

    private byte[] privateKey;
    /** The first certificate of the chain */
    private Certificates.Info certificate;
    private volatile TlsIdentity identity;

    public Certbot(FS fs) {
        final Naming naming = InitialNaming.getInitialNaming();
        store = new CertStore(fs);
        net = (NetInit) naming.lookup("NET");
        alarm = (AlarmClock) naming.lookup(AlarmClock.CERTBOT_NAME);
    }

    /** What the server shows to its clients; another one after a renewal */
    public TlsIdentity identity() {
        return identity;
    }

    private static void print(String message) {
        Debug.out.println("Certbot: " + message);
    }

    @Override
    public void waitSeconds(int seconds) {
        if (alarm == null) {
            alarm = (AlarmClock) InitialNaming.getInitialNaming().lookup(AlarmClock.CERTBOT_NAME);
        }
        if (alarm == null) {
            throw new Error("Certbot: no alarm clock");
        }
        for (int left = seconds; left > 0; left -= 60) {
            alarm.sleep(Math.min(left, 60) * 1000);
        }
    }

    // ---------------------------------------------------------------- start

    /** Reads or makes the key and the certificate: then identity() has a value */
    public void prepare() {
        final byte[] seed = store.read(CertStore.SEED);
        if (seed != null) {
            Entropy.add(seed);
        }
        final byte[] time = new byte[4];
        Bytes.put32(time, 0, net.currentTimeSeconds());
        Entropy.add(time);
        print(Entropy.addHardware() ? "using the processor's random number generator"
            : "this processor has no random number generator, using the timing of the threads");
        Entropy.stir(KEY_SAMPLES);

        final String keyText = store.readText(CertStore.PRIVATE_KEY);
        privateKey = keyText == null ? null : Certificates.privateKeyFromPem(keyText);
        if (keyText != null && privateKey == null) {
            print(CertStore.PRIVATE_KEY + " is not a P-256 key (only those work here), it is not used");
        }
        if (privateKey != null && useChain(store.readText(CertStore.CHAIN))) {
            print("certificate for " + names(certificate) + ", valid until "
                + Certificates.dateString(certificate.notAfter)
                + (certificate.selfSigned ? ", signed by itself" : ""));
        } else {
            // A file with a key of the user is left alone
            final boolean save = keyText == null || privateKey != null;
            if (privateKey == null) {
                privateKey = newKey();
                if (save && !store.write(CertStore.PRIVATE_KEY,
                        CertStore.bytes(Certificates.privateKeyPem(privateKey)))) {
                    print("can not write to the USB stick, the certificate is for this boot only");
                }
            }
            selfSign(save);
        }
        // Also if the same state of the random source ever came again, the next boot differs
        store.write(CertStore.SEED, Entropy.next());
    }

    private static byte[] newKey() {
        byte[] key = null;
        while (key == null) {
            Entropy.stir(KEY_SAMPLES);
            key = P256.privateKey(Entropy.next());
        }
        return key;
    }

    /** Uses the certificates in this text if they are for our key */
    private boolean useChain(String pem) {
        if (pem == null) {
            return false;
        }
        final Vector blocks = Pem.decode(pem, "CERTIFICATE");
        if (blocks.size() == 0) {
            return false;
        }
        final Certificates.Info info = Certificates.parse((byte[]) blocks.elementAt(0));
        final byte[] publicKey = P256.publicKey(privateKey);
        if (info == null || info.publicKey == null || info.publicKey.length != publicKey.length
                || !Bytes.equal(info.publicKey, 0, publicKey, 0, publicKey.length)) {
            return false;
        }
        final byte[][] chain = new byte[blocks.size()][];
        for (int i = 0; i < chain.length; i++) {
            chain[i] = (byte[]) blocks.elementAt(i);
        }
        identity = new TlsIdentity(chain, privateKey);
        certificate = info;
        return true;
    }

    private void selfSign(boolean save) {
        for (int i = 0; i < WAIT_FOR_TIME && net.currentTimeSeconds() == 0; i++) {
            waitSeconds(1);
        }
        final int now = net.currentTimeSeconds();
        final String[] domains = store.readConfig().domains;
        final String[] all = new String[domains.length + 2];
        System.arraycopy(domains, 0, all, 0, domains.length);
        all[domains.length] = "localhost";
        all[domains.length + 1] = net.getLocalAddress().toString();
        final byte[] serial = Bytes.copy(Entropy.next(), 0, 16);
        serial[0] = (byte) ((serial[0] & 0x3f) | 0x40);
        final String pem = Pem.encode("CERTIFICATE", Certificates.selfSigned(all, privateKey, serial,
            now == 0 ? EARLY : now - DAY, now == 0 ? LATE : now + SELF_SIGNED_DAYS * DAY));
        useChain(pem);
        if (save) {
            store.write(CertStore.CHAIN, CertStore.bytes(pem));
        }
        print("made a certificate that is signed by itself, browsers will warn about it");
    }

    private static String names(Certificates.Info info) {
        final StringBuffer s = new StringBuffer();
        for (int i = 0; i < info.names.length; i++) {
            s.append(i == 0 ? "" : ", ").append(info.names[i]);
        }
        return s.toString();
    }

    // ---------------------------------------------------------------- renewal

    /** Never returns */
    public void run() {
        int retry = FIRST_RETRY_SECONDS;
        String told = "";
        while (true) {
            int wait = CHECK_SECONDS;
            try {
                final CertStore.Config config = store.readConfig();
                final int now = net.currentTimeSeconds();
                String message = "";
                if (config.error != null) {
                    message = "error in " + CertStore.CONFIG + ": " + config.error;
                } else if (now == 0) {
                    wait = 60; // no time server has answered yet
                } else if (config.domains.length == 0) {
                    if (certificate.selfSigned && now > certificate.notAfter - 30 * DAY) {
                        selfSign(true);
                    }
                } else if (isDue(config, now)) {
                    if (config.agreed) {
                        renew(config);
                        retry = FIRST_RETRY_SECONDS;
                    } else {
                        message = "to get a certificate, read the terms at "
                            + new AcmeClient(config.server, privateKey, this).terms()
                            + " and write \"agree-tos = yes\" in " + CertStore.DIRECTORY + "/" + CertStore.CONFIG;
                    }
                }
                if (message.length() > 0 && !message.equals(told)) {
                    print(message);
                }
                told = message;
            } catch (Throwable t) {
                // Not too often: the authorities allow a few failures per hour only
                wait = retry;
                retry = Math.min(2 * retry, CHECK_SECONDS);
                print("no new certificate: " + t.getMessage() + "; next try in " + wait / 60 + " minutes");
            }
            waitSeconds(wait);
        }
    }

    /** Signed by itself, for other names, or in the last third of its time */
    private boolean isDue(CertStore.Config config, int now) {
        if (certificate.selfSigned || !covers(certificate, config.domains)) {
            return true;
        }
        return certificate.notAfter - now < (certificate.notAfter - certificate.notBefore) / 3;
    }

    private static boolean covers(Certificates.Info info, String[] domains) {
        for (int i = 0; i < domains.length; i++) {
            boolean found = false;
            for (int j = 0; j < info.names.length; j++) {
                found |= info.names[j].equals(domains[i]);
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    private void renew(CertStore.Config config) throws IOException {
        final String text = store.readText(CertStore.ACCOUNT_KEY);
        byte[] accountKey = text == null ? null : Certificates.privateKeyFromPem(text);
        if (accountKey == null) {
            accountKey = newKey();
            // Without a place for the files each boot would ask for another certificate
            if (!store.write(CertStore.ACCOUNT_KEY, CertStore.bytes(Certificates.privateKeyPem(accountKey)))) {
                throw new IOException("can not write to the USB stick");
            }
        }
        final String saved = store.readText(CertStore.PRIVATE_KEY);
        final byte[] savedKey = saved == null ? null : Certificates.privateKeyFromPem(saved);
        if (savedKey == null || !Bytes.equal(savedKey, 0, privateKey, 0, 32)) {
            throw new IOException(CertStore.PRIVATE_KEY + " on the USB stick is not the key in use");
        }
        print("asking " + config.server + " for a certificate");
        final AcmeClient acme = new AcmeClient(config.server, accountKey, this);
        acme.register(config.email);
        final String pem = acme.order(config.domains, privateKey);
        final Vector blocks = Pem.decode(pem, "CERTIFICATE");
        final Certificates.Info info = blocks.size() == 0 ? null
            : Certificates.parse((byte[]) blocks.elementAt(0));
        if (info == null || !covers(info, config.domains) || !useChain(pem)) {
            throw new IOException("the authority sent something else than our certificate");
        }
        if (!store.write(CertStore.CHAIN, CertStore.bytes(pem))) {
            print("could not save the certificate on the USB stick");
        }
        print("new certificate for " + names(info) + ", valid until " + Certificates.dateString(info.notAfter));
    }
}
