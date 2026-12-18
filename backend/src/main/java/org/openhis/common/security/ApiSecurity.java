// Codex 辅助实现。只从 Authorization 头认证，不使用表单、Cookie 或 HTTP 会话。
package org.openhis.common.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

@Configuration(proxyBeanMethods = false)
class ApiSecurity {
    @Bean
    SecurityFilterChain apiSecurityChain(HttpSecurity http, Tokens tokens, AccountPasswords passwords, ObjectMapper json) throws Exception {
        return http
                .csrf(csrf -> csrf.ignoringRequestMatchers("/api/v1/**"))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(cache -> cache.disable())
                .addFilterBefore(new BearerFilter(tokens, passwords, json), AnonymousAuthenticationFilter.class)
                .exceptionHandling(access -> access
                        .authenticationEntryPoint((req, res, ex) ->
                                ApiErrors.write(res, json, 403, "FORBIDDEN", "无权访问此资源"))
                        .accessDeniedHandler((req, res, ex) ->
                                ApiErrors.write(res, json, 403, "FORBIDDEN", "无权访问此资源")))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers(HttpMethod.GET, "/api/v1/departments", "/actuator/health").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/auth/login").permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/v1/auth/me").authenticated()
                        .requestMatchers(HttpMethod.GET, "/api/v1/patients/{id}")
                            .hasAnyRole("REGISTRATION", "DOCTOR", "PATIENT")
                        .requestMatchers("/api/v1/clinic/**")
                            .hasAnyRole("REGISTRATION", "DOCTOR", "CHECK", "LAB", "PHARMACY", "DISPOSAL")
                        .requestMatchers("/api/v1/ai/**").hasRole("DOCTOR")
                        .anyRequest().denyAll())
                .build();
    }

    private static final class BearerFilter extends OncePerRequestFilter {
        private final Tokens tokens;
        private final AccountPasswords passwords;
        private final ObjectMapper json;

        BearerFilter(Tokens tokens, AccountPasswords passwords, ObjectMapper json) {
            this.tokens = tokens;
            this.passwords = passwords;
            this.json = json;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                        FilterChain chain) throws ServletException, IOException {
            var headers = request.getHeaders("Authorization");
            if (headers.hasMoreElements()) {
                if (!passwords.allowedFrom(request.getRemoteAddr())) {
                    ApiErrors.write(response, json, 403, "LOCAL_ONLY", "演示账号仅限本机");
                    return;
                }
                String header = headers.nextElement();
                Actor actor = null;
                try {
                    if (!headers.hasMoreElements() && header.regionMatches(true, 0, "Bearer ", 0, 7)) {
                        actor = tokens.verify(header.substring(7));
                    }
                } catch (DataAccessException unavailable) {
                    ApiErrors.write(response, json, 503, "SERVICE_ERROR", "暂时无法验证账号");
                    return;
                }
                if (actor == null) {
                    ApiErrors.write(response, json, 401, "INVALID_TOKEN", "登录已失效，请重新登录");
                    return;
                }
                var auth = UsernamePasswordAuthenticationToken.authenticated(actor, null,
                        List.of(new SimpleGrantedAuthority("ROLE_" + actor.role())));
                var context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(auth);
                SecurityContextHolder.setContext(context);
            }
            chain.doFilter(request, response);
        }
    }
}
