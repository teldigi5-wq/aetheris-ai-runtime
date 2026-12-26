package io.aetheris.orchestrator.security;

import io.jsonwebtoken.CompressionCodec;
import io.jsonwebtoken.Header;
import io.jsonwebtoken.JwtParserBuilder;
import io.jsonwebtoken.UnsupportedJwtException;

import java.util.regex.Pattern;

/**
 * Compensating control for CVE-2026-142242 / GHSA-j78m-9g88-c867: JJWT through
 * 0.13.0 decompresses token payloads without a limit and no fixed release exists.
 * The runtime only ever accepts compact, signed, uncompressed access tokens, so
 * every verifier refuses anything else before JJWT can decompress it. Mirrors
 * platform #510. Key, issuer, audience, clock and lifetime checks are unchanged.
 */
public final class JwtParserHardening {
    // Exactly three non-empty base64url parts: a signed compact JWS. Rejects
    // five-part JWE, unsecured (empty signature) tokens and anything malformed.
    private static final Pattern COMPACT_JWS =
        Pattern.compile("[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+");

    private JwtParserHardening() {
    }

    public static boolean isCompactJws(String token) {
        return token != null && COMPACT_JWS.matcher(token).matches();
    }

    /** Installs a resolver that never yields a codec: no token may opt in to decompression. */
    @SuppressWarnings("deprecation")
    public static JwtParserBuilder refuseCompression(JwtParserBuilder builder) {
        return builder.setCompressionCodecResolver(JwtParserHardening::rejectCompression);
    }

    @SuppressWarnings("deprecation")
    private static CompressionCodec rejectCompression(Header header) {
        if (header.containsKey("zip") || header.containsKey("calg")
                || header.getCompressionAlgorithm() != null) {
            throw new UnsupportedJwtException("JWT compression is not supported");
        }
        return null;
    }
}
