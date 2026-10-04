package com.dyx.market.chatbot.provider;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
/** Controlled fixtures never make a network request and never represent a real supplier. */
@Component @Primary
public class RoutingAiProviderAdapter implements AiProviderAdapter {
    public static boolean supportsControlledModel(String model){return Set.of("controlled-success","controlled-rejected","controlled-missing-usage","controlled-unknown","controlled-stream").contains(model);}
    public static final String CONTROLLED_URL="https://controlled.invalid";
    private final DeepSeekProviderAdapter real;private final boolean controlledEnabled;
    public RoutingAiProviderAdapter(DeepSeekProviderAdapter real,@Value("${chatbot.controlled-provider.enabled:false}")boolean enabled){this.real=real;this.controlledEnabled=enabled;}
    public String validateBaseUrl(String url){if(CONTROLLED_URL.equals(url)){if(!controlledEnabled)throw AssetCommands.invalid("受控模拟未启用");return url;}return real.validateBaseUrl(url);}
    public Result generate(Request request){return CONTROLLED_URL.equals(validateBaseUrl(request.baseUrl()))?controlled(request,null):real.generate(request);}
    public Result stream(Request request,Consumer<String> consumer){return CONTROLLED_URL.equals(validateBaseUrl(request.baseUrl()))?controlled(request,consumer):real.stream(request,consumer);}
    private Result controlled(Request request,Consumer<String> chunks){
        if(!supportsControlledModel(request.model()))throw AssetCommands.invalid("未知受控场景");
        if("controlled-rejected".equals(request.model()))throw new ProviderCallException(ProviderCallException.Outcome.REJECTED);
        String id="controlled_"+UUID.randomUUID().toString().replace("-","");String prefix="[受控模拟] ",body="本次响应用于本地合同验收，没有调用真实供应商。";
        if(chunks!=null){chunks.accept(prefix);if("controlled-unknown".equals(request.model()))throw new ProviderCallException(ProviderCallException.Outcome.UNKNOWN);chunks.accept(body);}
        if("controlled-unknown".equals(request.model()))throw new ProviderCallException(ProviderCallException.Outcome.UNKNOWN);
        long input=request.messages().stream().mapToLong(m->m.content().getBytes(StandardCharsets.UTF_8).length+128L).sum()+1024;
        Usage usage="controlled-missing-usage".equals(request.model())?null:new Usage(input,(long)Math.min(64,request.maximumOutputTokens()),0L,0L,"controlled@1");return new Result(id,prefix+body,usage);
    }
}
