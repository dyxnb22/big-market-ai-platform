package com.dyx.market.types.security;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

public class SupplierResourceIdentityTest {
    @Test public void equivalentHttpsSpellingsShareOnePhysicalCredentialIdentity() {
        String expected=SupplierResourceIdentity.fingerprint("https://api.deepseek.com","test-secret");
        for(String url:List.of("https://api.deepseek.com/","HTTPS://API.DEEPSEEK.COM:443/"," https://Api.DeepSeek.Com ")) {
            assertEquals(expected,SupplierResourceIdentity.fingerprint(url,"test-secret"));
        }
        assertNotEquals(expected,SupplierResourceIdentity.fingerprint("https://api.deepseek.com","different-secret"));
    }
    @Test public void alternatePortsPathsAndCredentialsCannotCreateAnotherPhysicalRoot() {
        for(String url:List.of("http://api.deepseek.com","https://api.deepseek.com:8443","https://api.deepseek.com/v1","https://key@api.deepseek.com","https://api.deepseek.com?key=x","https://api.deepseek.com#fragment")) {
            assertThrows(IllegalArgumentException.class,()->SupplierResourceIdentity.canonicalBaseUrl(url));
        }
    }
}
