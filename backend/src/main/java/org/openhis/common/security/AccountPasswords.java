// Codex 辅助实现。仅读取教学账号对应的显式配置，运行时保留 BCrypt 校验值。
package org.openhis.common.security;

import org.springframework.core.env.Environment;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
class AccountPasswords {
    private static final Set<String> USERS = Set.of("window", "doctor1", "doctor2", "check", "lab",
            "pharmacy", "disposal", "admin", "patient", "preview");
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();
    private final Map<String, String> hashes = new HashMap<>();
    private final String fallback = bcrypt.encode(UUID.randomUUID().toString());
    private final boolean localDemo;

    AccountPasswords(Environment environment) {
        boolean configured = false;
        for (String username : USERS) {
            String secret = environment.getProperty("HIS_PASSWORD_" + username.toUpperCase(Locale.ROOT));
            if (secret == null) continue;
            configured = true;
            if (supported(secret)) hashes.put(username, bcrypt.encode(secret));
        }
        String demoSecret = environment.getProperty("HIS_DEMO_PASSWORD");
        localDemo = !configured && "true".equals(environment.getProperty("HIS_DEMO_ENABLED"))
                && supported(demoSecret);
        if (localDemo) {
            String hash = bcrypt.encode(demoSecret);
            USERS.forEach(name -> hashes.put(name, hash));
        }
    }

    boolean allowedFrom(String address) {
        return !localDemo || "127.0.0.1".equals(address) || "::1".equals(address)
                || "0:0:0:0:0:0:0:1".equals(address);
    }

    static boolean supported(String secret) {
        return secret != null && !secret.isBlank() && secret.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    boolean enabled() {
        return !hashes.isEmpty();
    }

    boolean matches(String username, String secret) {
        // 未知账号走同等成本的校验，随后统一返回凭据错误。
        return bcrypt.matches(secret, hashes.getOrDefault(username, fallback)) && hashes.containsKey(username);
    }
}
