package com.dyx.market.chatbot.invocation;

import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.config.DBRouterAutoConfiguration;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.mybatis.spring.boot.autoconfigure.MybatisAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;

import static org.assertj.core.api.Assertions.assertThat;

/** A second, enabled catalog pool must not displace the sharded ledger datasource. */
public class CatalogRoutingContextTest {
    public interface LedgerProbe {
        @Select("SELECT marker FROM datasource_owner") String owner();
    }

    @Test
    public void enabledCatalogKeepsMybatisAndDefaultJdbcOnRoutingDatasource() {
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(DBRouterAutoConfiguration.class,
                        MybatisAutoConfiguration.class, JdbcTemplateAutoConfiguration.class))
                .withUserConfiguration(AiCatalogConfiguration.class)
                .withPropertyValues("chatbot.invocations.storage-enabled=true",
                        "chatbot.catalog.jdbc-url=jdbc:h2:mem:catalog-owner;DB_CLOSE_DELAY=-1", "MYSQL_USER=sa", "MYSQL_PASS=",
                        "mini-db-router.jdbc.datasource.list=db01,db02",
                        "mini-db-router.jdbc.datasource.db00.driver-class-name=org.h2.Driver",
                        "mini-db-router.jdbc.datasource.db00.url=jdbc:h2:mem:routing-default;DB_CLOSE_DELAY=-1",
                        "mini-db-router.jdbc.datasource.db00.username=sa",
                        "mini-db-router.jdbc.datasource.db01.driver-class-name=org.h2.Driver",
                        "mini-db-router.jdbc.datasource.db01.url=jdbc:h2:mem:routing-user1;DB_CLOSE_DELAY=-1",
                        "mini-db-router.jdbc.datasource.db01.username=sa",
                        "mini-db-router.jdbc.datasource.db02.driver-class-name=org.h2.Driver",
                        "mini-db-router.jdbc.datasource.db02.url=jdbc:h2:mem:routing-user2;DB_CLOSE_DELAY=-1",
                        "mini-db-router.jdbc.datasource.db02.username=sa")
                .run(context -> {
                    assertThat(context).hasNotFailed().hasSingleBean(SqlSessionFactory.class).hasSingleBean(JdbcTemplate.class);
                    DataSource routing = context.getBean("mysqlDataSource", DataSource.class);
                    SqlSessionFactory factory = context.getBean(SqlSessionFactory.class);
                    assertThat(factory.getConfiguration().getEnvironment().getDataSource()).isSameAs(routing);
                    assertThat(context.getBean(JdbcTemplate.class).getDataSource()).isSameAs(routing);
                    factory.getConfiguration().addMapper(LedgerProbe.class);
                    JdbcTemplate jdbc = new JdbcTemplate(routing);
                    IDBRouterStrategy router = context.getBean(IDBRouterStrategy.class);
                    String owner = DBRouterTemplate.executeOnDb(router, 1, () -> {
                        jdbc.execute("CREATE TABLE datasource_owner(marker VARCHAR(32))");
                        jdbc.update("INSERT INTO datasource_owner VALUES ('USER_LEDGER')");
                        return new SqlSessionTemplate(factory).getMapper(LedgerProbe.class).owner();
                    });
                    assertThat(owner).isEqualTo("USER_LEDGER");
                    JdbcTemplate catalog = new JdbcTemplate(context.getBean("aiCatalogDataSource", DataSource.class));
                    assertThat(catalog.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_NAME='DATASOURCE_OWNER'", Integer.class)).isZero();
                });
    }
}
