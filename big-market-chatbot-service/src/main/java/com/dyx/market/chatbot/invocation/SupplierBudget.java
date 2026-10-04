package com.dyx.market.chatbot.invocation;

import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.List;

/** Every logical route to the same physical resource shares this budget and slot owner. */
@Repository
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class SupplierBudget {
    private final JdbcTemplate jdbc;private final TransactionTemplate transactions;
    public SupplierBudget(@Qualifier("aiCatalogDataSource") DataSource source){jdbc=new JdbcTemplate(source);transactions=new TransactionTemplate(new DataSourceTransactionManager(source));}
    public boolean reserve(String invocation,ModelSnapshot model,BigDecimal maximumCost) {
        return Boolean.TRUE.equals(transactions.execute(tx->{
            var rows=jdbc.query("SELECT state FROM supplier_capacity WHERE resource_id=? AND currency=? FOR UPDATE",(rs,n)->rs.getString(1),model.resourceId(),model.currency());
            if(rows.size()!=1) return false;
            var existing=jdbc.query("SELECT state,resource_id,upper_cost FROM supplier_reservation WHERE invocation_id=?",(rs,n)->new Object[]{rs.getString(1),rs.getString(2),rs.getBigDecimal(3)},invocation);
            if(!existing.isEmpty()) {
                Object[] row=existing.get(0);
                if(!model.resourceId().equals(row[1]) || maximumCost.compareTo((BigDecimal)row[2])!=0)throw AssetCommands.invalid("供应商预留内容冲突");
                return "ACTIVE".equals(row[0]);
            }
            if(!"ACTIVE".equals(rows.get(0)))return false;
            int held=jdbc.update("UPDATE supplier_capacity SET held_slots=held_slots+1,held_cost=held_cost+? WHERE resource_id=? AND held_slots<maximum_slots AND used_cost+held_cost+?<=cost_budget",
                    maximumCost,model.resourceId(),maximumCost);
            if(held!=1)return false;
            jdbc.update("INSERT INTO supplier_reservation (invocation_id,resource_id,currency,upper_cost,state) VALUES (?,?,?,?,'ACTIVE')",invocation,model.resourceId(),model.currency(),maximumCost);
            return true;
        }));
    }
    public void finish(String invocation,ModelSnapshot model,BigDecimal cost,BigDecimal upper) {
        transactions.executeWithoutResult(tx->{
            jdbc.query("SELECT resource_id FROM supplier_capacity WHERE resource_id=? FOR UPDATE",(rs,n)->rs.getString(1),model.resourceId());
            var rows=jdbc.query("SELECT state,upper_cost,actual_cost FROM supplier_reservation WHERE invocation_id=? FOR UPDATE",(rs,n)->new Object[]{rs.getString(1),rs.getBigDecimal(2),rs.getBigDecimal(3)},invocation);
            if(rows.isEmpty()) {
                if(cost.signum()!=0)throw new IllegalStateException("Supplier reservation absent");
                // Cancellation wins even when the original reserve RPC/connection resumes late.
                jdbc.update("INSERT INTO supplier_reservation (invocation_id,resource_id,currency,upper_cost,actual_cost,state) VALUES (?,?,?,?,0,'SETTLED')",invocation,model.resourceId(),model.currency(),upper);
                return;
            }
            Object[] row=rows.get(0);
            if("SETTLED".equals(row[0])) { if(cost.compareTo((BigDecimal)row[2])!=0)throw new IllegalStateException("Supplier cost conflict");return; }
            if(cost.signum()<0 || cost.compareTo((BigDecimal)row[1])>0)throw AssetCommands.invalid("供应商成本超过原预留上界");
            if(jdbc.update("UPDATE supplier_capacity SET held_slots=held_slots-1,held_cost=held_cost-?,used_cost=used_cost+? WHERE resource_id=? AND held_slots>0 AND held_cost>=?",
                    row[1],cost,model.resourceId(),row[1])!=1)throw new IllegalStateException("Supplier capacity conflict");
            jdbc.update("UPDATE supplier_reservation SET state='SETTLED',actual_cost=? WHERE invocation_id=?",cost,invocation);
        });
    }
    public void closeUnknown(String invocation,ModelSnapshot model){transactions.executeWithoutResult(tx->{
        jdbc.queryForList("SELECT resource_id FROM supplier_capacity WHERE resource_id=? FOR UPDATE",model.resourceId());var rows=jdbc.queryForList("SELECT state FROM supplier_reservation WHERE invocation_id=? FOR UPDATE",invocation);if(rows.isEmpty())throw new IllegalStateException("Unknown supplier reservation absent");
        if("UNKNOWN_CLOSED".equals(rows.get(0).get("state")))return;if(!"ACTIVE".equals(rows.get(0).get("state")))throw AssetCommands.invalid("已确认成本不能转为未知");
        if(jdbc.update("UPDATE supplier_capacity SET held_slots=held_slots-1 WHERE resource_id=? AND held_slots>0",model.resourceId())!=1)throw new IllegalStateException("Unknown supplier slot mismatch");
        // Retain the original cost ceiling as unknown exposure. It is never reported as zero actual cost.
        jdbc.update("UPDATE supplier_reservation SET state='UNKNOWN_CLOSED' WHERE invocation_id=? AND state='ACTIVE'",invocation);
    });}
}
