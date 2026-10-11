package com.dyx.market.domain.auth.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;

/** Auth internal HTTP contract over a real local server; no third party calls. */
public class RemoteAuthSessionPolicyTest {
    private HttpServer server;
    private RemoteAuthSessionPolicy policy;
    private String body;
    private int status=200;
    private final AtomicInteger requests=new AtomicInteger();
    private String receivedHeader,receivedQuery;

    @BeforeEach public void setUp() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        body=snapshot("user-id","active",1);
        server.createContext("/api/v1/auth/internal/session",exchange->{
            requests.incrementAndGet();
            receivedHeader=exchange.getRequestHeaders().getFirst("X-Auth-Internal-Token");
            receivedQuery=exchange.getRequestURI().getRawQuery();
            byte[] data=body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Location","/forbidden-redirect");
            exchange.sendResponseHeaders(status,data.length);
            try(var out=exchange.getResponseBody()) { out.write(data); }
        });
        server.start();
        policy=new RemoteAuthSessionPolicy();
        ReflectionTestUtils.setField(policy,"enabled",true);
        ReflectionTestUtils.setField(policy,"baseUrl","http://127.0.0.1:"+server.getAddress().getPort());
        ReflectionTestUtils.setField(policy,"apiVersion","v1");
        ReflectionTestUtils.setField(policy,"internalToken","session-internal-fixture");
        policy.afterPropertiesSet();
    }

    @AfterEach public void close() { if(server!=null) server.stop(0); }

    @Test public void readsCurrentFactsOnEachRequestAndUsesOnlyTheInternalCredential() {
        assertEquals(1,policy.find("user-id").orElseThrow().sessionVersion());
        assertEquals("session-internal-fixture",receivedHeader);
        assertEquals("userId=user-id",receivedQuery);
        body=snapshot("user-id","disabled",2);
        assertFalse(policy.find("user-id").orElseThrow().active());
        assertEquals(2,requests.get());
    }

    @Test public void mismatchedMalformedRedirectedAndUnavailableSnapshotsFailClosed() {
        body=snapshot("different-id","active",1);
        assertTrue(policy.find("user-id").isEmpty());
        body="{malformed";
        assertTrue(policy.find("user-id").isEmpty());
        body=snapshot("user-id","active",1); status=302;
        assertTrue(policy.find("user-id").isEmpty());
        server.stop(0); server=null;
        assertTrue(policy.find("user-id").isEmpty());
    }

    @Test public void refusesMissingCredentialsAndNonServiceUrls() {
        ReflectionTestUtils.setField(policy,"internalToken","");
        assertThrows(IllegalStateException.class,policy::afterPropertiesSet);
        ReflectionTestUtils.setField(policy,"internalToken","fixture");
        for(String url:new String[]{"file:///local","http://user:password@localhost","http://localhost/path","http://localhost?query=1"}) {
            ReflectionTestUtils.setField(policy,"baseUrl",url);
            assertThrows(IllegalStateException.class,policy::afterPropertiesSet);
        }
    }

    private static String snapshot(String id,String status,int version) {
        return "{\"code\":\"0000\",\"data\":{\"userId\":\""+id+"\",\"loginName\":\"alias\",\"status\":\""+status
                +"\",\"roles\":[\"USER\"],\"sessionVersion\":"+version+",\"initialized\":true}}";
    }
}
