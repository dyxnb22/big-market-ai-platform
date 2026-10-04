package com.dyx.market.market.reward;

import com.dyx.market.domain.rebate.model.entity.BehaviorRebateOrderEntity;
import com.dyx.market.domain.rebate.model.valobj.DailyBehaviorRebateVO;
import com.dyx.market.domain.rebate.service.IBehaviorRebateService;
import com.dyx.market.domain.credit.model.valobj.TradeNameVO;
import com.dyx.market.trigger.adapter.IAccountReadAdapter;
import com.dyx.market.trigger.api.IAccountCreditService;
import com.dyx.market.trigger.api.dto.CreditTradeReceiptResponseDTO;
import com.dyx.market.trigger.api.dto.SignInResponseDTO;
import com.dyx.market.trigger.api.dto.SignHistoryPageResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/** 当日快照、旧记录接续与门槛预检查；账户在授予事务中最终核实门槛。 */
@Slf4j
@Service
public class CalendarSignRewardApplicationService {
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final ZoneId SITE_ZONE = ZoneId.of("Asia/Shanghai");
    private final SecureRandom random = new SecureRandom();
    private final RewardRepository repository;
    private final RewardApplicationService fulfillment;
    private final IBehaviorRebateService rebates;
    private final IAccountReadAdapter balances;

    @DubboReference(version = "1.0", check = false, injvm = false, retries = 0)
    private IAccountCreditService creditQueries;
    @Value("${rewards.sign-in.mode:legacy}")
    private String mode;
    @Value("${rewards.sign-in.cutover-day:}")
    private String cutoverDay;
    @Value("${rewards.storage-enabled:false}")
    private boolean storageEnabled;
    @Value("${rewards.enabled:false}")
    private boolean admissionsEnabled;

    public CalendarSignRewardApplicationService(RewardRepository repository, RewardApplicationService fulfillment,
            IBehaviorRebateService rebates, IAccountReadAdapter balances) {
        this.repository = repository;
        this.fulfillment = fulfillment;
        this.rebates = rebates;
        this.balances = balances;
    }

    @PostConstruct
    void validateConfiguration() {
        if (!"legacy".equals(mode) && !"random".equals(mode)) throw new IllegalArgumentException("Invalid sign-in mode");
        if (cutoverDay != null && !cutoverDay.isBlank()) LocalDate.parse(cutoverDay, DAY);
    }

    public boolean randomMode() { return "random".equals(mode); }

    public SignInResponseDTO status(String userId) {
        validateUser(userId);
        String day = today();
        if (randomMode() && !storageEnabled) return unavailable(day);
        RewardClaim claim = randomMode() ? repository.findDailySign(userId, day) : null;
        if (claim != null) return view(claim);
        SignInResponseDTO historical = historical(userId, day);
        if (historical != null) return historical;
        if (!randomMode()) return legacyPreview(userId, day);
        RewardRepository.SignRule rule = repository.signRule();
        if (rule == null) return unavailable(day);
        BigDecimal balance = balance(userId);
        boolean eligible = balance != null && balance.compareTo(rule.threshold()) < 0;
        return SignInResponseDTO.builder().signedToday(false).signDate(day).rewardState(
                        !admissionsEnabled ? "paused" : balance == null ? "balance_unknown" : eligible ? "available" : "ineligible")
                .rewardMinCredit(BigDecimal.valueOf(rule.minimum())).rewardMaxCredit(BigDecimal.valueOf(rule.maximum()))
                .holdingThreshold(rule.threshold()).creditBalance(balance).eligible(eligible).canClaim(admissionsEnabled && eligible)
                .message(!admissionsEnabled ? "新的签到领取暂时暂停" : balance == null ? "积分余额暂时无法查询"
                        : eligible ? "今日可申请积分签到，奖励由服务端确定"
                        : "当前持有积分达到签到门槛，消费后可再次申请").build();
    }

    public SignInResponseDTO claim(String userId) {
        validateUser(userId);
        if (!randomMode() || !storageEnabled) throw invalid("随机积分签到尚未开放");
        String day = today();
        RewardClaim claim = repository.findDailySign(userId, day);
        if (claim == null) {
            SignInResponseDTO historical = historical(userId, day);
            if (historical != null) return historical;
            if (!admissionsEnabled) throw invalid("新的签到领取暂时暂停");
            RewardRepository.SignRule rule = repository.signRule();
            if (rule == null) throw invalid("积分签到尚未发布");
            requireEligible(userId, rule.threshold());
            BigDecimal amount = BigDecimal.valueOf(rule.minimum() + random.nextInt(rule.maximum() - rule.minimum() + 1));
            claim = repository.createDailySign(userId, day, amount, quotaSku(), rule);
        } else if ("declined".equals(claim.getState())) {
            if (!admissionsEnabled) throw invalid("新的签到领取暂时暂停");
            requireEligible(userId, claim.getHoldingThreshold());
            if (!fulfillment.confirm(userId, claim.getClaimId(), claim.getOperationId()))
                throw unknown("上次签到授予结果尚未确认，请查询原操作");
            claim = repository.retryDeclined(claim);
        }
        if (!"delivered".equals(claim.getState())) {
            repository.resumeRecovery(claim);
            fulfillment.progress(claim);
        }
        return view(repository.find(userId, claim.getClaimId()));
    }

