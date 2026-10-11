package com.dyx.market.chatbot.service;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MySQLContainer;

/**
 * Context 测试的 Testcontainers 基类：自管 MySQL 容器（含 mini-db-router 三个 schema），
 * 使测试不再依赖预启动的共享中间件。
 * <p>
 * Redis 由测试中的 Mockito 替身覆盖；Nacos 通过 application-test.yml 的
 * {@code use-as-config-center/metadata-center=false} 与 {@code nacos.config.sync.enabled=false}
 * 完全离线；RabbitMQ/ES 在测试 profile 下为懒连接。数据源凭据对齐容器 root。
 */
public abstract class ChatbotContainerizedContextTestSupport {

    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4.5");

    static {
        MYSQL.start();
        try {
            MYSQL.execInContainer("mysql", "-uroot", "-ptest", "-e",
                    "CREATE DATABASE IF NOT EXISTS big_market;"
                            + "CREATE DATABASE IF NOT EXISTS big_market_01;"
                            + "CREATE DATABASE IF NOT EXISTS big_market_02;");
        } catch (Exception e) {
            throw new IllegalStateException("failed to init test schemas", e);
        }
    }

    @DynamicPropertySource
    static void containerProps(DynamicPropertyRegistry registry) {
        registry.add("MYSQL_HOST", MYSQL::getHost);
        registry.add("MYSQL_PORT", () -> MYSQL.getMappedPort(3306));
        registry.add("MYSQL_USER", () -> "root");
        registry.add("MYSQL_PASS", MYSQL::getPassword);
    }
}
