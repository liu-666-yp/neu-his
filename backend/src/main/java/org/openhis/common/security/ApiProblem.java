// Codex 辅助实现。仅传入固定的对外文案，不回显凭据、病历或底层异常。
package org.openhis.common.security;

public class ApiProblem extends RuntimeException {
    private final int status;
    private final String code;

    public ApiProblem(int status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    public int status() { return status; }
    public String code() { return code; }
}
