package com.dyx.market.domain.auth.util;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

public class JwtTokenUtilsTest {

    @Test
    public void should_strip_bearer_prefix() {
        Assertions.assertEquals("jwt-token", JwtTokenUtils.extractToken("Bearer jwt-token"));
        Assertions.assertEquals("jwt-token", JwtTokenUtils.extractToken("bearer jwt-token"));
        Assertions.assertEquals("jwt-token", JwtTokenUtils.extractToken("jwt-token"));
    }

    @Test
    public void should_trim_surrounding_whitespace() {
        Assertions.assertEquals("jwt-token", JwtTokenUtils.extractToken("  Bearer   jwt-token  "));
    }
}
