package com.dyx.market.chatbot.invocation;
import com.dyx.market.trigger.api.IMarketResourceFeedbackService;
import com.dyx.market.trigger.api.dto.ResourceFeedbackRequestDTO;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.stereotype.Component;
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
public class FeedbackGateway {
    @DubboReference(version="1.0",check=false,retries=0,timeout=5000)private IMarketResourceFeedbackService rpc;
    public boolean reserve(InvocationRepository.Invocation i){var r=request(i);return r==null||confirmed(rpc.reserve(r));}
    public void cancel(InvocationRepository.Invocation i){var r=request(i);if(r!=null)confirmed(rpc.cancel(r));}
    public void finish(InvocationRepository.Invocation i){if(request(i)!=null)confirmed(rpc.confirm(i.user(),i.id()));}
    private static boolean confirmed(com.dyx.market.trigger.api.response.Response<Boolean> r){if(r==null||!"0000".equals(r.getCode())||r.getData()==null)throw new IllegalStateException("Resource feedback owner has not confirmed");return r.getData();}
    private static ResourceFeedbackRequestDTO request(InvocationRepository.Invocation i){if(i.model().secretRef()==null||!i.model().secretRef().startsWith("resource:"))return null;
        return ResourceFeedbackRequestDTO.builder().invocationId(i.id()).userId(i.user()).resourceId(i.model().secretRef().substring(9)).maximumTokens((long)i.model().maximumInputTokens()+i.request().maximumOutputTokens()).acceptedAt(i.acceptedAt()).build();}
}
