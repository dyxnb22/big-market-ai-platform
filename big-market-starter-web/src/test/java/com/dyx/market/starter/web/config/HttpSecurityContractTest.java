package com.dyx.market.starter.web.config;

import com.dyx.market.domain.auth.service.AuthService;
import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.domain.auth.service.AuthSessionPolicy;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class HttpSecurityContractTest {
    private static final String SECRET = "s".repeat(48);
    private AnnotationConfigWebApplicationContext context;
    private MockMvc http;
    private AuthService issuer;
    private AtomicReference<AuthSession> session;

    @BeforeEach @SuppressWarnings("unchecked") void start() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("fixture", Map.of(
                "app.security.http.enabled", "true", "app.jwt.secret", SECRET)));
        context.register(Fixture.class, HttpSecurityAutoConfiguration.class);
        context.refresh();
        http = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean(FilterChainProxy.class)).build();
        issuer = context.getBean(AuthService.class);
        session = context.getBean(AtomicReference.class);
    }

    @AfterEach void stop() { if (context != null) context.close(); }

    @Test void existingPublicDisplayRemainsAnonymousWhileWritesRequireAuthentication() throws Exception {
        http.perform(get("/api/v1/admin/config/public/display")).andExpect(status().isOk());
        http.perform(post("/api/v1/admin/config/save")).andExpect(status().isUnauthorized());
        http.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
    }

    @Test void currentUserRoleCannotWriteAdminConfiguration() throws Exception {
        session.set(current("active", Set.of("USER"), 1));
        String token = issuer.createToken("account-id");
        http.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        http.perform(post("/api/v1/admin/config/save").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    @Test void anExistingTokenImmediatelyReflectsCurrentRoleRemoval() throws Exception {
        String token = issuer.createToken("account-id");
        http.perform(post("/api/v1/admin/config/save").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        session.set(current("active", Set.of("USER"), 1));
        http.perform(post("/api/v1/admin/config/save").header("Authorization", "Bearer " + token)).andExpect(status().isForbidden());
    }

    @Test void disabledAndReenabledAccountsCannotReviveOldTokens() throws Exception {
        String token = issuer.createToken("account-id");
        session.set(current("disabled", Set.of("ADMIN"), 2));
        http.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        session.set(current("active", Set.of("ADMIN"), 3));
        http.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
        http.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + issuer.createToken("account-id"))).andExpect(status().isOk());
    }

    private static AuthSession current(String state, Set<String> roles, long version) {
        return new AuthSession("account-id", "fixture", state, roles, version, true);
    }

    @Configuration(proxyBeanMethods = false) @EnableWebSecurity @EnableWebMvc
    static class Fixture {
        @Bean AtomicReference<AuthSession> session() { return new AtomicReference<>(current("active", Set.of("ADMIN"), 1)); }
        @Bean AuthService authentication(AtomicReference<AuthSession> session) {
            AuthService auth = new AuthService(SECRET);
            ReflectionTestUtils.setField(auth, "sessionCheckEnabled", true);
            ReflectionTestUtils.setField(auth, "sessionPolicy", (AuthSessionPolicy) id -> Optional.ofNullable(session.get()));
            return auth;
        }
        @Bean Endpoints endpoints() { return new Endpoints(); }
    }

    @RestController static class Endpoints {
        @GetMapping({"/api/v1/admin/config/public/display", "/api/v1/auth/me"}) String read() { return "ok"; }
        @PostMapping("/api/v1/admin/config/save") String write() { return "ok"; }
    }
}
