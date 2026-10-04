import com.dyx.market.trigger.api.IAccountRewardGrantService;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import org.apache.dubbo.config.ApplicationConfig;
import org.apache.dubbo.config.ReferenceConfig;
import org.apache.dubbo.config.RegistryConfig;
import org.apache.dubbo.rpc.RpcContext;

import java.math.BigDecimal;

/** Uses the real authenticated account contract for isolated fixtures and late-command checks. */
public class RewardScenarioProbe {
    public static void main(String[] args) {
        ReferenceConfig<IAccountRewardGrantService> ref = new ReferenceConfig<>();
        ApplicationConfig app = new ApplicationConfig("isolated-reward-scenario-probe");
        app.setQosEnable(false); ref.setApplication(app); ref.setRegistry(new RegistryConfig("N/A"));
        ref.setInterface(IAccountRewardGrantService.class); ref.setVersion("1.0");
        ref.setUrl("dubbo://" + System.getenv("PROBE_ACCOUNT_IP") + ":20880/" + IAccountRewardGrantService.class.getName());
        ref.setTimeout(5000); ref.setRetries(0); ref.setCheck(false);
        try {
            var service = ref.get();
            var request = CreditRewardGrantRequestDTO.builder().userId(System.getenv("PROBE_USER_ID"))
                    .operationId(System.getenv("PROBE_OPERATION_ID")).outBusinessNo(System.getenv("PROBE_SOURCE"))
                    .amount(new BigDecimal(System.getenv("PROBE_AMOUNT"))).tradeName(System.getenv("PROBE_TRADE_NAME"))
                    .eligibleHoldingBelow(System.getenv("PROBE_THRESHOLD") == null ? null
                            : new BigDecimal(System.getenv("PROBE_THRESHOLD"))).build();
            RpcContext.getClientAttachment().setAttachment("internalRpcToken", System.getenv("APP_INTERNAL_RPC_TOKEN"));
            var result = "cancel".equals(System.getenv("PROBE_ACTION")) ? service.cancel(request) : service.grant(request);
            if (!"0000".equals(result.getCode()) || result.getData() == null)
                throw new AssertionError("Real account scenario response: " + result.getCode() + " " + result.getInfo());
            System.out.println("RESULT " + result.getData().getState());
        } finally { RpcContext.getClientAttachment().clearAttachments(); ref.destroy(); }
    }
}
