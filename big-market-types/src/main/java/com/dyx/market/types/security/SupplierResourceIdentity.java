package com.dyx.market.types.security;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/** One identity for equivalent root HTTPS endpoints and the same provider credential. */
public final class SupplierResourceIdentity {
    private SupplierResourceIdentity() { }

    public static String canonicalBaseUrl(String value) {
        URI uri = URI.create(value == null ? "" : value.trim());
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getPort() != -1 && uri.getPort() != 443
                || !(uri.getRawPath().isEmpty() || "/".equals(uri.getRawPath()))) {
            throw new IllegalArgumentException("Provider endpoint must be a root HTTPS URL");
        }
        return "https://" + uri.getHost().toLowerCase(Locale.ROOT);
    }

    public static String fingerprint(String baseUrl, String credential) {
        return legacyFingerprint(canonicalBaseUrl(baseUrl), credential);
    }

    /** Only used to adopt a pre-normalization registry row without changing its resource ID. */
    public static String legacyFingerprint(String baseUrl, String credential) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest((baseUrl + "\n" + credential).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Supplier identity algorithm unavailable", e);
        }
    }
}
