package org.mps.server.cucumber;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

import org.mps.server.model.JsonCodec;

/**
 * Ephemeral RSA-256 JWT issuer and local JWKS endpoint for real Spring Security verification in Cucumber ITs.
 */
public final class TestJwtIssuer implements AutoCloseable {
    private static final String KEY_ID = "cucumber-test-key";
    private static final Base64.Encoder B64_URL = Base64.getUrlEncoder().withoutPadding();

    private final KeyPair keyPair;
    private final HttpServer jwksServer;

    public TestJwtIssuer() throws Exception {
        final var gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        this.keyPair = gen.generateKeyPair();

        final var pub = (RSAPublicKey) keyPair.getPublic();
        final String jwksJson = JsonCodec.write(Map.of("keys", List.of(Map.of(
                "kty", "RSA",
                "use", "sig",
                "alg", "RS256",
                "kid", KEY_ID,
                "n", B64_URL.encodeToString(unsignedBytes(pub.getModulus())),
                "e", B64_URL.encodeToString(unsignedBytes(pub.getPublicExponent()))))));

        this.jwksServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        this.jwksServer.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        this.jwksServer.createContext("/jwks.json", exchange -> {
            final byte[] bytes = jwksJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        this.jwksServer.start();
    }

    public String jwksUri() {
        return "http://127.0.0.1:" + jwksServer.getAddress().getPort() + "/jwks.json";
    }

    public String mintToken(String subject, List<String> groups) {
        try {
            final long now = Instant.now().getEpochSecond();
            final String header = B64_URL.encodeToString(JsonCodec.write(Map.of(
                    "alg", "RS256",
                    "typ", "JWT",
                    "kid", KEY_ID)).getBytes(StandardCharsets.UTF_8));
            final String payload = B64_URL.encodeToString(JsonCodec.write(Map.of(
                    "sub", subject,
                    "groups", groups == null ? List.of() : groups,
                    "iat", now,
                    "exp", now + 3600)).getBytes(StandardCharsets.UTF_8));
            final String signingInput = header + "." + payload;
            final Signature signature = Signature.getInstance("SHA256withRSA");
            signature.initSign(keyPair.getPrivate());
            signature.update(signingInput.getBytes(StandardCharsets.UTF_8));
            return signingInput + "." + B64_URL.encodeToString(signature.sign());
        } catch (Exception failure) {
            throw new IllegalStateException("Failed to sign test JWT", failure);
        }
    }

    private static byte[] unsignedBytes(BigInteger value) {
        final byte[] raw = value.toByteArray();
        if (raw.length > 1 && raw[0] == 0) {
            final byte[] trimmed = new byte[raw.length - 1];
            System.arraycopy(raw, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return raw;
    }

    @Override
    public void close() throws IOException {
        jwksServer.stop(0);
    }
}
