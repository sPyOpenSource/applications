package jx.certbot;

import java.util.Hashtable;

/**
 * The answers to the questions with which a certificate authority checks that this server has the
 * name it wants a certificate for (ACME "http-01", RFC 8555, 8.3). The web server gives them.
 */
public final class Challenges {

    /** Without the slash at the start */
    public static final String PATH = ".well-known/acme-challenge/";

    private static final Hashtable ANSWERS = new Hashtable();

    private Challenges() {
    }

    static void put(String token, String answer) {
        ANSWERS.put(token, answer);
    }

    static void remove(String token) {
        ANSWERS.remove(token);
    }

    /** @return null if there is no such token */
    public static String answer(String token) {
        return (String) ANSWERS.get(token);
    }
}
