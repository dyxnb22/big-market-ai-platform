package com.dyx.market.trigger.api.support;

import com.dyx.market.trigger.api.dto.AssetReserveRequestDTO;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

public final class AssetCommands {
    public static final BigDecimal MAX_AMOUNT = new BigDecimal("99999999999999.999999");
    private AssetCommands() { }
    public static BigDecimal amount(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.stripTrailingZeros().scale() > 6
                || value.compareTo(MAX_AMOUNT) > 0) throw invalid("资产数量非法");
        return value.setScale(6);
    }
    public static void identifier(String value, int maximum) {
        if (value == null || !value.matches("[A-Za-z0-9:_-]{1," + maximum + "}")) throw invalid("业务编号非法");
    }
    public static String fingerprint(AssetReserveRequestDTO request) {
        if (request == null) throw invalid("预留命令不能为空");
        identifier(request.getUserId(), 32); identifier(request.getOperationId(), 64); identifier(request.getBusinessNo(), 64);
        if (request.getOwner() == null || !List.of("AI", "GAME", "ENTITLEMENT", "TOOL").contains(request.getOwner())) throw invalid("资产操作来源非法");
        if (request.getAcceptedAt() < 1 || request.getReadyUntil() <= request.getAcceptedAt()
                || request.getReadyUntil() - request.getAcceptedAt() > 600000L) throw invalid("预留有效期非法");
        if (request.getKeyId() != null) {
            identifier(request.getKeyId(), 64);
            if (request.getKeyVersion() < 1 || amount(request.getKeySingleLimit()).signum() == 0
                    || amount(request.getKeyDailyLimit()).signum() == 0 || amount(request.getKeyTotalLimit()).signum() == 0
                    || amount(request.getGameCredit()).signum() != 0) throw invalid("Key 消费政策非法");
        }
        // Length-prefixed fields avoid delimiter ambiguity; decimal representation is canonical.
        String[] fields = {request.getUserId(), request.getOperationId(), request.getBusinessNo(), request.getOwner(),
                amount(request.getCredit()).toPlainString(), amount(request.getGameCredit()).toPlainString(),
                Long.toString(request.getAcceptedAt()), Long.toString(request.getReadyUntil()), request.getKeyId(),
                Long.toString(request.getKeyVersion()), number(request.getKeySingleLimit()), number(request.getKeyDailyLimit()), number(request.getKeyTotalLimit())};
        StringBuilder canonical = new StringBuilder();
        for (String field : fields) canonical.append(field == null ? -1 : field.length()).append(':').append(field == null ? "" : field);
        if(request.isUseEntitlements()){
            if(!List.of("AI","TOOL").contains(request.getOwner())||request.getEntitlementModel()==null||!request.getEntitlementModel().matches("[A-Za-z0-9._:/-]{1,128}"))throw invalid("权益须绑定 AI 或工具任务的指定模型");
            canonical.append("|entitlement-v1:").append(request.getEntitlementModel()).append(':').append(request.isAllowCreditFallback());
        }
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
    private static String number(BigDecimal value) { return value == null ? null : amount(value).toPlainString(); }
    public static AppException invalid(String message) { return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), message); }
}
