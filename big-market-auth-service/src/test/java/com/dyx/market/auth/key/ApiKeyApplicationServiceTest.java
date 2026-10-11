package com.dyx.market.auth.key;

import com.dyx.market.auth.user.JdbcAuthUserRepository;
import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.types.exception.AppException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Real SQL identity and Key persistence; no plaintext is kept for repeat creation. */
public class ApiKeyApplicationServiceTest {
    private JdbcTemplate jdbc;
    private JdbcAuthUserRepository users;
    private ApiKeyApplicationService keys;
    private AuthSession actor;

    @BeforeEach public void database() {
        JdbcDataSource source=new JdbcDataSource();
        source.setURL("jdbc:h2:mem:keys_"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000");
        new ResourceDatabasePopulator(new ClassPathResource("auth-schema.sql")).execute(source);
        jdbc=new JdbcTemplate(source);
        jdbc.execute("""
            CREATE TABLE auth_api_key(key_id VARCHAR(64) PRIMARY KEY,user_id VARCHAR(64) REFERENCES auth_user(user_id),
            client_request_id VARCHAR(64),input_hash CHAR(64),key_digest CHAR(64) UNIQUE,prefix VARCHAR(12),label VARCHAR(64),permissions CLOB,models CLOB,
            single_limit DECIMAL(20,6),daily_limit DECIMAL(20,6),total_limit DECIMAL(20,6),expires_at BIGINT,state VARCHAR(16),version BIGINT,
            create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,UNIQUE(user_id,client_request_id))
            """);
        var manager=new DataSourceTransactionManager(source);
        users=new JdbcAuthUserRepository(jdbc,manager);
        users.ensureSeed("alice","irrelevant-hash");users.ensureSeed("bob","irrelevant-hash");users.ensureSeed("admin","irrelevant-hash");
        users.initializeRoles(Set.of("admin"));actor=users.session("alice").orElseThrow();
        keys=new ApiKeyApplicationService(jdbc,users,manager);
    }
    private ApiKeyApplicationService.Create request(String id) {
        return new ApiKeyApplicationService.Create("限定测试 Key",Set.of("ai:invoke","ai:read"),Set.of("controlled-test"),
                new BigDecimal("1.123456"),new BigDecimal("5"),new BigDecimal("10"),System.currentTimeMillis()+86400000L,id);
    }
    @Test public void originalSecretIsShownOnceAndOnlyDigestIsPersisted() {
        var request=request("create-once");var first=keys.create(actor,request);
        assertTrue(first.plaintext().matches("bmk_[A-Za-z0-9_-]{43}"));assertEquals(12,first.key().getPrefix().length());
        String digest=jdbc.queryForObject("SELECT key_digest FROM auth_api_key",String.class);
        assertEquals(64,digest.length());assertNotEquals(first.plaintext(),digest);
        var repeated=keys.create(actor,request);assertNull(repeated.plaintext());assertEquals(first.key().getKeyId(),repeated.key().getKeyId());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM auth_api_key",Integer.class).intValue());
        assertEquals("alice",keys.authenticate(first.plaintext(),"ai:invoke","controlled-test").getUserId());
    }
    @Test public void sameCreationIdCannotChangePolicyOrModel() {
        var original=request("immutable");keys.create(actor,original);
        var changed=new ApiKeyApplicationService.Create(original.label(),original.permissions(),Set.of("another-model"),
                original.singleLimit(),original.dailyLimit(),original.totalLimit(),original.expiresAt(),original.requestId());
        assertThrows(AppException.class,()->keys.create(actor,changed));
        assertEquals(1,keys.list("alice").size());
    }
    @Test public void permissionsModelsAndOtherUserRevocationAreRejected() {
        var original=request("scope");
        var readOnly=new ApiKeyApplicationService.Create(original.label(),Set.of("ai:read"),original.models(),original.singleLimit(),
                original.dailyLimit(),original.totalLimit(),original.expiresAt(),original.requestId());
        var created=keys.create(actor,readOnly);
        assertThrows(AppException.class,()->keys.authenticate(created.plaintext(),"ai:invoke","controlled-test"));
        assertThrows(AppException.class,()->keys.authenticate(created.plaintext(),"ai:read","another-model"));
        assertThrows(AppException.class,()->keys.revoke("bob",created.key().getKeyId()));
        assertTrue(keys.list("bob").isEmpty());assertEquals("ACTIVE",keys.authenticate(created.plaintext(),"ai:read",null).getState());
    }
    @Test public void revocationAndExpiryImmediatelyCloseAuthentication() {
        var created=keys.create(actor,request("revoked"));
        assertEquals("REVOKED",keys.revoke("alice",created.key().getKeyId()).getState());
        assertEquals(2,keys.revoke("alice",created.key().getKeyId()).getVersion());
        assertThrows(AppException.class,()->keys.authenticate(created.plaintext(),"ai:read",null));
        var expired=keys.create(actor,request("expired"));jdbc.update("UPDATE auth_api_key SET expires_at=? WHERE key_id=?",System.currentTimeMillis()-1,expired.key().getKeyId());
        assertThrows(AppException.class,()->keys.authenticate(expired.plaintext(),"ai:read",null));
    }
    @Test public void disabledOrRoleRemovedIdentityCannotUseKeysOrStaleCreationSession() {
        var created=keys.create(actor,request("disabled"));
        users.updateAccess("admin","alice","disabled",Set.of("USER"),1,1);
        assertThrows(AppException.class,()->keys.authenticate(created.plaintext(),"ai:read",null));
        assertThrows(AppException.class,()->keys.create(actor,request("stale")));
        users.updateAccess("admin","alice","active",Set.of("REVIEWER"),2,1);
        assertThrows(AppException.class,()->keys.authenticate(created.plaintext(),"ai:read",null));
    }
    @Test public void concurrentSameCreationHasOneKeyAndOnlyOnePlaintextResponse() throws Exception {
        var pool=Executors.newFixedThreadPool(2);var start=new CountDownLatch(1);var request=request("race");
        try {
            var a=pool.submit(()->{start.await();return keys.create(actor,request);});
            var b=pool.submit(()->{start.await();return keys.create(actor,request);});start.countDown();
            var x=a.get(10,TimeUnit.SECONDS);var y=b.get(10,TimeUnit.SECONDS);
            assertEquals(x.key().getKeyId(),y.key().getKeyId());assertTrue((x.plaintext()==null)!=(y.plaintext()==null));
            assertEquals(1,keys.list("alice").size());
        } finally { pool.shutdownNow(); }
    }
}
