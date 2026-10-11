package com.dyx.market.market.reward;

import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.config.DBRouterProperties;
import com.dyx.market.middleware.db.router.strategy.HashDBRouterStrategy;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** Three physical H2 databases and the actual hash router; not a MySQL runtime claim. */
class TaskProgressTestDatabase {
    final Map<String, JdbcTemplate> shards = new HashMap<>();
    final DataSource source;
    final IDBRouterStrategy router;
    final TransactionTemplate transactions;
    final JdbcTemplate routed;

    TaskProgressTestDatabase() throws Exception {
        var sources = new HashMap<Object,Object>();
        String run = UUID.randomUUID().toString();
        for (String key : List.of("db00","db01","db02")) {
            var db = new DriverManagerDataSource("jdbc:h2:mem:" + run + key
                    + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
            sources.put(key,db); shards.put(key,new JdbcTemplate(db));
        }
        var routing = new AbstractRoutingDataSource() {
            @Override protected Object determineCurrentLookupKey() { return DBContextHolder.getDBKey(); }
        };
        routing.setTargetDataSources(sources); routing.setDefaultTargetDataSource(sources.get("db00"));
        routing.afterPropertiesSet(); source = routing;
        var config = new DBRouterProperties(); config.setDbCount(2); config.setTbCount(4);
        router = new HashDBRouterStrategy(config);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
        routed = new JdbcTemplate(source);
        for (String key : List.of("db01","db02")) {
            JdbcTemplate jdbc = shards.get(key);
            ddl(jdbc,"z-task-progress.sql","user_task_event","user_reward_task_progress");
            ddl(jdbc,"big_market_01.sql","task");
            for (int i=0;i<4;i++) ddl(jdbc,"big_market_01.sql",
                    "user_raffle_order_" + String.format("%03d",i), "user_award_record_" + String.format("%03d",i));
        }
        DBContextHolder.clear();
    }
    JdbcTemplate shard(String user) {
        router.doRouter(user);
        try { return shards.get(DBContextHolder.getDBKey()); } finally { router.clear(); }
    }
    String table(String user) {
        router.doRouter(user);
        try { return DBContextHolder.getTBKey(); } finally { router.clear(); }
    }
    void fact(String user,String order,long activity,long time,String state) {
        JdbcTemplate jdbc=shard(user); String tb=table(user);
        jdbc.update("INSERT INTO user_raffle_order_" + tb
                        + " (user_id,activity_id,activity_name,strategy_id,order_id,order_time,order_state) VALUES (?,?,?,10007,?,?,?)",
                user,activity,"fixture",order,new java.sql.Timestamp(time),state);
        jdbc.update("INSERT INTO user_award_record_" + tb
                        + " (user_id,activity_id,strategy_id,order_id,award_id,award_title,award_time,award_state) VALUES (?,?,10007,?,101,'fixture',?,'create')",
                user,activity,order,new java.sql.Timestamp(time));
    }
    private static void ddl(JdbcTemplate jdbc,String file,String... tables) throws Exception {
        String text=Files.readString(Path.of("..","docs","dev-ops","mysql","sql",file));
        for (String table:tables) {
            var matcher=Pattern.compile("CREATE TABLE(?: IF NOT EXISTS)? `" + table + "` \\([\\s\\S]*?\\) ENGINE=[^;]*;",Pattern.CASE_INSENSITIVE).matcher(text);
            assertTrue(matcher.find(), "DDL missing: " + table);
            jdbc.execute(matcher.group().replaceAll("(?i)\\) ENGINE=[\\s\\S]*",")")
                    .replaceAll("(?i) CHARACTER SET \\w+| COLLATE \\w+| UNSIGNED","")
                    .replaceAll("(?i) COMMENT '[^']*'","")
                    // MySQL's omitted DATETIME precision is zero; H2's default differs.
                    .replaceAll("(?i)\\bdatetime\\b(?!\\s*\\()","DATETIME(0)")
                    // MySQL indexes are table-scoped; H2 index names are schema-scoped.
                    .replaceAll("(?i)(KEY `)([^`]+)(`)","$1$2_" + table + "$3")
                    .replaceAll("(?i)(tinyint|smallint|bigint|int)\\([0-9]+\\)","$1"));
        }
    }
}
