package org.jnode.driver.net.ath10k;

/**
 * The file wifi/wifi.txt on the USB stick, written by the user:
 *
 * <pre>
 * # comment
 * ssid=name of the network
 * password=its password
 * </pre>
 *
 * Neither of them must appear in the log.
 */
final class WiFiConfig {

    private byte[] ssid;
    private byte[] password;
    private String problem;

    WiFiConfig(byte[] ssid, byte[] password) {
        this.ssid = ssid;
        this.password = password;
        check();
    }

    WiFiConfig(byte[] file) {
        int start = file.length >= 3 && (file[0] & 0xFF) == 0xEF && (file[1] & 0xFF) == 0xBB
            && (file[2] & 0xFF) == 0xBF ? 3 : 0;
        while (start < file.length) {
            int end = start;
            while (end < file.length && file[end] != '\n' && file[end] != '\r') {
                end++;
            }
            readLine(file, start, end);
            start = end + 1;
        }
        check();
    }

    private void check() {
        if (ssid == null || ssid.length == 0) {
            problem = "no network is chosen";
        } else if (ssid.length > 32) {
            problem = "the name of the network is longer than 32 bytes";
        } else if (password == null || password.length == 0) {
            problem = "the password is missing";
        } else if (password.length < 8 || password.length > 64
            || password.length == 64 && parseHex(password) == null) {
            problem = "the password must have 8 to 63 characters";
        }
    }

    private void readLine(byte[] file, int start, int end) {
        while (start < end && (file[start] == ' ' || file[start] == '\t')) {
            start++;
        }
        if (start == end || file[start] == '#') {
            return;
        }
        final int ssidValue = getValue(file, start, end, "ssid");
        final int passwordValue = getValue(file, start, end, "password");
        if (ssidValue >= 0) {
            ssid = Le.copy(file, ssidValue, end - ssidValue);
        } else if (passwordValue >= 0) {
            password = Le.copy(file, passwordValue, end - passwordValue);
        }
    }

    /** @return where the value starts, -1 if the line has another name. Blanks belong to the value. */
    private static int getValue(byte[] file, int start, int end, String name) {
        final int length = name.length();
        if (end - start <= length) {
            return -1;
        }
        for (int i = 0; i < length; i++) {
            if ((file[start + i] | 0x20) != name.charAt(i)) {
                return -1;
            }
        }
        int position = start + length;
        while (position < end && file[position] == ' ') {
            position++;
        }
        return position < end && file[position] == '=' ? position + 1 : -1;
    }

    /** The file with this network; the other lines, such as comments, stay as they are. */
    byte[] toFile(byte[] old) {
        final byte[] all = new byte[old.length + ssid.length + password.length + 32];
        int length = 0;
        int start = 0;
        while (start < old.length) {
            int end = start;
            while (end < old.length && old[end] != '\n') {
                end++;
            }
            final WiFiConfig line = new WiFiConfig(Le.copy(old, start, end - start));
            if (line.ssid == null && line.password == null) {
                System.arraycopy(old, start, all, length, end - start);
                length += end - start;
                all[length++] = '\n';
            }
            start = end + 1;
        }
        length = append(all, length, "ssid=", ssid);
        length = append(all, length, "password=", password);
        return Le.copy(all, 0, length);
    }

    private static int append(byte[] all, int length, String name, byte[] value) {
        for (int i = 0; i < name.length(); i++) {
            all[length++] = (byte) name.charAt(i);
        }
        System.arraycopy(value, 0, all, length, value.length);
        length += value.length;
        all[length++] = '\r';
        all[length++] = '\n';
        return length;
    }

    /** What is wrong with the network or the password, null if both are good */
    String getProblem() {
        return problem;
    }

    /** Each character is one byte. This is for the user, not for the log. */
    String getName() {
        final StringBuffer s = new StringBuffer();
        for (int i = 0; i < ssid.length; i++) {
            s.append((char) (ssid[i] & 0xFF));
        }
        return s.toString();
    }

    byte[] getSsid() {
        return ssid;
    }

    /** The key that the password means. This takes a while. */
    byte[] createPmk(Platform platform) {
        return password.length == 64 ? parseHex(password) : WpaCrypto.derivePmk(password, ssid, platform);
    }

    private static byte[] parseHex(byte[] text) {
        final byte[] result = new byte[text.length / 2];
        for (int i = 0; i < 2 * result.length; i++) {
            final int c = text[i] | 0x20;
            final int digit = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : -1;
            if (digit < 0 || text[i] < '0') {
                return null;
            }
            result[i / 2] = (byte) (result[i / 2] << 4 | digit);
        }
        return result;
    }
}
