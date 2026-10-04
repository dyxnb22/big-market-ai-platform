package com.dyx.market.chatbot.billing;

import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.util.List;
import java.util.function.Supplier;

/**
 * chatbot 拥有调用记录，使用注入的用户路由数据源。
 * 单语句 CAS 决定执行权；信用账户和旧扣费会话只读，不在这里修改。
 */
@Repository
public class ChatInvocationRepository {

    private static final String COLUMNS = """
            i.id, i.invocation_id, i.user_id, i.request_id, i.request_hash,
            i.provider, i.model, i.base_url, i.price_version, i.quoted_credit,
            i.state, i.error_code, i.error_message, i.create_time, i.update_time,
            s.deduct_state, s.refund_state, s.deduct_amount
            """;
    // Session tables on older volumes can have a different default collation.
    // Use the bill request's comparison policy without rewriting legacy keys or receipts.
    private static final String FROM = """
            FROM chat_invocation i
            LEFT JOIN chat_credit_session s
              ON s.user_id = i.user_id
             AND s.request_id COLLATE utf8mb4_unicode_ci = i.request_id
            """;
    private static final String SELECT = "SELECT " + COLUMNS + ", i.response_json " + FROM;
    private static final String SELECT_BILLS = "SELECT " + COLUMNS + ", NULL AS response_json " + FROM;

    private static final RowMapper<ChatInvocation> ROW_MAPPER = (rs, rowNum) -> ChatInvocation.builder()
            .id(rs.getLong("id"))
            .invocationId(rs.getString("invocation_id"))
            .userId(rs.getString("user_id"))
            .requestId(rs.getString("request_id"))
            .requestHash(rs.getString("request_hash"))
            .provider(rs.getString("provider"))
            .model(rs.getString("model"))
            .baseUrl(rs.getString("base_url"))
            .priceVersion(rs.getString("price_version"))
            .quotedCredit(rs.getBigDecimal("quoted_credit"))
            .state(rs.getString("state"))
            .responseJson(rs.getString("response_json"))
            .errorCode(rs.getString("error_code"))
            .errorMessage(rs.getString("error_message"))
            .createTime(rs.getTimestamp("create_time"))
            .updateTime(rs.getTimestamp("update_time"))
            .deductState(rs.getString("deduct_state"))
            .refundState(rs.getString("refund_state"))
            .deductAmount((Integer) rs.getObject("deduct_amount"))
            .build();

    private final JdbcTemplate jdbc;
    private final IDBRouterStrategy router;

    public ChatInvocationRepository(@Qualifier("mysqlDataSource") DataSource dataSource,
                                    IDBRouterStrategy router) {
        this.jdbc = new JdbcTemplate(dataSource);
        this.router = router;
    }

    public ChatInvocation createOrFind(ChatInvocation invocation) {
        return onUser(invocation.getUserId(), () -> {
            try {
                jdbc.update("""
                        INSERT INTO chat_invocation
                          (invocation_id, user_id, request_id, request_hash, provider, model,
                           base_url, price_version, quoted_credit, state)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                        """, invocation.getInvocationId(), invocation.getUserId(), invocation.getRequestId(),
                        invocation.getRequestHash(), invocation.getProvider(), invocation.getModel(),
                        invocation.getBaseUrl(), invocation.getPriceVersion(), invocation.getQuotedCredit(),
                        ChatInvocation.CREATED);
            } catch (DuplicateKeyException e) {
                ChatInvocation existing = findByRequest(invocation.getUserId(), invocation.getRequestId());
                if (existing == null) {
                    throw e;
                }
                return existing;
            }
            return findByRequest(invocation.getUserId(), invocation.getRequestId());
        });
    }

    public ChatInvocation findByRequest(String userId, String requestId) {
        return onUser(userId, () -> first(jdbc.query(SELECT +
                " WHERE i.user_id = ? AND i.request_id = ?", ROW_MAPPER, userId, requestId)));
    }

    public ChatInvocation findByInvocation(String userId, String invocationId) {
        return onUser(userId, () -> first(jdbc.query(SELECT +
                " WHERE i.user_id = ? AND i.invocation_id = ?", ROW_MAPPER, userId, invocationId)));
    }

    public List<ChatInvocation> list(String userId, Long beforeId, int limit) {
        return onUser(userId, () -> beforeId == null
                ? jdbc.query(SELECT_BILLS + " WHERE i.user_id = ? ORDER BY i.id DESC LIMIT ?",
                    ROW_MAPPER, userId, limit)
                : jdbc.query(SELECT_BILLS + " WHERE i.user_id = ? AND i.id < ? ORDER BY i.id DESC LIMIT ?",
                    ROW_MAPPER, userId, beforeId, limit));
    }

    public boolean transition(ChatInvocation invocation, String expectedState, String nextState) {
        return onUser(invocation.getUserId(), () -> jdbc.update("""
                UPDATE chat_invocation SET state = ?, update_time = CURRENT_TIMESTAMP(3)
                WHERE user_id = ? AND invocation_id = ? AND state = ?
                """, nextState, invocation.getUserId(), invocation.getInvocationId(), expectedState) == 1);
    }

    public boolean complete(ChatInvocation invocation, String expectedState, String nextState,
                            String responseJson, String errorCode, String errorMessage) {
        return onUser(invocation.getUserId(), () -> jdbc.update("""
                UPDATE chat_invocation SET state = ?, response_json = ?, error_code = ?,
                  error_message = ?, update_time = CURRENT_TIMESTAMP(3)
                WHERE user_id = ? AND invocation_id = ? AND state = ?
                """, nextState, responseJson, errorCode, errorMessage,
                invocation.getUserId(), invocation.getInvocationId(), expectedState) == 1);
    }

    /** 旧缓存没有价格版本／原消息摘要，不将当前配置冒充历史价格。 */
    public boolean importLegacy(ChatInvocation invocation, String expectedState, String nextState,
                                BigDecimal knownCredit, String responseJson,
                                String errorCode, String errorMessage) {
        return onUser(invocation.getUserId(), () -> jdbc.update("""
                UPDATE chat_invocation SET state = ?, provider = 'legacy', model = 'legacy',
                  price_version = 'legacy_unknown', quoted_credit = ?, response_json = ?,
                  error_code = ?, error_message = ?, base_url = NULL,
                  update_time = CURRENT_TIMESTAMP(3)
                WHERE user_id = ? AND invocation_id = ? AND state = ?
                """, nextState, knownCredit, responseJson, errorCode, errorMessage,
                invocation.getUserId(), invocation.getInvocationId(), expectedState) == 1);
    }

    private <T> T onUser(String userId, Supplier<T> action) {
        return DBRouterTemplate.executeOnShard(router, userId, action);
    }

    private static ChatInvocation first(List<ChatInvocation> rows) {
        return rows.isEmpty() ? null : rows.get(0);
    }
}
