package jx.certbot;

import java.io.IOException;
import java.util.Hashtable;
import java.util.Vector;

import jx.net.tls.Base64;
import jx.net.tls.Bytes;
import jx.net.tls.Certificates;
import jx.net.tls.P256;
import jx.net.tls.Sha256;

/**
 * Gets certificates from an authority that speaks ACME (RFC 8555), such as Let's Encrypt, with the
 * check over HTTP on port 80 (http-01).
 *
 * The certificate of the authority's own server is not checked, as TlsClient can not do that. All
 * requests are signed for one address and one nonce, and the certificate that comes back must have
 * our key, so somebody in between can prevent a certificate but not get one.
 */
final class AcmeClient {

    /** Waits without using the processor */
    interface Waiter {
        void waitSeconds(int seconds);
    }

    private static final String JOSE = "application/jose+json";
    private static final int POLL_SECONDS = 3;
    private static final int MAX_POLLS = 40;
    private static final int NONCE_TRIES = 3;

    private final byte[] accountKey;
    private final String jwk;
    private final Waiter waiter;
    private final Hashtable directory;
    private String nonce;
    /** The address of the account, null before register() */
    private String account;

    AcmeClient(String directoryUrl, byte[] accountKey, Waiter waiter) throws IOException {
        this.accountKey = accountKey;
        this.waiter = waiter;
        final byte[] key = P256.publicKey(accountKey);
        // The names in this order and no spaces: the thumbprint is made of it (RFC 7638)
        jwk = "{\"crv\":\"P-256\",\"kty\":\"EC\",\"x\":\"" + Base64.encodeUrl(Bytes.copy(key, 1, 32))
            + "\",\"y\":\"" + Base64.encodeUrl(Bytes.copy(key, 33, 32)) + "\"}";
        final HttpsRequest answer = HttpsRequest.send("GET", directoryUrl, null, null);
        if (answer.status != 200) {
            throw problem("directory", answer);
        }
        directory = Json.parse(answer.body);
    }

    /** The address of the terms of the authority, or null */
    String terms() {
        final Object meta = directory.get("meta");
        return meta instanceof Hashtable ? Json.string((Hashtable) meta, "termsOfService") : null;
    }

    private static String need(Hashtable object, String name) throws IOException {
        final String value = Json.string(object, name);
        if (value == null) {
            throw new IOException("the authority's answer has no \"" + name + "\"");
        }
        return value;
    }

    private static IOException problem(String what, HttpsRequest answer) {
        String detail = null;
        try {
            detail = Json.string(Json.parse(answer.body), "detail");
        } catch (IOException e) {
            // not a problem document
        }
        return new IOException(what + ": the authority answers " + answer.status
            + (detail == null ? "" : ", " + detail));
    }

    /** A signed POST request (RFC 8555, 6.2) */
    private HttpsRequest post(String what, String url, String payload) throws IOException {
        for (int i = 1;; i++) {
            if (nonce == null) {
                nonce = HttpsRequest.send("HEAD", need(directory, "newNonce"), null, null)
                    .headerValue("replay-nonce");
                if (nonce == null) {
                    throw new IOException("the authority gives no nonce");
                }
            }
            final String header = Base64.encodeUrl(CertStore.bytes("{\"alg\":\"ES256\","
                + (account == null ? "\"jwk\":" + jwk : "\"kid\":" + Json.quote(account))
                + ",\"nonce\":" + Json.quote(nonce) + ",\"url\":" + Json.quote(url) + "}"));
            final String content = Base64.encodeUrl(CertStore.bytes(payload));
            final byte[] signature = P256.sign(accountKey,
                Sha256.hash(CertStore.bytes(header + "." + content)));
            nonce = null; // for one request only
            final HttpsRequest answer = HttpsRequest.send("POST", url, JOSE,
                "{\"protected\":\"" + header + "\",\"payload\":\"" + content + "\",\"signature\":\""
                + Base64.encodeUrl(signature) + "\"}");
            nonce = answer.headerValue("replay-nonce");
            if (answer.status >= 200 && answer.status < 300) {
                return answer;
            }
            if (i == NONCE_TRIES || answer.body.indexOf("urn:ietf:params:acme:error:badNonce") < 0) {
                throw problem(what, answer);
            }
        }
    }

