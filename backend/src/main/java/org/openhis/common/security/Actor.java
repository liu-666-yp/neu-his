// Codex 辅助实现。每次请求从服务端查询当前账号，不接受客户端声明的角色。
package org.openhis.common.security;

public record Actor(long id, String username, String displayName, String role, long departmentId) {}
