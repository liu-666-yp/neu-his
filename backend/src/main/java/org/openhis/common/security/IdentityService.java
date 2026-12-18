// Codex 辅助实现。认证与患者脱敏仅供虚构账号联调。
package org.openhis.common.security;

import org.springframework.stereotype.Service;

import java.time.Instant;

@Service
class IdentityService {
    private final Tokens tokens;
    private final AccountMapper accounts;
    private final LoginGuard guard = new LoginGuard();
    private final AccountPasswords passwords;

    IdentityService(Tokens tokens, AccountMapper accounts, AccountPasswords passwords) {
        this.tokens = tokens;
        this.accounts = accounts;
        this.passwords = passwords;
    }

    record Login(String token, Actor user, long expiresIn) {
        @Override public String toString() { return "Login[redacted]"; }
    }
    record PatientView(long id, String chartNo, String patientName, String identityNo, String phone) {}

    Login login(String username, String password, String address) {
        if (!passwords.allowedFrom(address)) throw new ApiProblem(403, "LOCAL_ONLY", "演示账号仅限本机");
        if (!passwords.enabled()) throw new ApiProblem(503, "LOGIN_DISABLED", "未启用教学登录");
        if (username == null || !username.matches("[a-z0-9]{1,32}") || !AccountPasswords.supported(password)) {
            throw new ApiProblem(400, "BAD_INPUT", "登录参数无效");
        }
        guard.reserve(username, address, Instant.now());
        Actor actor = accounts.byName(username);
        // 无论账号是否存在，执行同一成本的校验并返回相同的登录失败提示。
        if (!passwords.matches(username, password) || actor == null || !username.equals(actor.username())) {
            throw new ApiProblem(401, "INVALID_LOGIN", "账号或密码错误");
        }
        guard.success(username, address);
        return new Login(tokens.issue(actor, Instant.now()), actor, Tokens.LIFETIME);
    }

    PatientView patient(Actor actor, long id) {
        AccountMapper.PatientRow row = accounts.patient(id, actor.id(), actor.role());
        if (row == null) throw new ApiProblem(404, "PATIENT_NOT_FOUND", "未找到有权访问的患者");
        String name = row.name();
        String masked = name == null || name.isBlank() ? "***" : name.substring(0, name.offsetByCodePoints(0, 1)) + "**";
        return new PatientView(id, row.chartNo(), masked, mask(row.identityNo(), 4), mask(row.phone(), 4));
    }

    private static String mask(String value, int visible) {
        return value == null || value.length() <= visible ? "****" : "****" + value.substring(value.length() - visible);
    }
}