    /** Creates the account, or finds the one that this key has. The user agrees to the terms. */
    void register(String email) throws IOException {
        final HttpsRequest answer = post("account", need(directory, "newAccount"),
            "{\"termsOfServiceAgreed\":true"
            + (email == null ? "" : ",\"contact\":[" + Json.quote("mailto:" + email) + "]") + "}");
        account = answer.headerValue("location");
        if (account == null) {
            throw new IOException("the authority gives no address for the account");
        }
    }

    /** @return the certificate and those of its issuers, as PEM text */
    String order(String[] domains, byte[] key) throws IOException {
        final StringBuffer names = new StringBuffer();
        for (int i = 0; i < domains.length; i++) {
            names.append(i == 0 ? "" : ",").append("{\"type\":\"dns\",\"value\":")
                .append(Json.quote(domains[i])).append('}');
        }
        HttpsRequest answer = post("order", need(directory, "newOrder"), "{\"identifiers\":[" + names + "]}");
        final String orderUrl = answer.headerValue("location");
        if (orderUrl == null) {
            throw new IOException("the authority gives no address for the order");
        }
        Hashtable order = Json.parse(answer.body);
        final Vector authorizations = Json.array(order, "authorizations");
        for (int i = 0; i < authorizations.size(); i++) {
            authorize((String) authorizations.elementAt(i));
        }
        if (authorizations.size() > 0) {
            order = poll("order", orderUrl, "pending");
        }
        if ("ready".equals(Json.string(order, "status"))) {
            answer = post("finalize", need(order, "finalize"),
                "{\"csr\":\"" + Base64.encodeUrl(Certificates.request(domains, key)) + "\"}");
            order = Json.parse(answer.body);
        }
        if (!"valid".equals(Json.string(order, "status"))) {
            order = poll("order", orderUrl, "processing");
        }
        if (!"valid".equals(Json.string(order, "status"))) {
            throw new IOException("the order is " + Json.string(order, "status") + reason(order));
        }
        return post("certificate", need(order, "certificate"), "").body;
    }

    /** Asks for an object until its status is another one than this */
    private Hashtable poll(String what, String url, String status) throws IOException {
        for (int i = 0;; i++) {
            final Hashtable object = Json.parse(post(what, url, "").body);
            if (!status.equals(Json.string(object, "status"))) {
                return object;
            }
            if (i == MAX_POLLS) {
                throw new IOException(what + ": still " + status + " after "
                    + MAX_POLLS * POLL_SECONDS + " seconds");
            }
            waiter.waitSeconds(POLL_SECONDS);
        }
    }

    private static String reason(Hashtable object) {
        final Object error = object.get("error");
        final String detail = error instanceof Hashtable ? Json.string((Hashtable) error, "detail") : null;
        return detail == null ? "" : ": " + detail;
    }

    /** Proves that one name is ours, unless the authority still knows that from the last time */
    private void authorize(String url) throws IOException {
        Hashtable authorization = Json.parse(post("authorization", url, "").body);
        if (!"pending".equals(Json.string(authorization, "status"))) {
            checkValid(authorization);
            return;
        }
        final Hashtable challenge = httpChallenge(authorization);
        if (challenge == null) {
            throw new IOException("the authority offers no check over HTTP (http-01)");
        }
        final String token = need(challenge, "token");
        for (int i = 0; i < token.length(); i++) {
            final char c = token.charAt(i);
            if (!(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '-' || c == '_')) {
                throw new IOException("the authority's token is not base64url");
            }
        }
        Challenges.put(token, token + "." + Base64.encodeUrl(Sha256.hash(CertStore.bytes(jwk))));
        try {
            post("challenge", need(challenge, "url"), "{}");
            authorization = poll("authorization", url, "pending");
        } finally {
            Challenges.remove(token);
        }
        checkValid(authorization);
    }

    private static Hashtable httpChallenge(Hashtable authorization) {
        final Vector challenges = Json.array(authorization, "challenges");
        for (int i = 0; i < challenges.size(); i++) {
            final Hashtable challenge = (Hashtable) challenges.elementAt(i);
            if ("http-01".equals(Json.string(challenge, "type"))) {
                return challenge;
            }
        }
        return null;
    }

    private static void checkValid(Hashtable authorization) throws IOException {
        final String status = Json.string(authorization, "status");
        if (!"valid".equals(status)) {
            final Object identifier = authorization.get("identifier");
            final Hashtable challenge = httpChallenge(authorization);
            throw new IOException("the check of "
                + (identifier instanceof Hashtable ? Json.string((Hashtable) identifier, "value") : "a name")
                + " failed (" + status + ")" + (challenge == null ? "" : reason(challenge)));
        }
    }
}