    private SignInResponseDTO view(RewardClaim claim) {
        return view(claim, balance(claim.getUserId()));
    }

    public SignHistoryPageResponseDTO history(String userId, String beforeDay) {
        validateUser(userId);
        if (!storageEnabled) return SignHistoryPageResponseDTO.builder().items(List.of()).build();
        String cursor = beforeDay == null ? "99999999" : validDay(beforeDay);
        List<RewardClaim> rows = repository.signHistory(userId, cursor, 31);
        BigDecimal currentBalance = rows.isEmpty() ? null : balance(userId);
        List<SignInResponseDTO> items = rows.stream().limit(30).map(row -> {
            SignInResponseDTO item = view(row, currentBalance);
            // 历史继续入口只接续同一未知操作，不创建新尝试；已拒绝不补发历史日奖励。
            item.setCanClaim("prepared".equals(row.getState()) || "dispatching".equals(row.getState()));
            return item;
        }).toList();
        return SignHistoryPageResponseDTO.builder().items(items)
                .nextDay(rows.size() > 30 ? items.get(items.size() - 1).getSignDate() : null).build();
    }

    public SignInResponseDTO continueOriginal(String userId, String day) {
        validateUser(userId);
        validDay(day);
        if (!storageEnabled) throw invalid("签到记录尚未开放");
        RewardClaim claim = repository.findDailySign(userId, day);
        if (claim == null) throw invalid("该日没有已接受的签到领取记录");
        if ("prepared".equals(claim.getState()) || "dispatching".equals(claim.getState())) {
            repository.resumeRecovery(claim);
            fulfillment.progress(claim);
        }
        return view(repository.find(userId, claim.getClaimId()));
    }

    private SignInResponseDTO view(RewardClaim claim, BigDecimal balance) {
        boolean eligible = balance != null && balance.compareTo(claim.getHoldingThreshold()) < 0;
        String message = switch (claim.getState()) {
            case "delivered" -> "本日签到奖励 " + claim.getRewardCredit().stripTrailingZeros().toPlainString() + " 积分已到账";
            case "declined" -> "本次签到积分未授予；满足领取条件后可按同一奖励快照重新申请";
            case "prepared" -> claim.getLastError() == null ? "本日奖励已确定，等待预算后派发" : claim.getLastError();
            default -> claim.getReconcileCount() >= 8 ? "签到授予结果待核验，可以继续确认原操作"
                    : "签到申请已记录，积分派发中或结果待确认";
        };
        return SignInResponseDTO.builder().signedToday("delivered".equals(claim.getState()))
                .signDate(claim.getWindowKey()).rewardState(claim.getState()).rewardCredit(claim.getRewardCredit())
                .grantedCredit("delivered".equals(claim.getState()) ? claim.getRewardCredit() : null)
                .rewardMinCredit(claim.getRewardCredit()).rewardMaxCredit(claim.getRewardCredit())
                .holdingThreshold(claim.getHoldingThreshold()).creditBalance(balance).eligible(eligible)
                .canClaim("prepared".equals(claim.getState()) || "dispatching".equals(claim.getState())
                        || "declined".equals(claim.getState()) && admissionsEnabled && eligible)
                .claimId(claim.getClaimId()).operationId(claim.getOperationId()).message(message).build();
    }

    private SignInResponseDTO historical(String userId, String day) {
        SignInResponseDTO result = legacyRecords(userId, day);
        // 切换站点日的第一天，同时读旧 JVM 日期，防止跨时区迁移重复领取。
        if (result == null && randomMode() && day.equals(cutoverDay)) {
            String legacyDay = LocalDate.now().format(DAY);
            if (!day.equals(legacyDay)) result = legacyRecords(userId, legacyDay);
        }
        return result;
    }

