package com.dyx.market.trigger.api.support;

import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/** 奖励操作 v1 摘要：字段长度前缀、显式 null、规范金额；账户和奖励履约共用。 */
public final class RewardGrantCommands {
    private RewardGrantCommands() {}

    public static String tradeName(CreditRewardGrantRequestDTO request) {
        String name = request.getTradeName();
        return name == null || name.isBlank() ? "REBATE" : name.toUpperCase(Locale.ROOT);
    }

    public static String fingerprint(CreditRewardGrantRequestDTO request) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(bytes)) {
                field(out, "reward-grant-v1");
                field(out, request.getUserId());
                field(out, request.getOutBusinessNo());
                field(out, request.getAmount().stripTrailingZeros().toPlainString());
                field(out, tradeName(request));
                field(out, request.getEligibleHoldingBelow() == null ? null
                        : request.getEligibleHoldingBelow().stripTrailingZeros().toPlainString());
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray()));
        } catch (IOException | NoSuchAlgorithmException e) {
            throw new IllegalStateException("Cannot fingerprint reward grant", e);
        }
    }

    private static void field(DataOutputStream out, String value) throws IOException {
        if (value == null) {
            out.writeInt(-1);
            return;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        out.writeInt(bytes.length);
        out.write(bytes);
    }
}
