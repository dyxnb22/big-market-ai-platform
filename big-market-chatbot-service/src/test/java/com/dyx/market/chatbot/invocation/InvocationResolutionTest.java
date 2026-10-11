package com.dyx.market.chatbot.invocation;

import com.dyx.market.chatbot.provider.AiProviderAdapter;
import com.dyx.market.middleware.db.router.DBContextHolder;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.dto.AssetReserveRequestDTO;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.dyx.market.types.exception.AppException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

public class InvocationResolutionTest {
    private JdbcTemplate jdbc;
    private InvocationRepository repository;
    private InvocationRepository.Invocation original;
    private static BigDecimal n(String value) { return new BigDecimal(value); }
    @BeforeEach public void database() {
        var source=new JdbcDataSource();source.setURL("jdbc:h2:mem:resolution_"+UUID.randomUUID()+";MODE=MySQL;DB_CLOSE_DELAY=-1");
        jdbc=new JdbcTemplate(source);
        jdbc.execute("CREATE TABLE ai_request_gate(user_id VARCHAR(32),request_id VARCHAR(64),input_hash CHAR(64),state VARCHAR(16),invocation_id VARCHAR(64),reason VARCHAR(300),PRIMARY KEY(user_id,request_id))");
        jdbc.execute("""
            CREATE TABLE ai_invocation(invocation_id VARCHAR(64),user_id VARCHAR(32),request_id VARCHAR(64),request_hash CHAR(64),key_id VARCHAR(64),state VARCHAR(32),
            request_json VARCHAR(20000),model_snapshot VARCHAR(20000),asset_request VARCHAR(20000),asset_hash CHAR(64),result_json VARCHAR(20000),measured_json VARCHAR(20000),
            error_code VARCHAR(64),accepted_at BIGINT,execution_deadline BIGINT,settled_at BIGINT DEFAULT 0,fact_dispatched BOOLEAN DEFAULT false,
            update_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(user_id,invocation_id),UNIQUE(user_id,request_id))
            """);
        jdbc.execute("CREATE TABLE ai_provider_attempt(invocation_id VARCHAR(64),user_id VARCHAR(32),attempt_no INT,state VARCHAR(32),currency VARCHAR(8),provider_request_id VARCHAR(128),usage_json VARCHAR(20000),actual_cost DECIMAL(20,6),PRIMARY KEY(user_id,invocation_id,attempt_no))");
        jdbc.execute("CREATE TABLE ai_settlement_outbox(user_id VARCHAR(32),invocation_id VARCHAR(64),state VARCHAR(16),PRIMARY KEY(user_id,invocation_id))");
        jdbc.execute("CREATE TABLE ai_resolution_audit(user_id VARCHAR(32),invocation_id VARCHAR(64),resolution_id VARCHAR(64),actor VARCHAR(32),evidence VARCHAR(2000),evidence_hash CHAR(64),outcome VARCHAR(32),resolved_result VARCHAR(20000),resolved_at BIGINT,PRIMARY KEY(user_id,invocation_id),UNIQUE(user_id,resolution_id))");
        repository=new InvocationRepository(source,mock(IDBRouterStrategy.class),new TransactionTemplate(new DataSourceTransactionManager(source)),new ObjectMapper());
        var model=new ModelSnapshot("controlled-success","1","controlled","https://controlled.invalid","CONTROLLED","physical","TOKENS",
                n("5"),n("10"),n("40"),n("2"),n("0"),"CNY",n("1"),n("4"),n("0.2"),n("0"),2000,4000,2000,true,true,"controlled@1");
        var request=new AiRequests.Invoke("original-request",model.model(),List.of(new AiProviderAdapter.Message("user","test")),1000,false,"1");
        long now=System.currentTimeMillis();
        var asset=AssetReserveRequestDTO.builder().userId("alice").operationId("original").businessNo("original").owner("AI")
                .credit(model.maximumCredit(1000)).gameCredit(BigDecimal.ZERO).acceptedAt(now).readyUntil(now+60000).build();
        original=repository.createOrFind(new InvocationRepository.Invocation("original","alice",request.requestId(),"a".repeat(64),null,"CREATED",request,model,asset,AssetCommands.fingerprint(asset),null,null,null,now,now+120000,0));
        repository.move(original,"CREATED","ARMED");repository.beginAttempt(original);repository.unknown(original);
    }
    @AfterEach public void clearRoute() { DBContextHolder.clear(); }
    private static AiProviderAdapter.Result result() {
        return new AiProviderAdapter.Result("supplier-original","immutable answer",new AiProviderAdapter.Usage(1000L,500L,0L,0L,"controlled@1"));
    }
    private InvocationRepository.Invocation resolve(AiProviderAdapter.Result result) {
        return repository.resolve("alice","original","resolution-1","operator","provider query evidence","b".repeat(64),result);
    }
    private int count(String table) { return jdbc.queryForObject("SELECT COUNT(*) FROM "+table,Integer.class); }
    @Test public void definiteRejectionFencesLateAcceptanceButCannotReplaceAnAcceptedInvocation() {
        assertNull(repository.rejectOrFind("alice","never-accepted","c".repeat(64),"rate denied"));
        var late=new InvocationRepository.Invocation("late","alice","never-accepted","c".repeat(64),null,"CREATED",original.request(),original.model(),original.asset(),original.assetHash(),null,null,null,original.acceptedAt(),original.executionDeadline(),0);
        assertEquals("AI_NOT_ACCEPTED",assertThrows(AppException.class,()->repository.createOrFind(late)).getCode());
        assertNull(repository.findRequest("alice","never-accepted"));assertEquals(1,count("ai_invocation"));
        assertEquals(original.id(),repository.rejectOrFind("alice",original.requestId(),original.requestHash(),"late rejection").id());
        assertEquals("ACCEPTED",jdbc.queryForObject("SELECT state FROM ai_request_gate WHERE request_id=?",String.class,original.requestId()));
    }
    @Test public void rejectedRequestIdCannotBeReusedWithChangedContent() {
        repository.rejectOrFind("alice","denied","c".repeat(64),"not accepted");
        assertThrows(AppException.class,()->repository.rejectOrFind("alice","denied","d".repeat(64),"new content"));
        assertEquals("c".repeat(64),jdbc.queryForObject("SELECT input_hash FROM ai_request_gate WHERE request_id='denied'",String.class));
    }
    @Test public void confirmedUnknownResultUsesOriginalPriceAndOneAuditedSettlementIntent() {
        var confirmed=resolve(result());assertEquals("RESULT_PENDING",confirmed.state());
        assertEquals(n("0.030000"),confirmed.measured().credit());assertEquals(n("0.003000"),confirmed.measured().cost());
        assertEquals(1,count("ai_resolution_audit"));assertEquals(1,count("ai_settlement_outbox"));assertEquals(1,count("ai_provider_attempt"));
    }
    @Test public void duplicateResolutionCannotChangeTheResultOrCreateAnotherAudit() {
        resolve(result());assertEquals("RESULT_PENDING",resolve(result()).state());assertEquals(1,count("ai_resolution_audit"));
        assertThrows(AppException.class,()->repository.resolve("alice","original","another-resolution","operator","evidence","b".repeat(64),result()));
        assertThrows(AppException.class,()->resolve(new AiProviderAdapter.Result("another-id","another answer",result().usage())));
        assertEquals("immutable answer",repository.find("alice","original").result().answer());
    }
    @Test public void mysqlJsonNormalizationPreservesOriginalResolutionRetry() throws Exception {
        resolve(result());
        jdbc.update("UPDATE ai_resolution_audit SET resolved_result=?",new ObjectMapper().writerWithDefaultPrettyPrinter().writeValueAsString(result()));
        assertEquals("RESULT_PENDING",resolve(result()).state());
        assertEquals(1,count("ai_resolution_audit"));assertEquals(1,count("ai_settlement_outbox"));
        assertThrows(AppException.class,()->resolve(new AiProviderAdapter.Result(result().providerRequestId(),result().answer(),new AiProviderAdapter.Usage(1001L,500L,0L,0L,"controlled@1"))));
    }
    @Test public void usagePendingCanBeCompletedWithoutChangingTheDeliveredAnswer() {
        repository.result(original,new AiProviderAdapter.Result("supplier-original","immutable answer",null),null,"USAGE_UNCONFIRMED");
        assertEquals("USAGE_PENDING",repository.find("alice","original").state());
        assertEquals("RESULT_PENDING",resolve(result()).state());assertEquals(1,count("ai_settlement_outbox"));
    }
    @Test public void deliveredAnswerCannotBeDeclaredUnexecutedOrReplaced() {
        repository.result(original,new AiProviderAdapter.Result("supplier-original","immutable answer",null),null,"USAGE_UNCONFIRMED");
        assertThrows(AppException.class,()->resolve(null));
        assertThrows(AppException.class,()->resolve(new AiProviderAdapter.Result("supplier-original","replacement",result().usage())));
        assertEquals(0,count("ai_resolution_audit"));assertEquals("USAGE_PENDING",repository.find("alice","original").state());
    }
    @Test public void invalidUsageCannotSettleAboveTheAcceptedOutputBound() {
        var exceeded=new AiProviderAdapter.Result("supplier-original","answer",new AiProviderAdapter.Usage(1000L,1001L,0L,0L,"controlled@1"));
        assertThrows(AppException.class,()->resolve(exceeded));assertEquals("UNKNOWN",repository.find("alice","original").state());assertEquals(0,count("ai_resolution_audit"));
    }
    @Test public void failureToWriteSettlementOutboxRollsBackAuditAndResultTogether() {
        jdbc.execute("ALTER TABLE ai_settlement_outbox ADD CONSTRAINT stop_outbox CHECK(state='STOPPED')");
        assertThrows(org.springframework.dao.DataIntegrityViolationException.class,()->resolve(result()));
        assertEquals("UNKNOWN",repository.find("alice","original").state());assertEquals(0,count("ai_resolution_audit"));
        assertNull(jdbc.queryForObject("SELECT actual_cost FROM ai_provider_attempt",BigDecimal.class));
    }
    @Test public void explicitRejectionIsRecordedAsConfirmedZeroCost() {
        repository.result(original,null,null,"SUPPLIER_REJECTED");
        assertEquals("REJECTED_PENDING",repository.find("alice","original").state());
        assertEquals(n("0.000000"),jdbc.queryForObject("SELECT actual_cost FROM ai_provider_attempt",BigDecimal.class));
    }
    @Test public void generatedAnswerDoesNotReportConfirmedConsumptionBeforeAccountSettlement() {
        var generated=resolve(result());
        assertEquals("immutable answer",AiInvocationController.view(generated).get("answer"));
        assertNull(AiInvocationController.view(generated).get("chargedCredit"));
        repository.settled(generated,true);
        assertEquals(n("0.030000"),AiInvocationController.view(repository.find("alice","original")).get("chargedCredit"));
    }
}
