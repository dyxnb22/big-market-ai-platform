package com.dyx.market.market.platform;

import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.domain.auth.service.IAuthService;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.function.Supplier;

/** Keeps central-owner and user-owner transactions explicit. RPC is always outside them. */
@Component
public class PlatformStore {
    public final JdbcTemplate jdbc;public final ObjectMapper json;private final IDBRouterStrategy router;
    private final TransactionTemplate transactions;private final IAuthService auth;
    public PlatformStore(@Qualifier("mysqlDataSource") DataSource source,IDBRouterStrategy router,TransactionTemplate transactions,IAuthService auth,ObjectMapper json){
        this.jdbc=new JdbcTemplate(source);this.router=router;this.transactions=transactions;this.auth=auth;this.json=json;
    }
    public <T>T central(Supplier<T> action){return DBRouterTemplate.executeOnDb(router,0,action);}
    public <T>T centralTransaction(Supplier<T> action){return central(()->transactions.execute(tx->action.get()));}
    public <T>T user(String user,Supplier<T> action){return DBRouterTemplate.executeOnShard(router,user,action);}
    public <T>T userTransaction(String user,Supplier<T> action){return user(user,()->transactions.execute(tx->action.get()));}
    public IDBRouterStrategy router(){return router;}
    public AuthSession actor(String token,String... roles) {
        AuthSession current=auth.authenticatedSession(token);
        if(current==null||!current.active())throw new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(),"当前会话已失效");
        if(roles.length>0&&java.util.Arrays.stream(roles).noneMatch(current::hasRole))throw new AppException(ResponseCode.APP_TOKEN_ERROR.getCode(),"当前角色不允许此操作");
        return current;
    }
    public void text(String value,int maximum){if(value==null||value.isBlank()||value.length()>maximum)throw AssetCommands.invalid("内容缺失或超过允许长度");}
    public String encode(Object value){try{return json.writeValueAsString(value);}catch(Exception e){throw new IllegalStateException("Cannot encode platform record",e);}}
    public <T>T decode(String value,Class<T> type){try{return json.readValue(value,type);}catch(Exception e){throw new IllegalStateException("Platform record corrupt",e);}}
    public static String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
    public static long number(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}
    public boolean recoveryAllowed(String owner,String id){return new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).allowed(owner,id);}
    public void recoveryFailed(String owner,String id){new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).failed(owner,id,"OWNER_CONFIRMATION_PENDING");}
    public void recoveryDone(String owner,String id){new com.dyx.market.infrastructure.workflow.WorkflowRetry(jdbc).complete(owner,id);}
    public boolean recoverOne(String owner,String id,Runnable action){if(!central(()->recoveryAllowed(owner,id)))return false;try{action.run();central(()->{recoveryDone(owner,id);return null;});return true;}catch(RuntimeException e){central(()->{recoveryFailed(owner,id);return null;});return false;}}
    public void audit(String actor,String type,String id,String action,int version,String evidence){
        jdbc.update("INSERT INTO platform_audit (actor,object_type,object_id,action,object_version,evidence,occurred_at) VALUES (?,?,?,?,?,?,?)",actor,type,id,action,version,evidence,System.currentTimeMillis());
    }
}
