import com.alibaba.fastjson.JSON;
import com.alibaba.fastjson.JSONArray;
import com.alibaba.fastjson.JSONObject;
import com.dyx.market.trigger.api.IAccountRewardGrantService;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import org.apache.dubbo.config.ApplicationConfig;
import org.apache.dubbo.config.ReferenceConfig;
import org.apache.dubbo.config.RegistryConfig;
import org.apache.dubbo.rpc.RpcContext;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Actual authenticated account receipts; only explicitly supplied isolated fixture commands. */
public class RewardReceiptProbe {
    public static void main(String[] args) {
        ApplicationConfig app = new ApplicationConfig("isolated-reward-receipt-probe");
        app.setQosEnable(false);
        ReferenceConfig<IAccountRewardGrantService> ref = new ReferenceConfig<>();
        ref.setApplication(app); ref.setRegistry(new RegistryConfig("N/A"));
        ref.setInterface(IAccountRewardGrantService.class); ref.setVersion("1.0");
        ref.setUrl("dubbo://" + System.getenv("PROBE_ACCOUNT_IP") + ":20880/" + IAccountRewardGrantService.class.getName());
        ref.setTimeout(10000); ref.setRetries(0); ref.setCheck(false);
        try {
            var service = ref.get();
            JSONArray commands = JSON.parseArray(System.getenv("PROBE_COMMANDS"));
            List<Object> results = new ArrayList<>();
            for (Object item : commands) {
                JSONObject command = (JSONObject)item;
                RpcContext.getClientAttachment().setAttachment("internalRpcToken", System.getenv("APP_INTERNAL_RPC_TOKEN"));
                try {
                    var request = command.getJSONObject("body").toJavaObject(CreditRewardGrantRequestDTO.class);
                    results.add(switch (command.getString("action")) {
                        case "query" -> service.query(request.getUserId(), request.getOperationId());
                        case "grant" -> service.grant(request);
                        case "cancel" -> service.cancel(request);
                        default -> throw new IllegalArgumentException("Unsupported isolated reward command");
                    });
                } catch (Exception error) {
                    // No transport strings, credentials or private environment values enter evidence.
                    results.add(Map.of("probeFailure", error.getClass().getSimpleName()));
                } finally { RpcContext.getClientAttachment().clearAttachments(); }
            }
            System.out.println("RESULT " + JSON.toJSONString(results));
        } finally { ref.destroy(); }
    }
}
