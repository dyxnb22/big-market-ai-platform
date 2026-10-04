package com.dyx.market.migration;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import java.sql.DriverManager;
import java.util.List;
import java.util.Set;

/** A one-shot operator command. Application startup never calls this runner. */
public final class MigrationRunner {
    private record Database(String name,String[] locations,List<String> legacyTables) { }
    private static final List<Database> DATABASES=List.of(
        new Database("big_market",new String[]{"classpath:db/migration/central"},List.of("raffle_activity","strategy","raffle_activity_sku")),
        new Database("big_market_01",new String[]{"classpath:db/migration/users/db01","classpath:db/migration/users/common"},List.of("user_credit_account","user_credit_order_000","raffle_activity_order_000","task")),
        new Database("big_market_02",new String[]{"classpath:db/migration/users/db02","classpath:db/migration/users/common"},List.of("user_credit_account","user_credit_order_000","raffle_activity_order_000","task")));
    private MigrationRunner() { }
    public static void main(String[] args) throws Exception {
        if(args.length!=1 || !Set.of("info","validate","baseline-existing","migrate").contains(args[0]))
            throw new IllegalArgumentException("Usage: java -jar runner.jar info|validate|baseline-existing|migrate");
        String host=env("MIGRATION_MYSQL_HOST","127.0.0.1"),port=env("MIGRATION_MYSQL_PORT","3306");
        if(!host.matches("[A-Za-z0-9.-]+") || !port.matches("[0-9]{1,5}")) throw new IllegalArgumentException("Invalid database endpoint");
        String user=required("MIGRATION_MYSQL_USER"),password=required("MIGRATION_MYSQL_PASSWORD");
        for(Database db:DATABASES) {
            String url="jdbc:mysql://"+host+":"+port+"/"+db.name()+"?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval="
                    +env("MIGRATION_ALLOW_PUBLIC_KEY_RETRIEVAL","false")+"&sslMode="+env("MIGRATION_SSL_MODE","VERIFY_IDENTITY");
            Flyway flyway=Flyway.configure().dataSource(url,user,password).locations(db.locations())
                    .table("flyway_schema_history").baselineOnMigrate(false).cleanDisabled(true)
                    .validateMigrationNaming(true).validateOnMigrate(true).outOfOrder(false)
                    .baselineVersion(MigrationVersion.fromVersion("1")).baselineDescription("Explicit legacy schema baseline").load();
            switch(args[0]) {
                case "baseline-existing" -> {
                    // Baseline skips only the old dump, never any feature migration.
                    try(var connection=DriverManager.getConnection(url,user,password)) {
                        for(String table:db.legacyTables()) {
                            try(var statement=connection.prepareStatement("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=? AND table_name=?")) {
                                statement.setString(1,db.name());statement.setString(2,table);
                                try(var rows=statement.executeQuery()) {
                                    if(!rows.next() || rows.getInt(1)!=1) throw new IllegalStateException("Legacy baseline requires "+db.name()+"."+table);
                                }
                            }
                        }
                    }
                    flyway.baseline();
                }
                case "migrate" -> flyway.migrate();
                case "validate" -> flyway.validate();
                default -> { for(var migration:flyway.info().all()) System.out.println(db.name()+" "+migration.getVersion()+" "+migration.getDescription()+" "+migration.getState()); }
            }
        }
    }
    private static String env(String key,String fallback) {String v=System.getenv(key);return v==null||v.isBlank()?fallback:v;}
    private static String required(String key) {String v=System.getenv(key);if(v==null||v.isBlank())throw new IllegalArgumentException("Missing "+key);return v;}
}
