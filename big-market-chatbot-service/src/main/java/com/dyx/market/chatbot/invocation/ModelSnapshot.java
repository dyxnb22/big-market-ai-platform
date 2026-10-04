package com.dyx.market.chatbot.invocation;

import com.dyx.market.chatbot.provider.AiProviderAdapter;
import com.dyx.market.trigger.api.support.AssetCommands;
import java.math.BigDecimal;
import java.math.RoundingMode;

/** Immutable accepted model/price/capability facts, without credentials. */
public record ModelSnapshot(String model,String version,String provider,String baseUrl,String secretRef,
        String resourceId,String billingMode,BigDecimal fixedCredit,BigDecimal inputCredit,
        BigDecimal outputCredit,BigDecimal cacheReadCredit,BigDecimal cacheWriteCredit,
        String currency,BigDecimal inputCost,BigDecimal outputCost,BigDecimal cacheReadCost,BigDecimal cacheWriteCost,
        int maximumInputBytes,int maximumInputTokens,int maximumOutputTokens,boolean supportsUsage,boolean supportsStream,
        String protocolVersion,String missingUsagePolicy) {
    public ModelSnapshot {if(missingUsagePolicy==null)missingUsagePolicy="EVIDENCE_THEN_PLATFORM_WAIVER_AFTER_24H";}
    public ModelSnapshot(String model,String version,String provider,String baseUrl,String secretRef,String resourceId,String billingMode,
        BigDecimal fixedCredit,BigDecimal inputCredit,BigDecimal outputCredit,BigDecimal cacheReadCredit,BigDecimal cacheWriteCredit,
        String currency,BigDecimal inputCost,BigDecimal outputCost,BigDecimal cacheReadCost,BigDecimal cacheWriteCost,
        int maximumInputBytes,int maximumInputTokens,int maximumOutputTokens,boolean supportsUsage,boolean supportsStream,String protocolVersion){
        this(model,version,provider,baseUrl,secretRef,resourceId,billingMode,fixedCredit,inputCredit,outputCredit,cacheReadCredit,cacheWriteCredit,currency,inputCost,outputCost,cacheReadCost,cacheWriteCost,maximumInputBytes,maximumInputTokens,maximumOutputTokens,supportsUsage,supportsStream,protocolVersion,"EVIDENCE_THEN_PLATFORM_WAIVER_AFTER_24H");
    }
    private static final BigDecimal MILLION=new BigDecimal("1000000");
    public ModelSnapshot withBaseUrl(String canonical) {
        return new ModelSnapshot(model,version,provider,canonical,secretRef,resourceId,billingMode,fixedCredit,
                inputCredit,outputCredit,cacheReadCredit,cacheWriteCredit,currency,inputCost,outputCost,
                cacheReadCost,cacheWriteCost,maximumInputBytes,maximumInputTokens,maximumOutputTokens,
                supportsUsage,supportsStream,protocolVersion,missingUsagePolicy);
    }
    public BigDecimal maximumCredit(int output) {
        if("FIXED".equals(billingMode)) return AssetCommands.amount(fixedCredit);
        return price(maximumInputTokens,output,0,0,inputCredit.max(cacheReadCredit).max(cacheWriteCredit),outputCredit,BigDecimal.ZERO,BigDecimal.ZERO,RoundingMode.CEILING);
    }
    public BigDecimal maximumCost(int output) {
        return price(maximumInputTokens,output,0,0,inputCost.max(cacheReadCost).max(cacheWriteCost),outputCost,BigDecimal.ZERO,BigDecimal.ZERO,RoundingMode.CEILING);
    }
    public Metered meter(AiProviderAdapter.Usage usage,int outputBound) {
        if(usage==null || usage.inputTokens()==null || usage.outputTokens()==null || usage.cacheReadTokens()==null
                || usage.cacheWriteTokens()==null || !protocolVersion.equals(usage.version())) return null;
        long in=usage.inputTokens(),out=usage.outputTokens(),read=usage.cacheReadTokens(),write=usage.cacheWriteTokens();
        if(in<0 || out<0 || read<0 || write<0 || read>in || write>in-read || in>maximumInputTokens || out>outputBound) return null;
        long ordinary=in-read-write;
        BigDecimal p="FIXED".equals(billingMode)?AssetCommands.amount(fixedCredit):price(ordinary,out,read,write,inputCredit,outputCredit,cacheReadCredit,cacheWriteCredit,RoundingMode.CEILING);
        BigDecimal cost=price(ordinary,out,read,write,inputCost,outputCost,cacheReadCost,cacheWriteCost,RoundingMode.HALF_UP);
        if(p.compareTo(maximumCredit(outputBound))>0 || cost.compareTo(maximumCost(outputBound))>0) return null;
        return new Metered(in,out,read,write,p,cost,currency,usage.version());
    }
    private static BigDecimal price(long in,long out,long read,long write,BigDecimal pi,BigDecimal po,BigDecimal pr,BigDecimal pw,RoundingMode rounding) {
        return pi.multiply(BigDecimal.valueOf(in)).add(po.multiply(BigDecimal.valueOf(out)))
                .add(pr.multiply(BigDecimal.valueOf(read))).add(pw.multiply(BigDecimal.valueOf(write))).divide(MILLION,6,rounding);
    }
    public record Metered(long inputTokens,long outputTokens,long cacheReadTokens,long cacheWriteTokens,
                          BigDecimal credit,BigDecimal cost,String currency,String usageVersion) { }
}