    private SignInResponseDTO legacyRecords(String userId, String day) {
        List<BehaviorRebateOrderEntity> all = rebates.queryOrderByOutBusinessNo(userId, day);
        if (all == null) return null;
        List<BehaviorRebateOrderEntity> records = all.stream().filter(r -> userId.equals(r.getUserId())
                && "sign".equalsIgnoreCase(r.getBehaviorType())).toList();
        if (records.isEmpty()) return null;
        BigDecimal total = BigDecimal.ZERO;
        boolean confirmed = true;
        for (BehaviorRebateOrderEntity record : records) {
            if (!"integral".equalsIgnoreCase(record.getRebateType())) continue;
            BigDecimal amount = new BigDecimal(record.getRebateConfig());
            total = total.add(amount);
            try {
                Response<CreditTradeReceiptResponseDTO> response = creditQueries.queryCreditTradeReceipt(userId, record.getBizId());
                CreditTradeReceiptResponseDTO receipt = response == null ? null : response.getData();
                confirmed &= response != null && ResponseCode.SUCCESS.getCode().equals(response.getCode())
                        && receipt != null && "SUCCESS".equals(receipt.getState()) && userId.equals(receipt.getUserId())
                        && record.getBizId().equals(receipt.getOutBusinessNo()) && "forward".equals(receipt.getTradeType())
                        && TradeNameVO.REBATE.getName().equals(receipt.getTradeName()) && receipt.getTradeAmount() != null
                        && amount.compareTo(receipt.getTradeAmount()) == 0;
            } catch (Exception e) {
                confirmed = false;
                log.warn("Legacy sign receipt pending userId:{} day:{}", userId, day, e);
            }
        }
        return SignInResponseDTO.builder().signedToday(true).signDate(day).rewardCredit(total)
                .rewardState(confirmed ? "legacy_delivered" : "legacy_pending")
                .grantedCredit(confirmed ? total : null).creditBalance(balance(userId)).eligible(false).canClaim(false)
                .message(confirmed ? "今日已有签到记录，积分奖励已确认到账" : "今日已有签到记录，积分到账结果待确认；保留原签到来源").build();
    }

    private SignInResponseDTO legacyPreview(String userId, String day) {
        List<DailyBehaviorRebateVO> configs = rebates.queryDailyBehaviorRebateConfig();
        if (configs == null || configs.isEmpty()) return unavailable(day);
        BigDecimal total = configs.stream().filter(c -> "integral".equalsIgnoreCase(c.getRebateType()))
                .map(c -> new BigDecimal(c.getRebateConfig())).reduce(BigDecimal.ZERO, BigDecimal::add);
        return SignInResponseDTO.builder().signedToday(false).signDate(day).rewardState("available")
                .rewardMinCredit(total).rewardMaxCredit(total).creditBalance(balance(userId))
                .eligible(true).canClaim(true).message("每日签到按当前活动规则领取积分与配额权益").build();
    }

    private Long quotaSku() {
        List<DailyBehaviorRebateVO> configs = rebates.queryDailyBehaviorRebateConfig();
        if (configs == null) return null;
        List<DailyBehaviorRebateVO> skus = configs.stream().filter(c -> "sku".equalsIgnoreCase(c.getRebateType())).toList();
        if (skus.size() > 1) throw invalid("当前日键只支持一条 SKU 签到返利，请先整理重复配置");
        if (skus.isEmpty()) return null;
        try {
            long sku = Long.parseLong(skus.get(0).getRebateConfig());
            if (sku <= 0) throw new NumberFormatException("nonpositive sku");
            return sku;
        } catch (NumberFormatException e) { throw invalid("签到 SKU 配额配置非法"); }
    }

    private void requireEligible(String userId, BigDecimal threshold) {
        BigDecimal value = balance(userId);
        if (value == null) throw unknown("积分余额暂时无法查询，请稍后申请");
        if (value.compareTo(threshold) >= 0) throw invalid("当前持有积分达到签到门槛，消费后可再次申请");
    }
    private BigDecimal balance(String userId) {
        try { return balances.queryUserCreditAccount(userId); }
        catch (Exception e) { log.warn("Sign balance query unavailable userId:{}", userId, e); return null; }
    }
    private static SignInResponseDTO unavailable(String day) {
        return SignInResponseDTO.builder().signedToday(false).signDate(day).rewardState("unavailable")
                .eligible(false).canClaim(false).message("积分签到尚未开放").build();
    }
    private String today() { return (randomMode() ? LocalDate.now(SITE_ZONE) : LocalDate.now()).format(DAY); }
    private static String validDay(String value) {
        try {
            if (value == null || !value.matches("[0-9]{8}")) throw new IllegalArgumentException();
            LocalDate.parse(value, DAY);
            return value;
        } catch (Exception e) { throw invalid("签到日期必须为有效的 yyyyMMdd"); }
    }
    private static void validateUser(String userId) {
        if (userId == null || userId.isBlank() || userId.length() > 32) throw invalid("签到用户标识不符合当前账户范围");
    }
    private static AppException invalid(String message) { return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), message); }
    private static AppException unknown(String message) { return new AppException(ResponseCode.UN_ERROR.getCode(), message); }
}
