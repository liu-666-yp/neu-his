// Codex 辅助实现。只签发当前演示进程使用的短期 JWT，重启后旧令牌自然失效。
package org.openhis.common.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;

@Service
class Tokens {
    private static final String ISSUER = "openhis-demo";
    private static final String AUDIENCE = "openhis-api";
    static final long LIFETIME = 1800;
    private final NimbusJwtDecoder decoder;
    private final NimbusJwtEncoder encoder;
    private final AccountMapper accounts;

    Tokens(AccountMapper accounts) {
        this.accounts = accounts;
        byte[] keyMaterial = new byte[32];
        new SecureRandom().nextBytes(keyMaterial);
        var key = new SecretKeySpec(keyMaterial, "HmacSHA256");
        encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(Duration.ZERO), new JwtIssuerValidator(ISSUER)));
    }

    String issue(Actor actor, Instant now) {
        var claims = JwtClaimsSet.builder()
                .issuer(ISSUER).audience(List.of(AUDIENCE)).id(UUID.randomUUID().toString())
                .subject(Long.toString(actor.id())).issuedAt(now).expiresAt(now.plusSeconds(LIFETIME))
                .claim("role", actor.role()).claim("department", actor.departmentId())
                .build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        return encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
    }

    Actor verify(String token) {
        if (token.isBlank() || token.length() > 2048) return null;
        try {
            Jwt jwt = decoder.decode(token);
            if (jwt.getExpiresAt() == null || !jwt.getExpiresAt().isAfter(Instant.now())
                    || jwt.getAudience() == null || !jwt.getAudience().contains(AUDIENCE)) return null;
            Actor actor = accounts.byId(Long.parseLong(jwt.getSubject()));
            Number department = jwt.getClaim("department");
            if (actor == null || !actor.role().equals(jwt.getClaimAsString("role"))
                    || department == null || actor.departmentId() != department.longValue()) return null;
            return actor;
        } catch (JwtException | IllegalArgumentException invalid) {
            return null;
        }
    }
}
