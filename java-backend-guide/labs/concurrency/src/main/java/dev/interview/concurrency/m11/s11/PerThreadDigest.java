package dev.interview.concurrency.m11.s11;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

// A per-thread instance of a stateful helper (M11 §11). A MessageDigest holds the hash being computed between update
// and digest, so two threads must not share one; creating one per call costs a provider lookup. withInitial gives
// each thread its own instance, created on that thread's first get. Every Java implementation must support SHA-256
// (MessageDigest Javadoc), so the lookup cannot fail on a conforming JDK.
public final class PerThreadDigest {

    private static final ThreadLocal<MessageDigest> SHA_256 = ThreadLocal.withInitial(PerThreadDigest::newSha256);

    private PerThreadDigest() {}

    public static MessageDigest current() {
        return SHA_256.get();
    }

    public static String sha256Hex(String text) {
        MessageDigest digest = SHA_256.get();
        digest.reset(); // the instance outlives this call, so start from a clean state every time
        return HexFormat.of().formatHex(digest.digest(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required on every Java platform", e);
        }
    }
}
