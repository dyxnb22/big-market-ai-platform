package com.dyx.market.infrastructure.config;

import com.dyx.market.middleware.db.router.config.DBRouterAutoConfiguration;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

public class MybatisFactorySelectionTest {
    @Test
    public void defaultTemplateSelectsShardedMysqlWhenElasticsearchFactoryIsPresent() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DBRouterAutoConfiguration.class, MybatisAutoConfiguration.class))
                .withUserConfiguration(MysqlMybatisConfiguration.class, ElasticsearchMybatisConfiguration.class)
                .withPropertyValues("mini-db-router.jdbc.datasource.db00.url=jdbc:mysql://127.0.0.1:1/not-connected",
                        "spring.elasticsearch.datasource.url=jdbc:es://http://127.0.0.1:1")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SqlSessionTemplate.class);
                    assertThat(context).hasBean("elasticsearchSqlSessionFactory").hasBean("mysqlSqlSessionFactory");
                    assertThat(context.getBean(SqlSessionTemplate.class).getSqlSessionFactory())
                            .isSameAs(context.getBean("mysqlSqlSessionFactory"));
                });
    }
}
