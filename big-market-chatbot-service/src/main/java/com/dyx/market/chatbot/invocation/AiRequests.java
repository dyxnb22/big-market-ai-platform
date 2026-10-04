package com.dyx.market.chatbot.invocation;

import com.dyx.market.chatbot.provider.AiProviderAdapter.Message;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;

public final class AiRequests {
    public record Invoke(String requestId,String model,List<Message> messages,int maximumOutputTokens,boolean stream,String priceVersion,boolean useEntitlements,boolean allowCreditFallback) {
        public Invoke(String requestId,String model,List<Message> messages,int maximumOutputTokens,boolean stream,String priceVersion){this(requestId,model,messages,maximumOutputTokens,stream,priceVersion,false,false);}
    }
    private AiRequests() { }
    public static String fingerprint(Invoke r,ObjectMapper json) {
        if(r==null)throw AssetCommands.invalid("模型请求不能为空");
        AssetCommands.identifier(r.requestId(),64);
        if(r.model()==null || !r.model().matches("[A-Za-z0-9._:/-]{1,128}") || r.messages()==null
                || r.messages().isEmpty() || r.messages().size()>32 || r.maximumOutputTokens()<1 || r.maximumOutputTokens()>8192)
            throw AssetCommands.invalid("模型、上下文或输出上限非法");
        int bytes=0;
        for(Message m:r.messages()) {
            if(m==null || m.role()==null || !Set.of("system","user","assistant").contains(m.role())
                    || m.content()==null || m.content().isBlank())throw AssetCommands.invalid("消息角色或内容非法");
            bytes+=m.content().getBytes(StandardCharsets.UTF_8).length;
            if(bytes>131072)throw AssetCommands.invalid("上下文超过平台输入上限");
        }
        if(!"user".equals(r.messages().get(r.messages().size()-1).role()))throw AssetCommands.invalid("最后一条消息须由用户发送");
        return contentHash(r,json);
    }
    /** Same immutable content hash is used when fencing a request before model admission. */
    public static String contentHash(Invoke r,ObjectMapper json) {
        try {com.fasterxml.jackson.databind.node.ObjectNode canonical=json.valueToTree(r);if(!r.useEntitlements()&&!r.allowCreditFallback()){canonical.remove("useEntitlements");canonical.remove("allowCreditFallback");}return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(canonical)));}
        catch(Exception e){throw new IllegalStateException("Cannot encode AI request",e);}
    }
    public static void forModel(Invoke r,ModelSnapshot model) {
        if(!model.version().equals(r.priceVersion()))throw AssetCommands.invalid("模型价格已变化，请重新查询并确认报价");
        long bytes=r.messages().stream().mapToLong(m->m.content().getBytes(StandardCharsets.UTF_8).length).sum();
        long tokenBound=bytes+128L*r.messages().size()+1024L;
        if(bytes>model.maximumInputBytes() || tokenBound>model.maximumInputTokens() || r.maximumOutputTokens()>model.maximumOutputTokens()
                || (r.stream() && !model.supportsStream()))throw AssetCommands.invalid("请求超过该模型声明的输入、输出或流式能力");
    }
}
