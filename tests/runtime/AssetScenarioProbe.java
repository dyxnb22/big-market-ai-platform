import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.dyx.market.trigger.api.IAccountAssetService;
import com.dyx.market.trigger.api.IAccountQuotaService;
import com.dyx.market.trigger.api.IAccountCreditService;
import com.dyx.market.trigger.api.IAccountEntitlementService;
import com.dyx.market.trigger.api.IMarketResourceFeedbackService;
import com.dyx.market.trigger.api.dto.*;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.apache.dubbo.config.ApplicationConfig;
import org.apache.dubbo.config.ReferenceConfig;
import org.apache.dubbo.config.RegistryConfig;
import org.apache.dubbo.rpc.RpcContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Real authenticated Account RPCs. One JVM runs a sequence or concurrent batch. */
public class AssetScenarioProbe {
    private static final List<ReferenceConfig<?>> REFERENCES = new ArrayList<>();
    private static IAccountAssetService assets;
    private static IAccountQuotaService quotas;
    private static IAccountCreditService credit;
    private static IAccountEntitlementService entitlements;
    private static IMarketResourceFeedbackService feedback;
    private static final ApplicationConfig APPLICATION = new ApplicationConfig("isolated-asset-scenario-probe");
    private static <T> T reference(Class<T> type) {
        ReferenceConfig<T> ref = new ReferenceConfig<>();
        ref.setApplication(APPLICATION); ref.setRegistry(new RegistryConfig("N/A")); ref.setInterface(type);
        String host=type==IMarketResourceFeedbackService.class?System.getenv("PROBE_MARKET_IP"):System.getenv("PROBE_ACCOUNT_IP");
        ref.setVersion("1.0"); ref.setUrl("dubbo://" + host + ":20880/" + type.getName());
        ref.setTimeout(10000); ref.setRetries(0); ref.setCheck(false); REFERENCES.add(ref); return ref.get();
    }
    private static Object execute(JSONObject command) {
        RpcContext.getClientAttachment().setAttachment("internalRpcToken",System.getenv("APP_INTERNAL_RPC_TOKEN"));
        try {
            JSONObject body=command.getJSONObject("body");
            AssetReserveRequestDTO original=body==null?null:body.toJavaObject(AssetReserveRequestDTO.class);
            String user=command.getString("userId"), operation=command.getString("operationId");
            return switch(command.getString("action")) {
                case "quotaDecrement" -> quotas.decrementQuota(body.toJavaObject(AccountQuotaDecrementRequestDTO.class));
                case "quotaRollback" -> quotas.rollbackQuota(body.toJavaObject(AccountQuotaRollbackRequestDTO.class));
                case "quotaBalance" -> quotas.queryActivityAccountEntity(command.getLong("activityId"),user);
                case "reserve" -> assets.reserve(original);
                case "cancel" -> assets.cancel(original);
                case "activate" -> assets.activate(original.getUserId(),original.getOperationId(),AssetCommands.fingerprint(original));
                case "finish" -> {
                    AssetFinishRequestDTO finish=command.getJSONObject("finish").toJavaObject(AssetFinishRequestDTO.class);
                    finish.setUserId(original.getUserId()); finish.setOperationId(original.getOperationId());
                    finish.setInputHash(AssetCommands.fingerprint(original)); yield assets.finish(finish);
                }
                case "query" -> assets.query(user,operation);
                case "balance" -> assets.balance(user);
                case "sign" -> assets.signGameCredit(user);
                case "keyUsage" -> assets.keyUsage(user,command.getString("keyId"));
                case "expire" -> assets.expireReady(command.getIntValue("database"),100);
                case "legacyDebit" -> credit.createOrder(command.getJSONObject("body").toJavaObject(CreditTradeRequestDTO.class));
                case "grantEntitlement" -> entitlements.grant(command.getJSONObject("body").toJavaObject(EntitlementGrantDTO.class));
                case "cancelEntitlement" -> entitlements.cancel(command.getJSONObject("body").toJavaObject(EntitlementGrantDTO.class));
                case "batches" -> entitlements.batches(user);
                case "feedbackReserve" -> feedback.reserve(body.toJavaObject(ResourceFeedbackRequestDTO.class));
                case "feedbackCancel" -> feedback.cancel(body.toJavaObject(ResourceFeedbackRequestDTO.class));
                case "feedbackConfirm" -> feedback.confirm(user,operation);
                case "parallel" -> {
                    var pool=Executors.newFixedThreadPool(Math.min(16,command.getJSONArray("commands").size()));
                    try {
                        var futures=new ArrayList<java.util.concurrent.Future<Object>>();
                        for(Object item:command.getJSONArray("commands"))futures.add(pool.submit(()->execute((JSONObject)item)));
                        var results=new ArrayList<Object>();for(var f:futures)results.add(f.get(20,TimeUnit.SECONDS));yield results;
                    } finally {pool.shutdownNow();}
                }
                default -> throw new IllegalArgumentException("Unsupported asset probe action");
            };
        } catch(Exception e) {
            // Credentials, business input and transport exception strings never enter evidence.
            return Map.of("probeFailure",e.getClass().getSimpleName());
        } finally {RpcContext.getClientAttachment().clearAttachments();}
    }
    public static void main(String[] args) {
        APPLICATION.setQosEnable(false);
        try {
            assets=reference(IAccountAssetService.class);credit=reference(IAccountCreditService.class);
            quotas=reference(IAccountQuotaService.class);
            entitlements=reference(IAccountEntitlementService.class);
            if(System.getenv("PROBE_MARKET_IP")!=null)feedback=reference(IMarketResourceFeedbackService.class);
            JSONArray commands=JSON.parseArray(System.getenv("PROBE_COMMANDS"));var results=new ArrayList<Object>();
            for(Object item:commands)results.add(execute((JSONObject)item));
            System.out.println("RESULT " + JSON.toJSONString(results));
        } finally {for(var ref:REFERENCES)ref.destroy();}
    }
}
