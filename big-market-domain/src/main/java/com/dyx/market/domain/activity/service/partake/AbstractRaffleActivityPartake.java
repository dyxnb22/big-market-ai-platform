package com.dyx.market.domain.activity.service.partake;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.activity.model.aggregate.CreatePartakeOrderAggregate;
import com.dyx.market.domain.activity.model.entity.ActivityEntity;
import com.dyx.market.domain.activity.model.entity.PartakeRaffleActivityEntity;
import com.dyx.market.domain.activity.model.entity.UserRaffleOrderEntity;
import com.dyx.market.domain.activity.model.valobj.ActivityStateVO;
import com.dyx.market.domain.activity.adapter.repository.IActivityRepository;
import com.dyx.market.domain.activity.service.IRaffleActivityPartakeService;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import lombok.extern.slf4j.Slf4j;

import java.util.Date;

/**
 * @author Fuzhengwei bugstack.cn @小傅哥
 * @description 抽奖活动参与抽奖类
 * @create 2024-04-05 07:53
 */
@Slf4j
public abstract class AbstractRaffleActivityPartake implements IRaffleActivityPartakeService {

    protected final IActivityRepository activityRepository;

    public AbstractRaffleActivityPartake(IActivityRepository activityRepository) {
        this.activityRepository = activityRepository;
    }

    @Override
    public void createAcceptedOrder(UserRaffleOrderEntity order) {
        CreatePartakeOrderAggregate aggregate = doFilterAccount(order.getUserId(), order.getActivityId(), order.getOrderTime());
        aggregate.setUserRaffleOrderEntity(order);
        doSaveAcceptedPartakeOrder(aggregate);
    }

    @Override
    public UserRaffleOrderEntity createOrder(String userId, Long activityId) {
        return createOrder(PartakeRaffleActivityEntity.builder()
                .userId(userId)
                .activityId(activityId)
                .build());
    }

    /**
     * 创建或复用抽奖参与单。
     * <p>若存在同用户/活动的 {@code create} 状态未使用订单（{@code queryNoUsedRaffleOrder}），
     * 直接返回该订单而不重复扣额度 — partake 幂等路径。</p>
     */
    @Override
    public UserRaffleOrderEntity createOrder(PartakeRaffleActivityEntity partakeRaffleActivityEntity) {
        // 0. 基础信息
        String userId = partakeRaffleActivityEntity.getUserId();
        Long activityId = partakeRaffleActivityEntity.getActivityId();
        Date currentDate = new Date();
        log.info("创建活动抽奖单开始 userId:{} activityId:{}", userId, activityId);
        // 1. 活动查询
        ActivityEntity activityEntity = activityRepository.queryRaffleActivityByActivityId(activityId);

        // 校验；活动状态
        if (!ActivityStateVO.open.equals(activityEntity.getState())) {
            log.error("创建活动抽奖单失败，活动状态未开启 activityId:{} state:{}", activityId, activityEntity.getState());
            throw new AppException(ResponseCode.ACTIVITY_STATE_ERROR.getCode(), ResponseCode.ACTIVITY_STATE_ERROR.getInfo());
        }
        // 校验；活动日期「开始时间 <- 当前时间 -> 结束时间」
        if (activityEntity.getBeginDateTime().after(currentDate) || activityEntity.getEndDateTime().before(currentDate)) {
            log.error("创建活动抽奖单失败，活动时间未开始 activityId:{} state:{}", activityId, activityEntity.getState());
            throw new AppException(ResponseCode.ACTIVITY_DATE_ERROR.getCode(), ResponseCode.ACTIVITY_DATE_ERROR.getInfo());
        }

        // 2. 查询未被使用的活动参与订单记录
        UserRaffleOrderEntity userRaffleOrderEntity = activityRepository.queryNoUsedRaffleOrder(partakeRaffleActivityEntity);
        if (null != userRaffleOrderEntity) {
            log.info("创建参与活动订单存在 userId:{} activityId:{} userRaffleOrderEntity:{}", userId, activityId, JsonUtils.toJSONString(userRaffleOrderEntity));
            return userRaffleOrderEntity;
        }

        // 3. 额度账户过滤&返回账户构建对象
        CreatePartakeOrderAggregate createPartakeOrderAggregate = this.doFilterAccount(userId, activityId, currentDate);

        // 4. 构建订单
        UserRaffleOrderEntity userRaffleOrder = this.buildUserRaffleOrder(userId, activityId, currentDate);

        // 5. 填充抽奖单实体对象
        createPartakeOrderAggregate.setUserRaffleOrderEntity(userRaffleOrder);

        // 6. 保存聚合对象 - flag=false: 本地事务含quota扣减; flag=true: quota已通过port扣减，仅存订单
        doSavePartakeOrder(createPartakeOrderAggregate);
        log.info("创建活动抽奖单完成 userId:{} activityId:{} orderId:{}", userId, activityId, userRaffleOrder.getOrderId());
        // 7. 返回订单信息
        return userRaffleOrder;
    }

    protected abstract CreatePartakeOrderAggregate doFilterAccount(String userId, Long activityId, Date currentDate);

    protected abstract UserRaffleOrderEntity buildUserRaffleOrder(String userId, Long activityId, Date currentDate);

    /**
     * 持久化参与订单聚合。
     *
     * <p>默认调用本地 {@code saveCreatePartakeOrderAggregate}，在一个事务中完成额度扣减和
     * 订单写入；子类可覆盖该方法，在写订单前按配置执行远程额度扣减（B14+）。</p>
     */
    protected void doSavePartakeOrder(CreatePartakeOrderAggregate aggregate) {
        activityRepository.saveCreatePartakeOrderAggregate(aggregate);
    }

    protected void doSaveAcceptedPartakeOrder(CreatePartakeOrderAggregate aggregate) {
        doSavePartakeOrder(aggregate);
    }

}
