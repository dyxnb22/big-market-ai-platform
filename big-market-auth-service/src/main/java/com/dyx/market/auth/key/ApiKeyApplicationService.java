package com.dyx.market.auth.key;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.auth.user.AuthUserRepository;
import com.dyx.market.domain.auth.service.AuthSession;
import com.dyx.market.trigger.api.dto.ApiKeyPolicyDTO;
import com.dyx.market.trigger.api.support.AssetCommands;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@Service
@ConditionalOnProperty(name="app.auth.keys.storage-enabled",havingValue="true")
public class ApiKeyApplicationService {
    public record Create(String label,Set<String> permissions,Set<String> models,
                         BigDecimal singleLimit,BigDecimal dailyLimit,BigDecimal totalLimit,long expiresAt,String requestId) { }
    public record Created(String plaintext,ApiKeyPolicyDTO key) { }
    private static final Set<String> PERMISSIONS = Set.of("ai:invoke","ai:read");
    private static final RowMapper<ApiKeyPolicyDTO> KEY = (rs,n) -> ApiKeyPolicyDTO.builder()
            .keyId(rs.getString("key_id")).userId(rs.getString("user_id")).prefix(rs.getString("prefix"))
            .label(rs.getString("label")).state(rs.getString("state")).version(rs.getLong("version"))
            .expiresAt(rs.getLong("expires_at")).permissions(new HashSet<>(JsonUtils.parseArray(rs.getString("permissions"),String.class)))
            .models(new HashSet<>(JsonUtils.parseArray(rs.getString("models"),String.class)))
            .singleLimit(rs.getBigDecimal("single_limit")).dailyLimit(rs.getBigDecimal("daily_limit"))
            .totalLimit(rs.getBigDecimal("total_limit")).build();
    private final JdbcTemplate jdbc;
    private final AuthUserRepository users;
    private final TransactionTemplate transactions;
    private final SecureRandom random = new SecureRandom();
    public ApiKeyApplicationService(JdbcTemplate jdbc,AuthUserRepository users,PlatformTransactionManager manager) {
        this.jdbc=jdbc; this.users=users; this.transactions=new TransactionTemplate(manager);
    }

    public Created create(AuthSession actor,Create request) {
        if (request==null || request.label()==null || request.label().isBlank() || request.label().length()>64
                || request.permissions()==null || request.permissions().isEmpty() || request.permissions().stream().anyMatch(java.util.Objects::isNull) || !PERMISSIONS.containsAll(request.permissions())
                || request.models()==null || request.models().isEmpty() || request.models().size()>32
                || request.models().stream().anyMatch(model -> model==null || !model.matches("[A-Za-z0-9._:/-]{1,128}"))
                || request.expiresAt()<1)
            throw new com.dyx.market.types.exception.AppException("KEY_NOT_ACCEPTED","Key 名称、范围或有效期非法");
        BigDecimal single,daily,total;
        try {
            AssetCommands.identifier(request.requestId(),64);
            single=AssetCommands.amount(request.singleLimit());daily=AssetCommands.amount(request.dailyLimit());total=AssetCommands.amount(request.totalLimit());
            if(single.signum()==0 || single.compareTo(daily)>0 || daily.compareTo(total)>0)
                throw AssetCommands.invalid("单次、站点日和累计上限须依次递增且大于零");
        } catch(AppException e) {throw new AppException("KEY_NOT_ACCEPTED",e.getInfo());}
        String inputHash=digest(JsonUtils.toJSONString(java.util.List.of(actor.userId(),request.label().trim(),
            request.permissions().stream().sorted().toList(),request.models().stream().sorted().toList(),single.toPlainString(),daily.toPlainString(),total.toPlainString(),request.expiresAt())));
        byte[] bytes=new byte[32]; random.nextBytes(bytes);
        String plaintext="bmk_"+Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        String id=UUID.randomUUID().toString().replace("-","");
        return transactions.execute(tx -> {
            // The same policy row used by access changes closes concurrent disable/role edits.
            jdbc.query("SELECT id FROM auth_identity_lock WHERE id=1 FOR UPDATE",(rs,n)->rs.getInt(1));
            jdbc.query("SELECT user_id FROM auth_user WHERE user_id=? FOR UPDATE",(rs,n)->rs.getString(1),actor.userId());
            AuthSession current=currentUser(actor.userId());
            if(current.sessionVersion()!=actor.sessionVersion()) throw denied();
            var originals=jdbc.query("SELECT key_id,input_hash FROM auth_api_key WHERE user_id=? AND client_request_id=?",(rs,n)->new String[]{rs.getString(1),rs.getString(2)},actor.userId(),request.requestId());
            if(!originals.isEmpty()) {
                if(!inputHash.equals(originals.get(0)[1]))throw AssetCommands.invalid("同一 Key 创建编号不能更改内容");
                return new Created(null,find(actor.userId(),originals.get(0)[0]));
            }
            if(request.expiresAt()<System.currentTimeMillis()+60000L||request.expiresAt()>System.currentTimeMillis()+365L*86400000L)throw new com.dyx.market.types.exception.AppException("KEY_NOT_ACCEPTED","新 Key 的有效期须为1分钟至365天");
            if(jdbc.queryForObject("SELECT COUNT(*) FROM auth_api_key WHERE user_id=? AND state='ACTIVE' AND expires_at>?",
                    Integer.class,actor.userId(),System.currentTimeMillis())>=20) throw new com.dyx.market.types.exception.AppException("KEY_NOT_ACCEPTED","最多保留20个有效 Key");
            jdbc.update("""
                    INSERT INTO auth_api_key (key_id,user_id,client_request_id,input_hash,key_digest,prefix,label,permissions,models,
                      single_limit,daily_limit,total_limit,expires_at,state,version)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,'ACTIVE',1)
                    """,id,actor.userId(),request.requestId(),inputHash,digest(plaintext),plaintext.substring(0,12),request.label().trim(),
                    JsonUtils.toJSONString(request.permissions().stream().sorted().toList()),JsonUtils.toJSONString(request.models().stream().sorted().toList()),
                    single,daily,total,request.expiresAt());
            return new Created(plaintext,find(actor.userId(),id));
        });
    }

