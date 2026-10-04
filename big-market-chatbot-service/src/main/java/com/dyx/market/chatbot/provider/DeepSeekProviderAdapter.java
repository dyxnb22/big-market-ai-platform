package com.dyx.market.chatbot.provider;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import com.dyx.market.types.security.SupplierResourceIdentity;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

import java.net.URI;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

@Component
public class DeepSeekProviderAdapter implements AiProviderAdapter {
    private final WebClient client;
    private final String allowedHosts;
    private final Duration requestDeadline;
    private final com.fasterxml.jackson.databind.ObjectMapper json=new com.fasterxml.jackson.databind.ObjectMapper();

    public DeepSeekProviderAdapter(@Qualifier("aiProviderWebClient") WebClient client,
            @Value("${chatbot.remote.allowed-hosts:api.deepseek.com}") String allowedHosts,
            @Value("${chatbot.remote.response-timeout-seconds:30}") int seconds) {
        this.client = client;
        this.allowedHosts = allowedHosts;
        this.requestDeadline = Duration.ofSeconds(seconds + 10L);
    }

    @Override public String validateBaseUrl(String baseUrl) {
        try {
            String canonical = SupplierResourceIdentity.canonicalBaseUrl(baseUrl);
            URI uri = URI.create(canonical);
            String host = uri.getHost();
            if (allowedHosts == null || Arrays.stream(allowedHosts.split(","))
                        .map(String::trim).noneMatch(host::equalsIgnoreCase)) throw new IllegalArgumentException();
            return canonical;
        } catch (Exception e) {
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "远程 AI 地址不在 HTTPS 允许列表中");
        }
    }

    @Override public Result generate(Request request) {
        String url = validateBaseUrl(request.baseUrl()) + "/v1/chat/completions";
        if (request.apiKey() == null || request.apiKey().isBlank() || request.model() == null
                || request.model().isBlank() || request.messages() == null || request.messages().isEmpty()
                || request.maximumOutputTokens() < 1 || request.maximumOutputTokens() > 8192)
            throw new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), "模型请求参数非法");
        Completion response;
        try {
            response = client.post().uri(url).contentType(MediaType.APPLICATION_JSON)
                    .headers(headers -> headers.setBearerAuth(request.apiKey()))
                    .bodyValue(new CompletionRequest(request.model(), request.messages(), false, request.maximumOutputTokens(),new Thinking("disabled")))
                    .exchangeToMono(http -> {
                        if (http.statusCode().is2xxSuccessful()) return http.bodyToMono(Completion.class);
                        int status = http.statusCode().value();
                        var outcome = status == 400 || status == 401 || status == 402 || status == 403 || status == 404 || status == 422
                                ? ProviderCallException.Outcome.REJECTED : ProviderCallException.Outcome.UNKNOWN;
                        return http.releaseBody().then(Mono.error(new ProviderCallException(outcome)));
                    }).block(requestDeadline);
        } catch (ProviderCallException e) { throw e;
        } catch (Exception e) { throw new ProviderCallException(ProviderCallException.Outcome.UNKNOWN); }
        if (response == null || response.choices() == null || response.choices().isEmpty()
                || response.choices().get(0).message() == null || response.choices().get(0).message().content() == null
                || response.choices().get(0).message().content().isBlank()
                || response.choices().get(0).message().content().getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAXIMUM_ANSWER_BYTES)
            throw new ProviderCallException(ProviderCallException.Outcome.UNKNOWN);
        Metering metering = response.usage();
        Usage usage = normalize(metering);
        return new Result(response.id(), response.choices().get(0).message().content(), usage);
    }

    @Override public Result stream(Request request,java.util.function.Consumer<String> chunks) {
        String url=validateBaseUrl(request.baseUrl())+"/v1/chat/completions";
        StringBuilder answer=new StringBuilder();
        java.util.concurrent.atomic.AtomicLong answerBytes=new java.util.concurrent.atomic.AtomicLong();
        java.util.concurrent.atomic.AtomicReference<String> id=new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Usage> usage=new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean done=new java.util.concurrent.atomic.AtomicBoolean();
        try {
            client.post().uri(url).contentType(MediaType.APPLICATION_JSON).accept(MediaType.TEXT_EVENT_STREAM)
                .headers(h->h.setBearerAuth(request.apiKey()))
                .bodyValue(new StreamRequest(request.model(),request.messages(),true,request.maximumOutputTokens(),new StreamOptions(true),new Thinking("disabled")))
                .exchangeToFlux(http->{
                    if(http.statusCode().is2xxSuccessful())return http.bodyToFlux(new org.springframework.core.ParameterizedTypeReference<org.springframework.http.codec.ServerSentEvent<String>>(){});
                    int status=http.statusCode().value();
                    var outcome=status==400||status==401||status==402||status==403||status==404||status==422?ProviderCallException.Outcome.REJECTED:ProviderCallException.Outcome.UNKNOWN;
                    return http.releaseBody().thenMany(reactor.core.publisher.Flux.error(new ProviderCallException(outcome)));
                }).publishOn(reactor.core.scheduler.Schedulers.boundedElastic(),8)
                .takeUntil(event->"[DONE]".equals(event.data())).doOnNext(event->{
                    String value=event.data();if(value==null||value.isBlank())return;
                    if("[DONE]".equals(value)){done.set(true);return;}
                    try {
                        StreamCompletion part=json.readValue(value,StreamCompletion.class);
                        if(part.id()!=null) {
                            if(id.get()!=null&&!id.get().equals(part.id()))throw new IllegalStateException("Supplier stream id changed");
                            id.set(part.id());
                        }
                        if(part.usage()!=null)usage.set(normalize(part.usage()));
                        if(part.choices()!=null&&!part.choices().isEmpty()&&part.choices().get(0).delta()!=null) {
                            String delta=part.choices().get(0).delta().content();
                            if(delta!=null&&!delta.isEmpty()) {
                                if(answerBytes.addAndGet(delta.getBytes(java.nio.charset.StandardCharsets.UTF_8).length)>MAXIMUM_ANSWER_BYTES)throw new IllegalStateException("Supplier output exceeds bounded buffer");
                                answer.append(delta);chunks.accept(delta);
                            }
                        }
                    }catch(Exception e){throw new ProviderCallException(ProviderCallException.Outcome.UNKNOWN);}
                }).blockLast(requestDeadline);
        }catch(ProviderCallException e){throw e;}catch(Exception e){throw new ProviderCallException(ProviderCallException.Outcome.UNKNOWN);}
        if(!done.get()||answer.isEmpty())throw new ProviderCallException(ProviderCallException.Outcome.UNKNOWN);
        return new Result(id.get(),answer.toString(),usage.get());
    }

    private static Usage normalize(Metering m) {
        if(m==null || m.promptTokens()==null || m.completionTokens()==null || m.cacheHitTokens()==null || m.cacheMissTokens()==null
                || m.promptTokens()<0 || m.cacheHitTokens()<0 || m.cacheHitTokens()>m.promptTokens()
                || m.cacheMissTokens()!=m.promptTokens()-m.cacheHitTokens()) return null;
        // DeepSeek input is hit+miss. This protocol has no separate cache-write charge category.
        return new Usage(m.promptTokens(),m.completionTokens(),m.cacheHitTokens(),0L,"deepseek@1");
    }

    private record CompletionRequest(String model, List<Message> messages, boolean stream,
                                     @JsonProperty("max_tokens") int maxTokens,Thinking thinking) { }
    private record Thinking(String type) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Completion(String id, List<Choice> choices, Metering usage) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Choice(ResponseMessage message) { }
    @JsonIgnoreProperties(ignoreUnknown=true)
    private record ResponseMessage(String role,String content) { }
    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Metering(@JsonProperty("prompt_tokens") Long promptTokens,
                            @JsonProperty("completion_tokens") Long completionTokens,
                            @JsonProperty("prompt_cache_hit_tokens") Long cacheHitTokens,
                            @JsonProperty("prompt_cache_miss_tokens") Long cacheMissTokens) { }
    private record StreamOptions(@JsonProperty("include_usage") boolean includeUsage) { }
    private record StreamRequest(String model,List<Message> messages,boolean stream,@JsonProperty("max_tokens") int maxTokens,
                                 @JsonProperty("stream_options") StreamOptions options,Thinking thinking) { }
    @JsonIgnoreProperties(ignoreUnknown=true)
    private record StreamCompletion(String id,List<StreamChoice> choices,Metering usage) { }
    @JsonIgnoreProperties(ignoreUnknown=true)
    private record StreamChoice(ResponseMessage delta) { }
}
