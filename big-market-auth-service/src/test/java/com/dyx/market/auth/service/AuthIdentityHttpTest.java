package com.dyx.market.auth.service;

import com.dyx.market.auth.AuthIdentityController;
import com.dyx.market.auth.login.LoginApplicationService;
import com.dyx.market.auth.user.AuthUserRepository;
import com.dyx.market.auth.user.AuthUserSeedRunner;
import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.types.exception.AppException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.api.RedissonClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.test.context.junit.jupiter.SpringExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real JWT, password hashing and H2 transactions through the Auth HTTP contracts. */
@ExtendWith(SpringExtension.class)
@SpringBootTest(classes=AuthServiceApplication.class, properties={
        "app.auth.session-check-enabled=true", "app.auth.registration-enabled=true",
        "app.auth.internal-service-token=identity-internal-fixture",
        "app.jwt.secret=identity-fixture-jwt-secret-over-32-bytes",
        "default-credential-guard.enabled=false", "spring.cloud.client.hostname=localhost",
        "spring.cloud.client.ip-address=127.0.0.1"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
public class AuthIdentityHttpTest {
    @MockitoBean private RedissonClient redis;
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper json;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private AuthUserRepository users;
    @Autowired private IAuthService auth;
    @Autowired private PasswordEncoder passwords;
    @Autowired private LoginApplicationService login;
    @Autowired private AuthIdentityController controller;
    @Autowired private ApplicationContext context;
    private static final String PASSWORD="identity-password-fixture";

    @BeforeEach public void fixtures() {
        jdbc.update("DELETE FROM auth_user_role");
        jdbc.update("DELETE FROM auth_user");
        String hash=passwords.encode(PASSWORD);
        users.ensureSeed("root-admin",hash);
        users.ensureSeed("backup-admin",hash);
        users.ensureSeed("legacy-user",hash);
        users.initializeRoles(Set.of("root-admin","backup-admin"));
        ReflectionTestUtils.setField(controller,"registrationEnabled",true);
    }

    @Test public void contextWiresLocalAuthoritativePolicy() {
        assertNotNull(context.getBean(AuthUserSeedRunner.class));
        assertTrue(auth.checkToken(token("legacy-user")));
    }

    @Test public void registerCannotChooseBusinessIdentityOrRolesAndLoginUsesTheCanonicalId() throws Exception {
        String body=mvc.perform(post("/api/v1/auth/register").contentType("application/json")
                .content(json.writeValueAsString(Map.of("loginName","alice.01","password",PASSWORD,
                        "userId","root-admin","roles",List.of("ADMIN")))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.roles",contains("USER")))
                .andExpect(jsonPath("$.data.userId",matchesPattern("[a-f0-9]{32}")))
                .andExpect(jsonPath("$.data.token").doesNotExist()).andReturn().getResponse().getContentAsString();
        String id=json.readTree(body).path("data").path("userId").asText();
        assertNotEquals("alice.01",id);
        assertTrue(passwords.matches(PASSWORD,users.findByLoginName("alice.01").orElseThrow().passwordHash()));
        assertFalse(body.contains("password"));
        String response=mvc.perform(post("/api/v1/auth/login").contentType("application/json")
                .content(json.writeValueAsString(Map.of("userId","alice.01","password",PASSWORD))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId",is(id)))
                .andReturn().getResponse().getContentAsString();
        String token=json.readTree(response).path("data").path("token").asText();
        mvc.perform(get("/api/v1/auth/me").header("Authorization","Bearer "+token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.loginName",is("alice.01")))
                .andExpect(jsonPath("$.data.userId",is(id))).andExpect(jsonPath("$.data.passwordHash").doesNotExist());
        mvc.perform(post("/api/v1/auth/register").contentType("application/json")
                .content(json.writeValueAsString(Map.of("loginName","alice.01","password",PASSWORD))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code",is("0003")));
    }

    @Test public void closedRegistrationAndInvalidInputNeverCreateAccounts() throws Exception {
        ReflectionTestUtils.setField(controller,"registrationEnabled",false);
        mvc.perform(get("/api/v1/auth/registration")).andExpect(jsonPath("$.data.enabled",is(false)));
        mvc.perform(post("/api/v1/auth/register").contentType("application/json")
                .content("{\"loginName\":\"new-user\",\"password\":\"password-fixture\"}"))
                .andExpect(status().isForbidden());
        ReflectionTestUtils.setField(controller,"registrationEnabled",true);
        for (String password:List.of("short","        ","x".repeat(129))) {
            mvc.perform(post("/api/v1/auth/register").contentType("application/json")
                    .content(json.writeValueAsString(Map.of("loginName","new-user","password",password))))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(post("/api/v1/auth/register").contentType("application/json").content("{"))
                .andExpect(status().isBadRequest());
        assertTrue(users.findByLoginName("new-user").isEmpty());
    }

    @Test public void disabledAndReEnabledAccountsNeverReviveTheirOldTokens() throws Exception {
        String oldToken=token("legacy-user");
        mvc.perform(put("/api/v1/auth/users/legacy-user/access").header("Authorization",token("root-admin"))
                .contentType("application/json").content("{\"status\":\"disabled\",\"roles\":[\"USER\"],\"expectedVersion\":1}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.sessionVersion",is(2)));
        assertFalse(auth.checkToken(oldToken));
        assertTrue(login.login("legacy-user",PASSWORD).isEmpty());
        mvc.perform(get("/api/v1/auth/me").header("Authorization",oldToken)).andExpect(status().isUnauthorized());
        users.updateAccess("root-admin","legacy-user","active",Set.of("USER"),2,1);
        assertFalse(auth.checkToken(oldToken));
        assertTrue(auth.checkToken(token("legacy-user")));
    }

    @Test public void roleChangesInvalidateSessionsAndVersionConflictDoesNotOverwritePolicy() throws Exception {
        String oldToken=token("legacy-user");
        users.updateAccess("root-admin","legacy-user","active",Set.of("USER","REVIEWER"),1,1);
        assertFalse(auth.checkToken(oldToken));
        assertTrue(auth.hasRole(token("legacy-user"),"REVIEWER"));
        mvc.perform(put("/api/v1/auth/users/legacy-user/access").header("Authorization",token("root-admin"))
                .contentType("application/json").content("{\"status\":\"disabled\",\"roles\":[\"USER\"],\"expectedVersion\":1}"))
                .andExpect(status().isConflict());
        var current=users.session("legacy-user").orElseThrow();
        assertEquals("active",current.status());
        assertEquals(Set.of("USER","REVIEWER"),current.roles());
        assertEquals(2,current.sessionVersion());
        assertEquals(2,users.updateAccess("root-admin","legacy-user","active",current.roles(),2,1).sessionVersion());
    }

    @Test public void publicProfileAndAccessEndpointsRequireAnActiveAdminSession() throws Exception {
        mvc.perform(get("/api/v1/auth/me")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/auth/users").param("userId","root-admin").header("Authorization",token("legacy-user")))
                .andExpect(status().isForbidden());
        users.updateAccess("root-admin","legacy-user","active",Set.of("USER","OPERATOR"),1,1);
        mvc.perform(get("/api/v1/auth/users").param("userId","root-admin").header("Authorization",token("legacy-user")))
                .andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/auth/users/legacy-user/access").header("Authorization",token("legacy-user"))
                .contentType("application/json").content("{\"status\":\"active\",\"roles\":[\"ADMIN\"],\"expectedVersion\":2}"))
                .andExpect(status().isForbidden());
        assertFalse(users.session("legacy-user").orElseThrow().hasRole("ADMIN"));
    }

    @Test public void bootstrapRerunPreservesRotatedCredentialsDisabledStatusAndRevokedRoles() {
        users.updateAccess("root-admin","backup-admin","disabled",Set.of("USER"),1,1);
        jdbc.update("UPDATE auth_user SET password_hash=? WHERE user_id='backup-admin'",passwords.encode("rotated-password"));
        var runner=new AuthUserSeedRunner(users,passwords,"backup-admin:bootstrap-password");
        ReflectionTestUtils.setField(runner,"seedAdminUserIds","root-admin,backup-admin");
        runner.run(null);
        var user=users.findByUserId("backup-admin").orElseThrow();
        assertTrue(passwords.matches("rotated-password",user.passwordHash()));
        assertEquals("disabled",user.status());
        assertEquals(2,user.sessionVersion());
        assertEquals(Set.of("USER"),users.session("backup-admin").orElseThrow().roles());
    }

    @Test public void staleActorVersionIsRejectedAgainInsideTheAccessTransaction() {
        users.updateAccess("root-admin","backup-admin","active",Set.of("USER"),1,1);
        AppException failure=assertThrows(AppException.class,()->users.updateAccess(
                "backup-admin","legacy-user","disabled",Set.of("USER"),1,1));
        assertEquals("0009",failure.getCode());
        assertEquals(1,users.session("legacy-user").orElseThrow().sessionVersion());
    }

    @Test public void concurrentAdminDemotionsCannotRemoveTheLastActiveAdmin() throws Exception {
        var pool=Executors.newFixedThreadPool(2);
        var ready=new CountDownLatch(2);
        var start=new CountDownLatch(1);
        try {
            var results=new java.util.ArrayList<java.util.concurrent.Future<Boolean>>();
            for(String id:List.of("root-admin","backup-admin")) results.add(pool.submit(()->{
                ready.countDown(); start.await();
                try { users.updateAccess(id,id,"active",Set.of("USER"),1,1); return true; }
                catch(AppException expected) { assertTrue(expected.getInfo().contains("最后一个")); return false; }
            }));
            assertTrue(ready.await(5,TimeUnit.SECONDS)); start.countDown();
            int succeeded=0;
            for(var result:results) if(result.get(10,TimeUnit.SECONDS)) succeeded++;
            assertEquals(1,succeeded);
            assertEquals(Integer.valueOf(1),jdbc.queryForObject("SELECT COUNT(*) FROM auth_user u JOIN auth_user_role r ON u.user_id=r.user_id WHERE u.status='active' AND r.role='ADMIN'",Integer.class));
        } finally { start.countDown(); pool.shutdownNow(); }
    }

    @Test public void internalSnapshotRequiresItsOwnCredentialAndNeverReturnsPasswordHash() throws Exception {
        mvc.perform(get("/api/v1/auth/internal/session").param("userId","root-admin")
                .header("Authorization",token("root-admin"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/internal/session").param("userId","root-admin")
                .header("X-Auth-Internal-Token","wrong-fixture")).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/auth/internal/session").param("userId","root-admin")
                .header("X-Auth-Internal-Token","identity-internal-fixture"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.userId",is("root-admin")))
                .andExpect(jsonPath("$.data.passwordHash").doesNotExist());
    }

    private String token(String loginName) { return login.login(loginName,PASSWORD).orElseThrow(); }
}
