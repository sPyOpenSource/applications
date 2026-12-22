package jx.certbot;

import java.util.StringTokenizer;
import java.util.Vector;

import jx.fs.FS;
import jx.fs.InodeImpl;
import jx.fs.Node;
import jx.net.tls.Bytes;
import jx.zero.Debug;
import jx.zero.InitialNaming;
import jx.zero.Memory;
import jx.zero.MemoryManager;

/**
 * The files of the certificate, in the directory "certbot" of the USB stick. The web server does
 * not show this directory to anybody.
 */
public final class CertStore {

    /** A short name, so that FAT has no second name for it that starts with "CERTBO~1" */
    public static final String DIRECTORY = "certbot";

    /** Written by the user, see Config */
    static final String CONFIG = "config.txt";
    static final String PRIVATE_KEY = "privkey.pem";
    /** The certificate and those of its issuers */
    static final String CHAIN = "fullchain.pem";
    /** The key of the account at the certificate authority */
    static final String ACCOUNT_KEY = "account.pem";
    static final String SEED = "seed.bin";

    private static final int MODE = InodeImpl.S_IWUSR | InodeImpl.S_IRUSR;
    private static final int MAX_SIZE = 65536;

    private final FS fs;
    private final Memory buffer;

    CertStore(FS fs) {
        this.fs = fs;
        this.buffer = ((MemoryManager) InitialNaming.getInitialNaming().lookup("MemoryManager")).alloc(4096);
    }

    /** @return null if there is no such file */
    byte[] read(String name) {
        try {
            final Node directory = fs.getCwdNode().getNode(DIRECTORY);
            final Node file = directory == null ? null : directory.getNode(name);
            if (file == null || file.getLength() > MAX_SIZE) {
                return null;
            }
            final byte[] data = new byte[file.getLength()];
            int position = 0;
            while (position < data.length) {
                final int n = file.read(buffer, position, Math.min(4096, data.length - position));
                if (n <= 0) {
                    return null;
                }
                buffer.copyToByteArray(data, position, 0, n);
                position += n;
            }
            return data;
        } catch (Throwable t) { // an Error if the stick is gone
            return null;
        }
    }

    String readText(String name) {
        final byte[] data = read(name);
        return data == null ? null : text(data);
    }

    static String text(byte[] data) {
        final StringBuffer s = new StringBuffer();
        for (int i = 0; i < data.length; i++) {
            s.append((char) (data[i] & 0xff));
        }
        return s.toString();
    }

    static byte[] bytes(String s) {
        return new Bytes(s.length() + 1).addAscii(s).toArray();
    }

    /** Writes a file and reads it again. @return is it there? */
    boolean write(String name, byte[] data) {
        try {
            final Node root = fs.getCwdNode();
            Node directory = root.getNode(DIRECTORY);
            if (directory == null) {
                directory = root.mkdir(DIRECTORY, MODE);
            }
            final Node file = directory.create(name, MODE);
            for (int position = 0; position < data.length; position += 4096) {
                final int n = Math.min(4096, data.length - position);
                buffer.copyFromByteArray(data, position, 0, n);
                if (file.write(buffer, position, n) != n) {
                    return false;
                }
            }
        } catch (Throwable t) { // an Error if the stick is gone
            Debug.out.println("Certbot: can not write " + DIRECTORY + "/" + name + ": " + t);
            return false;
        }
        final byte[] now = read(name);
        return now != null && now.length == data.length && Bytes.equal(now, 0, data, 0, data.length);
    }

    /**
     * What the user wants, from the file certbot/config.txt:
     * <pre>
     * domains = example.org, www.example.org
     * email = somebody@example.org
     * agree-tos = yes
     * </pre>
     * agree-tos stands for the user's consent to the terms of the certificate authority. Optional:
     * "staging = yes" for certificates of the test system of Let's Encrypt, which browsers do not
     * trust, and "server = https://..." for the directory of another authority.
     */
    static final class Config {

        static final String LETS_ENCRYPT = "https://acme-v02.api.letsencrypt.org/directory";
        static final String STAGING = "https://acme-staging-v02.api.letsencrypt.org/directory";

        String[] domains = new String[0];
        String email;
        boolean agreed;
        String server = LETS_ENCRYPT;
        /** What is wrong with the file, or null */
        String error;
    }

    /** @return without domains if there is no file */
    Config readConfig() {
        final Config c = new Config();
        final String text = readText(CONFIG);
        final Vector domains = new Vector();
        boolean staging = false;
        String server = null;
        final StringTokenizer lines = new StringTokenizer(text == null ? "" : text, "\r\n");
        while (lines.hasMoreTokens()) {
            final String line = lines.nextToken().trim();
            final int equals = line.indexOf('=');
            if (line.length() == 0 || line.charAt(0) == '#') {
                continue;
            }
            if (equals < 0) {
                c.error = "no '=' in the line \"" + line + "\"";
                continue;
            }
            final String name = line.substring(0, equals).trim().toLowerCase();
            final String value = line.substring(equals + 1).trim();
            if (name.equals("domains") || name.equals("domain")) {
                final StringTokenizer list = new StringTokenizer(value.toLowerCase(), ", \t;");
                while (list.hasMoreTokens()) {
                    final String domain = list.nextToken();
                    if (!isDomain(domain)) {
                        c.error = "\"" + domain + "\" is not a domain name that can be checked over HTTP";
                    } else if (!domains.contains(domain)) {
                        domains.addElement(domain);
                    }
                }
            } else if (name.equals("email")) {
                c.email = value.length() == 0 ? null : value;
            } else if (name.equals("agree-tos")) {
                c.agreed = value.toLowerCase().equals("yes");
            } else if (name.equals("staging")) {
                staging = value.toLowerCase().equals("yes");
            } else if (name.equals("server")) {
                server = value;
            } else {
                c.error = "unknown setting \"" + name + "\"";
            }
        }
        c.server = server != null ? server : staging ? Config.STAGING : Config.LETS_ENCRYPT;
        c.domains = new String[domains.size()];
        for (int i = 0; i < c.domains.length; i++) {
            c.domains[i] = (String) domains.elementAt(i);
        }
        return c;
    }

    /** Letters, digits and "-", with at least one dot, and not an address */
    private static boolean isDomain(String s) {
        boolean dot = false;
        boolean letter = false;
        char last = '.';
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == '.') {
                if (last == '.' || last == '-') {
                    return false;
                }
                dot = true;
            } else if (c >= 'a' && c <= 'z') {
                letter = true;
            } else if (c == '-') {
                if (last == '.') {
                    return false;
                }
            } else if (c < '0' || c > '9') {
                return false;
            }
            last = c;
        }
        return dot && letter && last != '.' && last != '-' && s.length() < 254;
    }
}
