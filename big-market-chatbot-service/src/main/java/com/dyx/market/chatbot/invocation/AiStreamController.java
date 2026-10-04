package com.dyx.market.chatbot.invocation;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import java.util.Set;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@ConditionalOnProperty(name="chatbot.invocations.storage-enabled",havingValue="true")
@RequestMapping("/api/${app.config.api-version:v1}/ai")
public class AiStreamController {
    private final AiIdentity identity;private final SharedInvocationService service;private final InvocationRepository repository;private final ThreadPoolExecutor readers;
    public AiStreamController(AiIdentity identity,SharedInvocationService service,InvocationRepository repository,@Qualifier("aiSseReaders") ThreadPoolExecutor readers){
        this.identity=identity;this.service=service;this.repository=repository;this.readers=readers;
    }
    @GetMapping(value="/invocations/{id}/events",produces="text/event-stream")
    public SseEmitter events(@RequestHeader("Authorization") String token,@PathVariable String id,
            @RequestHeader(value="Last-Event-ID",defaultValue="0") long after,jakarta.servlet.http.HttpServletResponse response) {
        var p=identity.authenticate(token,"ai:read",null,false);service.query(p,id);
        if(after<0||after>16384)throw com.dyx.market.trigger.api.support.AssetCommands.invalid("流式恢复游标非法");
        response.setHeader("X-Accel-Buffering","no");response.setHeader("Cache-Control","no-store");
        SseEmitter emitter=new SseEmitter(60000L);AtomicBoolean disconnected=new AtomicBoolean();
        emitter.onCompletion(()->disconnected.set(true));emitter.onTimeout(()->disconnected.set(true));emitter.onError(e->disconnected.set(true));
        try {readers.execute(()->{
            long cursor=after,deadline=System.currentTimeMillis()+55000;
            try {
                while(!disconnected.get()&&System.currentTimeMillis()<deadline) {
                    // Ownership was checked above; reconnect reads only durable chunks, never calls the supplier.
                    var chunks=repository.chunks(p.userId(),id,cursor,50);
                    for(var chunk:chunks){emitter.send(SseEmitter.event().id(Long.toString(chunk.sequence())).name("chunk").data(chunk.content()));cursor=chunk.sequence();}
                    var current=repository.find(p.userId(),id);
                    if(chunks.size()<50&&Set.of("SETTLED","REJECTED","WAIVED","UNKNOWN","USAGE_PENDING").contains(current.state())) {
                        emitter.send(SseEmitter.event().name("status").data(AiInvocationController.view(current)));emitter.complete();return;
                    }
                    emitter.send(SseEmitter.event().comment("keepalive"));Thread.sleep(500);
                }
                emitter.complete();
            }catch(Exception e){emitter.complete();}
            // Reader disconnection never cancels or refunds the accepted invocation.
        });}catch(java.util.concurrent.RejectedExecutionException e){emitter.completeWithError(new IllegalStateException("Stream connection capacity reached"));}
        return emitter;
    }
}
