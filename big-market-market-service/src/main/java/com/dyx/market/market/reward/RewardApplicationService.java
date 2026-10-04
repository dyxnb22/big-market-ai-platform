package com.dyx.market.market.reward;

import com.dyx.market.infrastructure.dao.IUserAwardRecordDao;
import com.dyx.market.infrastructure.dao.po.UserAwardRecord;
import com.dyx.market.middleware.db.router.DBRouterTemplate;
import com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy;
import com.dyx.market.trigger.api.IAccountRewardGrantService;
import com.dyx.market.trigger.api.dto.CreditRewardGrantReceiptResponseDTO;
import com.dyx.market.trigger.api.dto.CreditRewardGrantRequestDTO;
import com.dyx.market.trigger.api.dto.RewardClaimResponseDTO;
import com.dyx.market.trigger.api.response.Response;
import com.dyx.market.trigger.api.support.RewardGrantCommands;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import jakarta.annotation.Resource;

import java.util.List;

/** 领取资格、预算和派发状态的编排；积分写入只在 account，消费者只在 message-job。 */
@Slf4j
@Service
public class RewardApplicationService {
    private final RewardRepository repository;
    private final IUserAwardRecordDao awardRecordDao;

    @Resource
    private IDBRouterStrategy dbRouter;
    @Resource
    private TaskProgressApplicationService taskProgress;

    @DubboReference(version = "1.0", check = false, injvm = false, retries = 0)
    private IAccountRewardGrantService account;

    @Value("${rewards.storage-enabled:false}")
    private boolean storageEnabled;
    @Value("${rewards.enabled:false}")
    private boolean admissionsEnabled;

    public RewardApplicationService(RewardRepository repository, IUserAwardRecordDao awardRecordDao) {
        this.repository = repository;
        this.awardRecordDao = awardRecordDao;
    }

    public RewardClaimResponseDTO firstDraw(String userId) {
        validateUser(userId);
        if (!storageEnabled) return unavailable();
        return view(userId, repository.findFirstDraw(userId));
    }

    public RewardClaimResponseDTO claimFirstDraw(String userId) {
        validateUser(userId);
        requireStorage();
        RewardClaim claim = repository.findFirstDraw(userId);
        if (claim == null) {
            if (!admissionsEnabled) throw invalid("首抽奖励暂未开放领取");
            RewardRepository.Rule rule = repository.rule();
            if (rule == null) throw invalid("首抽奖励暂未开放领取");
            String sourceOrder = drawSource(userId);
            if (sourceOrder == null) throw invalid("完成一次活动抽奖后即可申请领取");
            claim = repository.createFirstDraw(userId, sourceOrder, rule);
        } else if ("declined".equals(claim.getState())) {
            if (!admissionsEnabled) throw invalid("首抽奖励暂未开放新的领取尝试");
            // 先重新确认旧操作和预算终态，再增加尝试号。NOT_FOUND／超时不能开始新尝试。
            if (!confirm(claim.getUserId(), claim.getClaimId(), claim.getOperationId()))
                throw unknown("上次领取结果尚未确认，请继续查询原操作");
            claim = repository.retryDeclined(claim);
        }
        if (!"delivered".equals(claim.getState())) {
            repository.resumeRecovery(claim);
            progress(claim);
        }
        return view(userId, repository.findFirstDraw(userId));
    }

    public CreditRewardGrantRequestDTO prepareGrant(String userId, String claimId, String operationId) {
        requireStorage();
        validateIdentifiers(userId, claimId, operationId);
        if (!repository.grantAllowed(userId, claimId, operationId))
            throw invalid("该奖励操作当前不可授予，请查询原操作凭据");
        return repository.command(userId, claimId, operationId);
    }

    public boolean confirm(String userId, String claimId, String operationId) {
        requireStorage();
        validateIdentifiers(userId, claimId, operationId);
        if (repository.find(userId, claimId) == null) throw invalid("奖励领取记录不存在");
        CreditRewardGrantRequestDTO command = repository.command(userId, claimId, operationId);
        CreditRewardGrantReceiptResponseDTO receipt = response(account.query(userId, operationId));
        if ("NOT_FOUND".equals(receipt.getState()) || "ACCEPTED".equals(receipt.getState())) return false;
        if (!"SUCCESS".equals(receipt.getState()) && !"REJECTED".equals(receipt.getState()))
            throw unknown("账户奖励操作结果尚未确认");
        if (!userId.equals(receipt.getUserId()) || !operationId.equals(receipt.getOperationId())
                || !command.getOutBusinessNo().equals(receipt.getOutBusinessNo())
                || receipt.getAmount() == null || command.getAmount().compareTo(receipt.getAmount()) != 0
                || !RewardGrantCommands.fingerprint(command).equals(receipt.getInputHash()))
            throw invalid("账户凭据与已接受的奖励快照不一致");
        boolean success = "SUCCESS".equals(receipt.getState());
        if (success && (receipt.getOrderId() == null || receipt.getOrderId().isBlank()))
            throw unknown("账户奖励成功凭据缺少订单编号");
        // 跨库接续：先结算预算，再写领取终态；中途退出可按相同凭据再次执行。
        repository.settleBudget(userId, claimId, operationId, success);
        repository.confirmClaim(userId, claimId, operationId, success, receipt.getOrderId(), receipt.getErrorMessage());
        return true;
    }

