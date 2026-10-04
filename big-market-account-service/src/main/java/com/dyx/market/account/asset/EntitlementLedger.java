package com.dyx.market.account.asset;
import com.dyx.market.domain.credit.model.entity.TradeEntity;
import com.dyx.market.domain.credit.model.valobj.TradeNameVO;
import com.dyx.market.domain.credit.model.valobj.TradeTypeVO;
import com.dyx.market.domain.credit.service.ICreditAdjustService;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.time.Clock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

@Service
@ConditionalOnProperty(name="account.assets.storage-enabled",havingValue="true")
public class EntitlementLedger {
    private final JdbcTemplate jdbc;private final IDBRouterStrategy router;private final TransactionTemplate transactions;private final ICreditAdjustService credit;
    private final Clock clock;
    @org.springframework.beans.factory.annotation.Autowired
    public EntitlementLedger(@Qualifier("mysqlDataSource")DataSource source,IDBRouterStrategy router,TransactionTemplate transactions,ICreditAdjustService credit){this(source,router,transactions,credit,Clock.systemUTC());}
    EntitlementLedger(DataSource source,IDBRouterStrategy router,TransactionTemplate transactions,ICreditAdjustService credit,Clock clock){this.jdbc=new JdbcTemplate(source);this.router=router;this.transactions=transactions;this.credit=credit;this.clock=clock;}
    /** Caller already holds the user wallet lock, inside the same transaction. */
    public BigDecimal available(String user,String model,long accepted){expire(user);return jdbc.query("SELECT available_units FROM user_entitlement_batch WHERE user_id=? AND model_id=? AND not_before<=? AND expires_at>? ORDER BY expires_at,batch_id FOR UPDATE",(rs,n)->rs.getBigDecimal(1),user,model,accepted,clock.millis()).stream().reduce(BigDecimal.ZERO,BigDecimal::add);}
    public void hold(String user,String operation,String model,BigDecimal quantity,long accepted){
        BigDecimal remaining=quantity;
        for(var batch:jdbc.queryForList("SELECT batch_id,available_units,expires_at FROM user_entitlement_batch WHERE user_id=? AND model_id=? AND not_before<=? AND expires_at>? AND available_units>0 ORDER BY expires_at,batch_id FOR UPDATE",user,model,accepted,clock.millis())){
            if(remaining.signum()==0)break;BigDecimal taken=remaining.min((BigDecimal)batch.get("available_units"));
            jdbc.update("UPDATE user_entitlement_batch SET available_units=available_units-?,held_units=held_units+? WHERE user_id=? AND batch_id=?",taken,taken,user,batch.get("batch_id"));
            jdbc.update("INSERT INTO entitlement_asset_source (user_id,operation_id,batch_id,held_units,state,expires_at) VALUES (?,?,?,?,'HELD',?)",user,operation,batch.get("batch_id"),taken,batch.get("expires_at"));remaining=remaining.subtract(taken);
        }if(remaining.signum()!=0)throw new IllegalStateException("Entitlement hold changed under the user lock");
    }
    public void finish(String user,String operation,BigDecimal charged){
        BigDecimal remaining=charged;
        for(var source:jdbc.queryForList("SELECT * FROM entitlement_asset_source WHERE user_id=? AND operation_id=? ORDER BY expires_at,batch_id FOR UPDATE",user,operation)){
            if(!"HELD".equals(source.get("state")))throw new IllegalStateException("Entitlement source already settled outside asset owner");
            BigDecimal hold=(BigDecimal)source.get("held_units"),used=remaining.min(hold),released=hold.subtract(used);remaining=remaining.subtract(used);
            boolean expired=((Number)source.get("expires_at")).longValue()<=clock.millis();
            jdbc.update("UPDATE user_entitlement_batch SET held_units=held_units-?,used_units=used_units+?,available_units=available_units+?,expired_units=expired_units+? WHERE user_id=? AND batch_id=? AND held_units>=?",hold,used,expired?BigDecimal.ZERO:released,expired?released:BigDecimal.ZERO,user,source.get("batch_id"),hold);
            jdbc.update("UPDATE entitlement_asset_source SET state='SETTLED',charged_units=? WHERE user_id=? AND operation_id=? AND batch_id=? AND state='HELD'",used,user,operation,source.get("batch_id"));
        }if(remaining.signum()!=0)throw new IllegalStateException("Entitlement charge exceeds original sources");
    }
    public EntitlementReceiptDTO grant(EntitlementGrantDTO r){String hash=fingerprint(r);return DBRouterTemplate.executeOnShard(router,r.getUserId(),()->transactions.execute(tx->{
        lockWallet(r.getUserId());var previous=operation(r.getUserId(),r.getOperationId());if(!previous.isEmpty())return checked(previous.get(0),hash);
        BigDecimal price=AssetCommands.amount(r.getPriceCredit());var wallet=jdbc.queryForMap("SELECT available_amount,account_status FROM user_credit_account WHERE user_id=?",r.getUserId());
        String state=r.getExpiresAt()<=clock.millis()||price.compareTo((BigDecimal)wallet.get("available_amount"))>0||price.signum()>0&&!"open".equals(wallet.get("account_status"))?"REJECTED":"GRANTED";String order=null;
        if("GRANTED".equals(state)){
            if(price.signum()>0)order=DBRouterTemplate.executeOnShard(router,r.getUserId(),()->credit.createOrder(TradeEntity.builder().userId(r.getUserId()).tradeName(TradeNameVO.RESOURCE_PACKAGE).tradeType(TradeTypeVO.REVERSE).amount(price.negate()).outBusinessNo("ep_"+hash.substring(0,40)).build()));
            jdbc.update("INSERT INTO user_entitlement_batch (user_id,batch_id,grant_id,model_id,total_units,available_units,not_before,expires_at,source) VALUES (?,?,?,?,?,?,?,?,?)",r.getUserId(),r.getBatchId(),r.getOperationId(),r.getModel(),r.getUnits(),r.getUnits(),r.getNotBefore(),r.getExpiresAt(),r.getSource());
        }
        Long grantedAt="GRANTED".equals(state)?clock.millis():null;
        jdbc.update("INSERT INTO entitlement_grant_operation (user_id,operation_id,input_hash,state,batch_id,credit_order_id,granted_at) VALUES (?,?,?,?,?,?,?)",r.getUserId(),r.getOperationId(),hash,state,r.getBatchId(),order,grantedAt);return EntitlementReceiptDTO.builder().state(state).batchId(r.getBatchId()).creditOrderId(order).grantedAt(grantedAt).build();
    }));}
    public EntitlementReceiptDTO cancel(EntitlementGrantDTO r){String hash=fingerprint(r);return DBRouterTemplate.executeOnShard(router,r.getUserId(),()->transactions.execute(tx->{lockWallet(r.getUserId());var old=operation(r.getUserId(),r.getOperationId());if(!old.isEmpty())return checked(old.get(0),hash);jdbc.update("INSERT INTO entitlement_grant_operation (user_id,operation_id,input_hash,state,batch_id) VALUES (?,?,?,'CANCELLED',?)",r.getUserId(),r.getOperationId(),hash,r.getBatchId());return EntitlementReceiptDTO.builder().state("CANCELLED").batchId(r.getBatchId()).build();}));}
    public EntitlementReceiptDTO query(String user,String id){AssetCommands.identifier(user,32);AssetCommands.identifier(id,64);return DBRouterTemplate.executeOnShard(router,user,()->{var old=operation(user,id);return old.isEmpty()?EntitlementReceiptDTO.builder().state("NOT_FOUND").build():receipt(old.get(0));});}
    public List<EntitlementBatchDTO> batches(String user){AssetCommands.identifier(user,32);return DBRouterTemplate.executeOnShard(router,user,()->transactions.execute(tx->{lockWallet(user);expire(user);return jdbc.query("SELECT * FROM user_entitlement_batch WHERE user_id=? ORDER BY expires_at,batch_id LIMIT 100",(rs,n)->EntitlementBatchDTO.builder().batchId(rs.getString("batch_id")).model(rs.getString("model_id")).source(rs.getString("source")).total(rs.getBigDecimal("total_units")).available(rs.getBigDecimal("available_units")).held(rs.getBigDecimal("held_units")).used(rs.getBigDecimal("used_units")).expired(rs.getBigDecimal("expired_units")).notBefore(rs.getLong("not_before")).expiresAt(rs.getLong("expires_at")).build(),user);}));}
    private void expire(String user){jdbc.update("UPDATE user_entitlement_batch SET expired_units=expired_units+available_units,available_units=0 WHERE user_id=? AND expires_at<=? AND available_units>0",user,clock.millis());}
    private void lockWallet(String user){jdbc.update("INSERT INTO user_credit_account (user_id,total_amount,available_amount,reserved_amount,account_status) VALUES (?,0,0,0,'open') ON DUPLICATE KEY UPDATE user_id=user_credit_account.user_id",user);jdbc.queryForList("SELECT user_id FROM user_credit_account WHERE user_id=? FOR UPDATE",user);}
    private List<java.util.Map<String,Object>> operation(String user,String id){return jdbc.queryForList("SELECT * FROM entitlement_grant_operation WHERE user_id=? AND operation_id=?",user,id);}
    private static EntitlementReceiptDTO checked(java.util.Map<String,Object> row,String hash){if(!hash.equals(row.get("input_hash")))throw AssetCommands.invalid("权益原操作内容不能改变");return receipt(row);}
    private static EntitlementReceiptDTO receipt(java.util.Map<String,Object> row){return EntitlementReceiptDTO.builder().state((String)row.get("state")).batchId((String)row.get("batch_id")).creditOrderId((String)row.get("credit_order_id")).grantedAt(row.get("granted_at")==null?null:((Number)row.get("granted_at")).longValue()).build();}
    private static String fingerprint(EntitlementGrantDTO r){if(r==null)throw AssetCommands.invalid("权益操作不能为空");AssetCommands.identifier(r.getUserId(),32);AssetCommands.identifier(r.getOperationId(),64);AssetCommands.identifier(r.getBatchId(),64);AssetCommands.identifier(r.getSource(),64);AssetCommands.amount(r.getPriceCredit());
        if(r.getModel()==null||!r.getModel().matches("[A-Za-z0-9._:/-]{1,128}")||AssetCommands.amount(r.getUnits()).signum()==0||r.getNotBefore()<1||r.getExpiresAt()<=r.getNotBefore()||r.getExpiresAt()-r.getNotBefore()>90L*86400000)throw AssetCommands.invalid("权益模型、数量或期限非法");
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.join("|",r.getUserId(),r.getOperationId(),r.getBatchId(),r.getModel(),r.getSource(),AssetCommands.amount(r.getUnits()).toPlainString(),AssetCommands.amount(r.getPriceCredit()).toPlainString(),Long.toString(r.getNotBefore()),Long.toString(r.getExpiresAt())).getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}
    }
}
