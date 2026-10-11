package com.dyx.market.infrastructure.config;

import com.dyx.market.middleware.db.router.config.DBRouterAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/** ES SQL 工厂出清后：默认模板必须只装配分库路由的 MySQL 工厂。 */
public class MybatisFactorySelectionTest {

    @Test
    public void defaultTemplateSelectsShardedMysqlFactory() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DBRouterAutoConfiguration.class,
                        MybatisAutoConfiguration.class, MysqlMybatisConfiguration.class))
                .withPropertyValues("mini-db-router.jdbc.datasource.db00.url=jdbc:mysql://127.0.0.1:1/not-connected")
                .run(context -> {
                    assertThat(context).hasBean("mysqlSqlSessionFactory");
                    assertThat(context).doesNotHaveBean("elasticsearchSqlSessionFactory");
                });
    }
}
