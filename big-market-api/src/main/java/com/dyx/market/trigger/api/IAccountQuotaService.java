package com.dyx.market.trigger.api;

import com.dyx.market.trigger.api.dto.AccountQuotaCreateOrderRequestDTO;
import com.dyx.market.trigger.api.dto.AccountQuotaDecrementRequestDTO;
import com.dyx.market.trigger.api.dto.AccountQuotaRollbackRequestDTO;
import com.dyx.market.trigger.api.dto.AccountQuotaUpdateOrderRequestDTO;
import com.dyx.market.trigger.api.dto.UnpaidActivityOrderResponseDTO;
import com.dyx.market.trigger.api.dto.UserActivityAccountResponseDTO;
import com.dyx.market.trigger.api.response.Response;

/**
 * 跨服务 Dubbo 接口：活动账户额度（quota）操作。
 *
 * <p>接口定义在本模块；Provider 实现在 big-market-account-service。
 * Docker Profile 的 market-service 调用方经 account RPC 写额度；
 * local/test Profile 使用进程内适配器，两种路径的事务边界分别说明。</p>
 */
public interface IAccountQuotaService {

    /**
     * 创建额度充值订单。
     *
     * <p>Docker Profile 的调用方经 Dubbo 使用该 Provider；本地 Profile 由本地适配器提供等价能力。</p>
     */
    Response<UnpaidActivityOrderResponseDTO> createOrder(AccountQuotaCreateOrderRequestDTO request);

    /**
     * 将额度订单标记为已发货（到账）。
     *
     * <p>Docker 调用方经 account RPC 发货；同一 outBusinessNo 重复确认保持幂等。</p>
     */
    Response<Boolean> updateOrder(AccountQuotaUpdateOrderRequestDTO request);

    /**
     * 查询用户在指定活动下的总/日/月额度账户。
     *
     * @param activityId 活动 ID
     * @param userId     用户 ID
     * @return 含总额度、日额度、月额度及各自剩余量的账户信息
     */
    Response<UserActivityAccountResponseDTO> queryActivityAccountEntity(Long activityId, String userId);

    /**
     * 查询用户已参与次数（总额度已消耗量）。
     *
     * @param activityId 活动 ID
     * @param userId     用户 ID
     * @return 已消耗的总参与次数
     */
    Response<Integer> queryRaffleActivityAccountPartakeCount(Long activityId, String userId);

    /**
     * 查询用户今日已参与次数。
     *
     * @param activityId 活动 ID
     * @param userId     用户 ID
     * @return 今日已消耗的参与次数
     */
    Response<Integer> queryRaffleActivityAccountDayPartakeCount(Long activityId, String userId);

    /**
     * 抽奖确认后扣减额度计数器（总/月/日）。
     *
     * <p>幂等：相同 outBusinessNo 重复调用安全；原号已回滚时拒绝再次扣减。
     * Docker 路径要求 account 幂等台账 DDL，并核对原业务号的真实额度效果。</p>
     */
    Response<Boolean> decrementQuota(AccountQuotaDecrementRequestDTO request);

    /**
     * 回滚先前扣减的额度（Saga 补偿）。
     *
     * <p>即使对应 decrementQuota 从未执行也可安全调用；成功前持久封闭原号的迟到扣减。
     * Docker 路径要求 account 幂等台账 DDL，并验证原号取消挡住迟到扣减。</p>
     */
    Response<Boolean> rollbackQuota(AccountQuotaRollbackRequestDTO request);

    /**
     * 按幂等键查询活动额度订单是否已创建（远程写对账）。
     */
    Response<Boolean> existsActivityOrder(String userId, String outBusinessNo);

    /** 按幂等键返回完整的额度订单载荷，包括扣积分所需的 payAmount。 */
    Response<UnpaidActivityOrderResponseDTO> queryActivityOrder(String userId, String outBusinessNo);

    /**
     * 按幂等键查询活动额度订单是否已发货完成（远程写对账）。
     */
    Response<Boolean> isActivityOrderCompleted(String userId, String outBusinessNo);

}