    public List<ApiKeyPolicyDTO> list(String userId) {
        currentUser(userId);
        return jdbc.query("SELECT * FROM auth_api_key WHERE user_id=? ORDER BY create_time DESC LIMIT 100",KEY,userId);
    }
    public ApiKeyPolicyDTO revoke(String userId,String keyId) {
        AssetCommands.identifier(keyId,64);
        return transactions.execute(tx -> {
            currentUser(userId);
            jdbc.update("UPDATE auth_api_key SET state='REVOKED',version=version+1 WHERE user_id=? AND key_id=? AND state='ACTIVE'",userId,keyId);
            ApiKeyPolicyDTO key=find(userId,keyId);
            if(key==null) throw AssetCommands.invalid("Key 不存在或不属于当前账户");
            return key;
        });
    }
    public ApiKeyPolicyDTO authenticate(String plaintext,String permission,String model) {
        if(plaintext==null || !plaintext.matches("bmk_[A-Za-z0-9_-]{43}") || permission==null || !PERMISSIONS.contains(permission)) throw denied();
        List<ApiKeyPolicyDTO> rows=jdbc.query("SELECT * FROM auth_api_key WHERE key_digest=?",KEY,digest(plaintext));
        if(rows.size()!=1) throw denied();
        ApiKeyPolicyDTO key=rows.get(0);
        if(!"ACTIVE".equals(key.getState()) || key.getExpiresAt()<=System.currentTimeMillis()
                || !key.getPermissions().contains(permission) || (model!=null && !key.getModels().contains(model))) throw denied();
        currentUser(key.getUserId());
        return key;
    }
    private ApiKeyPolicyDTO find(String user,String id) {
        List<ApiKeyPolicyDTO> rows=jdbc.query("SELECT * FROM auth_api_key WHERE user_id=? AND key_id=?",KEY,user,id);
        return rows.isEmpty()?null:rows.get(0);
    }
    private AuthSession currentUser(String id) {
        AuthSession session=users.session(id).orElseThrow(ApiKeyApplicationService::denied);
        if(!session.active() || !session.hasRole("USER")) throw denied();
        return session;
    }
    private static String digest(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static AppException denied() { return new AppException(ResponseCode.Login.TOKEN_ERROR.getCode(),"API Key 或所属账户权限无效"); }
}
