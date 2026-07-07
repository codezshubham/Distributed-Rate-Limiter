package com.systemdesign.ratelimiter.security;

import com.systemdesign.ratelimiter.config.SecurityProperties;
import com.systemdesign.ratelimiter.dto.AuthenticatedUser;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class JwtTokenService {

    private static final Base64.Encoder URL_ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder URL_DECODER = Base64.getUrlDecoder();

    private final SecurityProperties properties;
    private final ObjectMapper objectMapper;

    public JwtTokenService(SecurityProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    public AuthenticatedUser issueToken(String username, List<String> roles) {
        long expiresAt = Instant.now().plusSeconds(properties.getExpirationSeconds()).getEpochSecond();
        return new AuthenticatedUser(username, roles, expiresAt);
    }

    public String serialize(AuthenticatedUser user) {
        try {
            String header = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(Map.of(
                    "alg", "HS256",
                    "typ", "JWT"
            )));

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("sub", user.username());
            payload.put("roles", user.roles());
            payload.put("exp", user.expiresAtEpochSeconds());
            String body = URL_ENCODER.encodeToString(objectMapper.writeValueAsBytes(payload));

            String signature = sign(header + "." + body);
            return header + "." + body + "." + signature;
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to create JWT", exception);
        }
    }

    public AuthenticatedUser parse(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) {
                throw new IllegalArgumentException("Invalid token structure");
            }

            String content = parts[0] + "." + parts[1];
            String expectedSignature = sign(content);
            if (!expectedSignature.equals(parts[2])) {
                throw new IllegalArgumentException("Invalid token signature");
            }

            Map<?, ?> payload = objectMapper.readValue(URL_DECODER.decode(parts[1]), Map.class);
            long exp = Long.parseLong(String.valueOf(payload.get("exp")));
            if (exp <= Instant.now().getEpochSecond()) {
                throw new IllegalArgumentException("Token expired");
            }

            Object rawRoles = payload.get("roles");
            List<String> roles = rawRoles instanceof List<?> list
                    ? list.stream().map(String::valueOf).toList()
                    : List.of("USER");
            return new AuthenticatedUser(String.valueOf(payload.get("sub")), roles, exp);
        } catch (Exception exception) {
            throw new IllegalArgumentException("Invalid JWT token", exception);
        }
    }

    private String sign(String content) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(properties.getSecret().getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return URL_ENCODER.encodeToString(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
    }
}
