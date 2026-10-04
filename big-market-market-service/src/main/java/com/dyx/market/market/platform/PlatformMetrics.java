package com.dyx.market.market.platform;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
@Service
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class PlatformMetrics {
    private static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");private static final int MINIMUM=10,LIMIT=10000;
    private final PlatformStore store;
    public PlatformMetrics(PlatformStore store){this.store=store;}
    private static final class User {long first=Long.MAX_VALUE;final Set<LocalDate> days=new HashSet<>();}
    public Object report(long from,long until,String channel,String campaign,boolean publicView){
        if(from<1||until<=from||until-from>90L*86400000||until>System.currentTimeMillis()+30000)throw AssetCommands.invalid("统计窗口须为过去不超过90天的区间");if(channel!=null){AssetCommands.identifier(channel,64);AssetCommands.identifier(campaign,64);}
        List<Map<String,Object>> registrations=store.central(()->store.jdbc.queryForList("SELECT r.user_id,r.registered_at,a.channel_id,a.campaign_id FROM auth_registration_fact r LEFT JOIN user_attribution a ON a.user_id=r.user_id WHERE r.registered_at>=? AND r.registered_at<? ORDER BY r.registered_at LIMIT ?",from,until,LIMIT+1));
        Set<String> allowed=channel==null?null:new HashSet<>(store.central(()->store.jdbc.query("SELECT user_id FROM user_attribution WHERE channel_id=? AND campaign_id=?",(rs,n)->rs.getString(1),channel,campaign)));
        Map<String,User> users=new HashMap<>();Map<String,String> realAttempts=new HashMap<>();boolean truncated=registrations.size()>LIMIT;
        for(int db=1;db<=2;db++){
            final int database=db;
            var bills=DBRouterTemplate.executeOnDb(store.router(),database,()->store.jdbc.queryForList("SELECT i.user_id,i.invocation_id,i.state,i.settled_at,i.accepted_at,i.result_json IS NOT NULL AS has_result,JSON_UNQUOTE(JSON_EXTRACT(i.model_snapshot,'$.provider')) AS provider,a.state AS asset_state FROM ai_invocation i LEFT JOIN asset_reservation a ON a.user_id=i.user_id AND a.operation_id=i.invocation_id WHERE i.accepted_at<? ORDER BY i.accepted_at LIMIT ?",until,LIMIT+1));truncated|=bills.size()>LIMIT;
            for(var bill:bills){String user=(String)bill.get("user_id");if(!"deepseek".equals(bill.get("provider"))||allowed!=null&&!allowed.contains(user))continue;
                if(PlatformStore.number(bill,"accepted_at")>=from)realAttempts.put((String)bill.get("invocation_id"),user);
                long settled=PlatformStore.number(bill,"settled_at");if(settled<=0||settled>=until||!"SETTLED".equals(bill.get("asset_state"))||!Set.of("SETTLED","WAIVED").contains(bill.get("state"))||!truth(bill.get("has_result")))continue;
                User record=users.computeIfAbsent(user,k->new User());record.first=Math.min(record.first,settled);record.days.add(day(settled));
            }
            var tools=DBRouterTemplate.executeOnDb(store.router(),database,()->store.jdbc.queryForList("SELECT t.user_id,t.state,t.settled_at,t.accepted_at,JSON_UNQUOTE(JSON_EXTRACT(t.model_snapshot,'$.provider')) AS provider,s.invocation_id,s.state AS step_state FROM ai_tool_task t JOIN ai_tool_step s ON s.user_id=t.user_id AND s.task_id=t.task_id WHERE t.accepted_at<? ORDER BY t.accepted_at LIMIT ?",until,LIMIT+1));truncated|=tools.size()>LIMIT;
            for(var tool:tools){String user=(String)tool.get("user_id");if(!"deepseek".equals(tool.get("provider"))||allowed!=null&&!allowed.contains(user))continue;if(PlatformStore.number(tool,"accepted_at")>=from&& !"PLANNED".equals(tool.get("step_state")))realAttempts.put((String)tool.get("invocation_id"),user);
                if("COMPLETED".equals(tool.get("state"))&&tool.get("settled_at")!=null&&PlatformStore.number(tool,"settled_at")<until){long settled=PlatformStore.number(tool,"settled_at");User record=users.computeIfAbsent(user,k->new User());record.first=Math.min(record.first,settled);record.days.add(day(settled));}}
        }
        Set<String> activatedCohort=new HashSet<>();int d7Denominator=0,d7Users=0;for(var entry:users.entrySet()){var user=entry.getValue();if(user.first<from)continue;activatedCohort.add(entry.getKey());LocalDate observed=user.days.stream().min(LocalDate::compareTo).orElseThrow().plusDays(7);if(observed.plusDays(1).atStartOfDay(ZONE).toInstant().toEpochMilli()<=until){d7Denominator++;if(user.days.contains(observed))d7Users++;}}int activated=activatedCohort.size();
        int registrationDenominator=0,registrationActivated=0,elapsedSamples=0;long elapsedTotal=0;
        for(var registration:registrations){String id=(String)registration.get("user_id");if(allowed!=null&&!allowed.contains(id))continue;long registered=PlatformStore.number(registration,"registered_at");var first=users.get(id);
            if(registered+7L*86400000<=until){registrationDenominator++;if(first!=null&&first.first>=registered&&first.first<registered+7L*86400000)registrationActivated++;}
            if(first!=null&&first.first>=registered){elapsedSamples++;elapsedTotal+=first.first-registered;}}
        List<Map<String,Object>> resources=store.central(()->store.jdbc.queryForList("SELECT invocation_id,currency,state,upper_cost,actual_cost,create_time FROM supplier_reservation WHERE create_time>=? AND create_time<? ORDER BY create_time LIMIT ?",new java.sql.Timestamp(from),new java.sql.Timestamp(until),LIMIT*2+1));truncated|=resources.size()>LIMIT*2;
        Map<String,Map<String,Object>> costs=new TreeMap<>();for(var resource:resources){String owner=realAttempts.get(resource.get("invocation_id"));if(owner==null)continue;
            String currency=(String)resource.get("currency");var sum=costs.computeIfAbsent(currency,k->{Map<String,Object> v=new LinkedHashMap<>();v.put("currency",k);v.put("confirmedCost",BigDecimal.ZERO);v.put("confirmedAttempts",0);v.put("unknownAttempts",0);v.put("unknownCeiling",BigDecimal.ZERO);v.put("oldestUnknownAt",null);v.put("activatedCohortConfirmedCost",BigDecimal.ZERO);v.put("activatedCohortConfirmedAttempts",0);v.put("activatedCohortUnknownAttempts",0);v.put("activatedCohortUnknownCeiling",BigDecimal.ZERO);return v;});
            BigDecimal actual=(BigDecimal)resource.get("actual_cost");if(actual!=null){sum.put("confirmedCost",((BigDecimal)sum.get("confirmedCost")).add(actual));sum.put("confirmedAttempts",(int)sum.get("confirmedAttempts")+1);if(activatedCohort.contains(owner)){sum.put("activatedCohortConfirmedCost",((BigDecimal)sum.get("activatedCohortConfirmedCost")).add(actual));sum.put("activatedCohortConfirmedAttempts",(int)sum.get("activatedCohortConfirmedAttempts")+1);}}else{sum.put("unknownAttempts",(int)sum.get("unknownAttempts")+1);sum.put("unknownCeiling",((BigDecimal)sum.get("unknownCeiling")).add((BigDecimal)resource.get("upper_cost")));long created=timestamp(resource.get("create_time"));if(sum.get("oldestUnknownAt")==null||(long)sum.get("oldestUnknownAt")>created)sum.put("oldestUnknownAt",created);if(activatedCohort.contains(owner)){sum.put("activatedCohortUnknownAttempts",(int)sum.get("activatedCohortUnknownAttempts")+1);sum.put("activatedCohortUnknownCeiling",((BigDecimal)sum.get("activatedCohortUnknownCeiling")).add((BigDecimal)resource.get("upper_cost")));}}}
        boolean sufficient=!truncated&&activated>=MINIMUM;
        for(var cost:costs.values()){cost.put("costPerActivatedUser",sufficient?((BigDecimal)cost.get("activatedCohortConfirmedCost")).divide(BigDecimal.valueOf(activated),6,java.math.RoundingMode.HALF_UP):null);if(publicView&&!sufficient){cost.put("confirmedCost",null);cost.put("unknownCeiling",null);cost.put("activatedCohortConfirmedCost",null);cost.put("activatedCohortUnknownCeiling",null);}}
        Map<String,Object> result=new LinkedHashMap<>();result.put("contractVersion",2);result.put("siteZone",ZONE.getId());result.put("from",from);result.put("until",until);result.put("updatedAt",System.currentTimeMillis());result.put("minimumSamples",MINIMUM);result.put("samples",activated);result.put("state",truncated?"DATA_LIMIT_REACHED":sufficient?"AVAILABLE":"INSUFFICIENT_SAMPLES");
        result.put("activatedUsers",sufficient||!publicView&&!truncated?activated:null);result.put("registrationCohortSamples",registrationDenominator);result.put("registration7dActivationRate",!truncated&&registrationDenominator>=MINIMUM?ratio(registrationActivated,registrationDenominator):null);result.put("d7CohortSamples",d7Denominator);result.put("d7UseRetentionRate",!truncated&&d7Denominator>=MINIMUM?ratio(d7Users,d7Denominator):null);result.put("firstSuccessElapsedSamples",elapsedSamples);result.put("firstSuccessMeanMilliseconds",!truncated&&elapsedSamples>=MINIMUM?elapsedTotal/elapsedSamples:null);result.put("supplierCosts",costs.values());result.put("costCoverage","shared AI and tool supplier attempts; legacy remote costs were not collected");
        result.put("budgetedRewardCredit",publicView&&!sufficient?null:store.central(()->store.jdbc.queryForObject("SELECT COALESCE(SUM(reward_credit),0) FROM reward_budget_reservation WHERE state='USED' AND update_time>=? AND update_time<?",BigDecimal.class,new java.sql.Timestamp(from),new java.sql.Timestamp(until))));
        result.put("support",store.central(()->Map.of("confirmedGrants",store.jdbc.queryForObject("SELECT COUNT(*) FROM resource_exchange WHERE kind='SUPPORT' AND state='GRANTED' AND COALESCE(granted_at,grant_confirmed_at)>=? AND COALESCE(granted_at,grant_confirmed_at)<?",Integer.class,from,until),"acceptedContributions",store.jdbc.queryForObject("SELECT COUNT(*) FROM user_contribution WHERE state='ACCEPTED' AND reviewed_at>=? AND reviewed_at<?",Integer.class,from,until),"verifiedReuseUsers",store.jdbc.queryForObject("SELECT COUNT(DISTINCT user_id) FROM contribution_reuse WHERE state='VERIFIED' AND reviewed_at>=? AND reviewed_at<?",Integer.class,from,until))));
        result.put("costPerActivatedUserBasis","confirmed window costs of users whose first successful real use settled within [from,until), divided by those same users; unknown costs are reported separately");
        result.put("notes",List.of("P 奖励发行与供应商货币成本分别统计，币种不合并","容量报价与资源包名额为估算；实际使用仍受已发布预算和并发约束","缺失用量及争议处理保留未知成本上界，不计为已确认零成本","全窗口供应商成本包含老用户；激活成本只使用同一批新激活用户的窗口内已确认成本"));return result;
    }
    private static LocalDate day(long time){return Instant.ofEpochMilli(time).atZone(ZONE).toLocalDate();}
    private static long timestamp(Object value){if(value instanceof java.util.Date date)return date.getTime();if(value instanceof java.time.LocalDateTime date)return date.atZone(ZONE).toInstant().toEpochMilli();throw new IllegalStateException("Unsupported database timestamp");}
    private static boolean truth(Object value){return Boolean.TRUE.equals(value)||value instanceof Number n&&n.intValue()!=0;}
    private static BigDecimal ratio(int numerator,int denominator){return BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(denominator),6,java.math.RoundingMode.HALF_UP);}
}