    public int recover(int dbIndex, int limit) {
        requireStorage();
        if (dbIndex < 1 || dbIndex > 2 || limit < 1 || limit > 100) throw invalid("奖励巡检范围非法");
        List<RewardClaim> pending = repository.pending(dbIndex, limit);
        for (RewardClaim claim : pending) {
            repository.markRecoveryAttempt(claim);
            try {
                progress(claim);
            } catch (Exception e) {
                repository.notePending(claim, "原操作待确认；自动接续最多八次，之后可手动继续确认");
                log.warn("Reward recovery pending claimId:{} operationId:{}", claim.getClaimId(), claim.getOperationId(), e);
            }
        }
        return pending.size();
    }

    public void progress(RewardClaim claim) {
        if ("prepared".equals(claim.getState())) {
            if (!repository.reserve(claim)) {
                repository.noteAwaitingBudget(claim);
                return;
            }
            repository.stageDispatch(claim);
        } else if ("dispatching".equals(claim.getState())
                && !confirm(claim.getUserId(), claim.getClaimId(), claim.getOperationId())) {
            repository.requeue(claim);
        }
    }

    private RewardClaimResponseDTO view(String userId, RewardClaim claim) {
        if (claim != null) {
            String message = switch (claim.getState()) {
                case "delivered" -> "奖励已到账；可以用于模型调用或积分兑换";
                case "declined" -> claim.getLastError() == null ? "本次授予被拒绝，未发放积分" : claim.getLastError();
                case "prepared" -> claim.getLastError() == null ? "领取申请已保存，等待奖励预算" : claim.getLastError();
                default -> claim.getReconcileCount() >= 8 ? "领取结果待核验，可继续确认原操作"
                        : "奖励派发中或结果待确认；请稍后刷新，不会重新发放";
            };
            return RewardClaimResponseDTO.builder().taskId(claim.getTaskId()).title(repository.title(claim))
                    .enabled(admissionsEnabled).eligible(true).canClaim("prepared".equals(claim.getState())
                            || "dispatching".equals(claim.getState()))
                    .canRetry(admissionsEnabled && "declined".equals(claim.getState()))
                    .rewardCredit(claim.getRewardCredit()).claimId(claim.getClaimId()).operationId(claim.getOperationId())
                    .sourceOrderId(claim.getSourceReference()).creditOrderId(claim.getCreditOrderId())
                    .progressCount(1).progressTarget(1).progressState("achieved")
                    .state(claim.getState()).message(message).build();
        }
        RewardRepository.Rule rule = repository.rule();
        if (rule == null) return unavailable();
        boolean eligible = drawSource(userId) != null;
        return RewardClaimResponseDTO.builder().taskId("first_draw").title(rule.title())
                .enabled(admissionsEnabled).eligible(eligible).canClaim(admissionsEnabled && eligible)
                .rewardCredit(rule.amount()).state(!admissionsEnabled ? "paused" : eligible ? "available" : "incomplete")
                .progressCount(eligible ? 1 : 0).progressTarget(1).progressState(eligible ? "achieved" : "incomplete")
                .message(!admissionsEnabled ? "首抽奖励暂未开放领取" : eligible ? "已完成活动抽奖，可以申请领取奖励"
                        : "完成一次活动抽奖，可获得一次积分奖励；已有参与记录也可领取").build();
    }

    private String drawSource(String userId) {
        if (taskProgress != null && taskProgress.isEnabled()) {
            TaskProgressRepository.Progress progress = taskProgress.firstDraw(userId);
            return progress == null ? null : progress.sourceOrderId();
        }
        UserAwardRecord query = new UserAwardRecord();
        query.setUserId(userId);
        List<UserAwardRecord> records = DBRouterTemplate.executeOnShard(dbRouter, userId,
                () -> awardRecordDao.queryUserAwardRecordListByUserId(query));
        if (records == null) return null;
        return records.stream().filter(r -> userId.equals(r.getUserId()) && r.getOrderId() != null
                        && !r.getOrderId().isBlank()).map(UserAwardRecord::getOrderId).findFirst().orElse(null);
    }

    private static RewardClaimResponseDTO unavailable() {
        return RewardClaimResponseDTO.builder().taskId("first_draw").title("首次参与抽奖")
                .state("unavailable").message("奖励中心尚未开放").build();
    }

    private void requireStorage() { if (!storageEnabled) throw invalid("奖励中心尚未开放"); }
    private static void validateUser(String userId) {
        if (userId == null || userId.isBlank() || userId.length() > 32) throw invalid("奖励用户标识不符合当前账户范围");
    }
    private static void validateIdentifiers(String userId, String claimId, String operationId) {
        validateUser(userId);
        if (claimId == null || !claimId.matches("[a-f0-9]{32}") || operationId == null
                || operationId.length() > 64 || !operationId.matches(claimId + ":[1-9][0-9]*"))
            throw invalid("奖励操作标识非法");
    }
    private static <T> T response(Response<T> response) {
        if (response == null || !ResponseCode.SUCCESS.getCode().equals(response.getCode()) || response.getData() == null)
            throw unknown("账户奖励操作暂时无法确认，请按原操作查询");
        return response.getData();
    }
    private static AppException invalid(String message) { return new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(), message); }
    private static AppException unknown(String message) { return new AppException(ResponseCode.UN_ERROR.getCode(), message); }
}
