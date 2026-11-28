package com.dyx.market.auth.user;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

/** Enables the Auth module's local MyBatis mappers. */
@Configuration
@MapperScan("com.dyx.market.auth.user.mapper")
public class AuthMybatisConfiguration {
}
