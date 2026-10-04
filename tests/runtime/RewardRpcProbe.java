import com.dyx.market.trigger.api.IAccountRewardGrantService;
import com.dyx.market.trigger.api.IMarketRewardFulfillmentService;
import org.apache.dubbo.config.ApplicationConfig;
import org.apache.dubbo.config.ReferenceConfig;
import org.apache.dubbo.config.RegistryConfig;
import org.apache.dubbo.rpc.RpcContext;

/** Calls live providers directly to prove secure filtering before business execution. */
public class RewardRpcProbe {
    private static <T> ReferenceConfig<T> reference(Class<T> type, String host) {
        ReferenceConfig<T> ref = new ReferenceConfig<>();
        ApplicationConfig app = new ApplicationConfig("isolated-reward-security-probe");
        app.setQosEnable(false);
        ref.setApplication(app);
        ref.setRegistry(new RegistryConfig("N/A"));
        ref.setInterface(type);
        ref.setVersion("1.0");
        ref.setUrl("dubbo://" + host + ":20880/" + type.getName());
        ref.setTimeout(5000);
        ref.setRetries(0);
        ref.setCheck(false);
        return ref;
    }
    private static void token(String value) {
        RpcContext.getClientAttachment().clearAttachments();
        if (value != null) RpcContext.getClientAttachment().setAttachment("internalRpcToken", value);
    }
    private static void rejected(Runnable invoke, String label) {
        try {
            invoke.run();
        } catch (RuntimeException failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause.getMessage() != null && cause.getMessage().contains("Internal RPC auth failed")) {
                    System.out.println("PASS " + label);
                    return;
                }
            }
            throw new AssertionError("RPC failed for a reason other than authentication: " + label, failure);
        }
        throw new AssertionError("Unauthorized RPC was accepted: " + label);
    }
    public static void main(String[] args) {
        ReferenceConfig<IAccountRewardGrantService> a = reference(IAccountRewardGrantService.class, System.getenv("PROBE_ACCOUNT_IP"));
        ReferenceConfig<IMarketRewardFulfillmentService> m = reference(IMarketRewardFulfillmentService.class, System.getenv("PROBE_MARKET_IP"));
        try {
            var account = a.get(); var market = m.get();
            token(null); rejected(() -> account.query("xiaofuge", "verify-security-probe"), "account reward RPC rejects absent token");
            token("forged-probe-token"); rejected(() -> account.query("xiaofuge", "verify-security-probe"), "account reward RPC rejects forged token");
            token(null); rejected(() -> market.prepareGrant("xiaofuge", "bad", "bad"), "market reward RPC rejects absent token");
            token("forged-probe-token"); rejected(() -> market.prepareGrant("xiaofuge", "bad", "bad"), "market reward RPC rejects forged token");
            token(System.getenv("APP_INTERNAL_RPC_TOKEN"));
            var receipt = account.query("xiaofuge", "verify-security-probe");
            if (!"0000".equals(receipt.getCode()) || !"NOT_FOUND".equals(receipt.getData().getState()))
                throw new AssertionError("Valid credential did not reach account query");
            System.out.println("PASS correct token reaches real account reward receipt query");
            token(System.getenv("APP_INTERNAL_RPC_TOKEN"));
            var response = market.prepareGrant("xiaofuge", "bad", "bad");
            if (!"0002".equals(response.getCode())) throw new AssertionError("Valid token did not reach market validation");
            System.out.println("PASS correct token reaches real market reward validation");
        } finally { token(null); a.destroy(); m.destroy(); }
    }
}
