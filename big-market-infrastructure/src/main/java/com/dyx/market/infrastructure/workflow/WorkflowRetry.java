package com.dyx.market.infrastructure.workflow;
import org.springframework.jdbc.core.JdbcTemplate;
/** Eight bounded recovery failures, exponential delay and an explicit manual queue. */
public final class WorkflowRetry {
    private final JdbcTemplate jdbc;
    public WorkflowRetry(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public boolean allowed(String owner,String id){var rows=jdbc.queryForList("SELECT attempts,next_at,manual_pending FROM workflow_recovery WHERE recovery_owner=? AND object_id=?",owner,id);if(rows.isEmpty())return true;var row=rows.get(0);return ((Number)row.get("attempts")).intValue()<8&&!Boolean.TRUE.equals(row.get("manual_pending"))&&((Number)row.get("next_at")).longValue()<=System.currentTimeMillis();}
    public void failed(String owner,String id,String code){var rows=jdbc.queryForList("SELECT attempts FROM workflow_recovery WHERE recovery_owner=? AND object_id=?",owner,id);int attempts=rows.isEmpty()?0:((Number)rows.get(0).get("attempts")).intValue();long next=System.currentTimeMillis()+Math.min(1800000L,30000L*(1L<<Math.min(attempts,6)));
        jdbc.update("INSERT INTO workflow_recovery (recovery_owner,object_id,attempts,next_at,last_error) VALUES (?,?,1,?,?) ON DUPLICATE KEY UPDATE manual_pending=CASE WHEN attempts>=7 THEN true ELSE manual_pending END,next_at=VALUES(next_at),last_error=VALUES(last_error),attempts=LEAST(8,attempts+1)",owner,id,next,code);
    }
    public void manual(String owner,String id,String code){jdbc.update("INSERT INTO workflow_recovery (recovery_owner,object_id,manual_pending,last_error) VALUES (?,?,true,?) ON DUPLICATE KEY UPDATE manual_pending=true,last_error=VALUES(last_error)",owner,id,code);}
    public void complete(String owner,String id){jdbc.update("DELETE FROM workflow_recovery WHERE recovery_owner=? AND object_id=?",owner,id);}
    public static String filter(String owner,String idColumn){if(!owner.matches("[A-Z_]{1,32}")||!idColumn.matches("[a-z_]+(?:\\.[a-z_]+)?"))throw new IllegalArgumentException("Invalid recovery owner");return " NOT EXISTS (SELECT 1 FROM workflow_recovery wr WHERE wr.recovery_owner='"+owner+"' AND wr.object_id="+idColumn+" AND (wr.manual_pending=true OR wr.attempts>=8 OR wr.next_at>"+System.currentTimeMillis()+")) ";}
}
