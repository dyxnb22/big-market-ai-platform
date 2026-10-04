package com.dyx.market.chatbot.invocation;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class AiCatalogConfiguration {
    @Bean(name="aiCatalogDataSource",destroyMethod="close")
    HikariDataSource catalogDataSource(@Value("${chatbot.catalog.jdbc-url}") String url,
            @Value("${MYSQL_USER:root}") String user,@Value("${MYSQL_PASS:123456}") String password) {
        HikariConfig config=new HikariConfig();config.setJdbcUrl(url);config.setUsername(user);config.setPassword(password);
        config.setPoolName("AiCatalog");config.setMaximumPoolSize(5);config.setMinimumIdle(1);config.setConnectionTimeout(5000);
        return new HikariDataSource(config);
    }
}
