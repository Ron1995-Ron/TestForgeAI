package com.testforge.backend.ingest;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;

/**
 * Deterministic piece identity (B-025, FR-005, C-33, data-model.md "PieceIdentity").
 *
 * <p>{@code id = uuidV8( SHA-256( normalizedKey || 0x1F || position || 0x1F || text ) )}. The first 16
 * bytes of the digest are used, and the version and variant bits are set as in RFC 9562 (version 8,
 * custom). Re-ingesting the same input gives the same ID, so the store upserts instead of duplicating.
 */
public final class PieceIdentity {

    private static final byte SEPARATOR = 0x1F;

    private PieceIdentity() {}

    /** Lower-cased and trimmed source key (data-model.md: SourceDocument.sourceKey). */
    public static String normalizeSourceKey(String sourceName) {
        return sourceName.trim().toLowerCase(Locale.ROOT);
    }

    public static UUID pieceId(String normalizedSourceKey, int position, String text) {
        MessageDigest digest = sha256();
        digest.update(normalizedSourceKey.getBytes(StandardCharsets.UTF_8));
        digest.update(SEPARATOR);
        digest.update(Integer.toString(position).getBytes(StandardCharsets.UTF_8));
        digest.update(SEPARATOR);
        digest.update(text.getBytes(StandardCharsets.UTF_8));
        byte[] bytes = Arrays.copyOf(digest.digest(), 16);
        bytes[6] = (byte) ((bytes[6] & 0x0f) | 0x80); // version 8
        bytes[8] = (byte) ((bytes[8] & 0x3f) | 0x80); // RFC 9562 variant
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        return new UUID(buffer.getLong(), buffer.getLong());
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required by the JVM specification", e);
        }
    }
}
