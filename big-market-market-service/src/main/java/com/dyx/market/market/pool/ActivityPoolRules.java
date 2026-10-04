package com.dyx.market.market.pool;

import com.dyx.market.trigger.api.dto.ActivityPoolDraftRequestDTO;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import java.math.BigDecimal;
import java.time.ZoneId;
import java.util.HashSet;

/** A bounded publication profile: new IDs, integer credits, finite fallback, exact probability mass. */
public final class ActivityPoolRules {
    public static final long FIRST_ID = 900_000_000L;
    public static final long LAST_ID = 999_999_999L;
    public static final ZoneId SITE_ZONE = ZoneId.of("Asia/Shanghai");
    private ActivityPoolRules() {}

    public static BigDecimal validate(ActivityPoolDraftRequestDTO draft) {
        if (draft == null) throw invalid("活动草稿不能为空");
        id(draft.getActivityId()); id(draft.getStrategyId()); id(draft.getSku());
        if (draft.getVersion() == null || draft.getVersion() < 1 || draft.getVersion() > 9999)
            throw invalid("活动版本须为 1–9999");
        text(draft.getTitle(), 64); text(draft.getDescription(), 128); text(draft.getBudgetId(), 32);
        if (!draft.getBudgetId().matches("[A-Za-z0-9_-]+")) throw invalid("预算编号非法");
        if (draft.getOpensAt() == null || draft.getClosesAt() == null || draft.getDisplayFrom() == null
                || draft.getDisplayUntil() == null || !draft.getOpensAt().isBefore(draft.getClosesAt())
                || draft.getDisplayFrom().isAfter(draft.getOpensAt())
                || draft.getDisplayUntil().isBefore(draft.getClosesAt())) throw invalid("活动展示和参与窗口非法");
        if (draft.getPerUserLimit() == null || draft.getPerUserLimit() < 1 || draft.getPerUserLimit() > 100
                || draft.getPerDayLimit() == null || draft.getPerDayLimit() < 1
                || draft.getPerDayLimit() > draft.getPerUserLimit()) throw invalid("用户参与上限非法");
        if (draft.getEntryCredit() == null || draft.getEntryCredit().signum() <= 0
                || draft.getEntryCredit().compareTo(BigDecimal.valueOf(1000000)) > 0
                || draft.getEntryCredit().stripTrailingZeros().scale() > 0) throw invalid("一期入场价格须为正整数积分");
        if (draft.getPrizes() == null || draft.getPrizes().isEmpty() || draft.getPrizes().size() > 20)
            throw invalid("活动须包含 1–20 个有限积分奖品");
        var ids = new HashSet<Integer>();
        BigDecimal mass = BigDecimal.ZERO, upper = BigDecimal.ZERO;
        int stock = 0;
        for (var prize : draft.getPrizes()) {
            if (prize == null || prize.getAwardId() == null) throw invalid("奖品编号缺失");
            id(prize.getAwardId().longValue()); text(prize.getTitle(), 128);
            if (!ids.add(prize.getAwardId())) throw invalid("奖品编号重复");
            if (prize.getStock() == null || prize.getStock() < 1 || prize.getStock() > 100000
                    || prize.getMinimumCredit() == null || prize.getMaximumCredit() == null
                    || prize.getMinimumCredit() < 1 || prize.getMaximumCredit() < prize.getMinimumCredit()
                    || prize.getMaximumCredit() > 1000000) throw invalid("奖品库存或积分范围非法");
            if (prize.getProbability() == null || prize.getProbability().signum() <= 0
                    || prize.getProbability().compareTo(BigDecimal.ONE) > 0
                    || prize.getProbability().stripTrailingZeros().scale() > 4) throw invalid("概率须为最多四位小数的正数");
            stock += prize.getStock();
            mass = mass.add(prize.getProbability());
            upper = upper.add(BigDecimal.valueOf(prize.getStock()).multiply(BigDecimal.valueOf(prize.getMaximumCredit())));
        }
        if (mass.compareTo(BigDecimal.ONE) != 0 || !ids.contains(draft.getFallbackAwardId()))
            throw invalid("概率合计须为 1，兜底奖须属于有限奖池");
        if (stock > 100000 || upper.compareTo(new BigDecimal("99999999.99")) > 0)
            throw invalid("奖池超出当前库存或金额精度范围");
        return upper;
    }

    public static void id(Long id) {
        if (id == null || id < FIRST_ID || id > LAST_ID) throw invalid("新活动、策略、SKU 和奖品使用 900000000–999999999 独立编号");
    }
    private static void text(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max) throw invalid("活动文本缺失或超长");
    }
    public static AppException invalid(String message) {
        return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), message);
    }
}
