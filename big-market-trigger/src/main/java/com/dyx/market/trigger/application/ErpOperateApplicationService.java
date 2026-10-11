package com.dyx.market.trigger.application;

import com.dyx.market.types.util.JsonUtils;
import com.dyx.market.domain.activity.adapter.repository.IActivityRepository;
import com.dyx.market.domain.activity.model.entity.RaffleActivityStageEntity;
import com.dyx.market.domain.activity.model.valobj.ActivityStateVO;
import com.dyx.market.domain.activity.service.IRaffleActivityStageService;
import com.dyx.market.domain.activity.service.armory.IActivityArmory;
import com.dyx.market.domain.strategy.service.armory.IStrategyArmory;
import com.dyx.market.trigger.api.dto.RaffleActivityStageResponseDTO;
import com.dyx.market.trigger.api.dto.UpdateStageActivity2ActiveRequestDTO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import jakarta.annotation.Resource;
import java.util.ArrayList;
import java.util.List;

/**
 * ERP 运营应用服务：查询 ES 抽奖单、上架活动生效与阶段列表。
 */
@Slf4j
@Service
public class ErpOperateApplicationService {

    private static final int MAX_RESULT_LIMIT = 100;

    @Resource
    private IRaffleActivityStageService raffleActivityStageService;
    @Resource
    private IActivityArmory activityArmory;
    @Resource
    private IStrategyArmory strategyArmory;
    @Resource
    private IActivityRepository activityRepository;

    @Transactional(rollbackFor = Exception.class)
    public boolean updateStageActivity2Active(UpdateStageActivity2ActiveRequestDTO requestDTO) {
        Long id = requestDTO.getId();
        log.info("更新上架活动状态为生效开始 id:{}", id);
        Long activityId = raffleActivityStageService.queryStageActivity2ActiveById(id);
        boolean skuAssembled = activityArmory.assembleActivitySkuByActivityId(activityId);
        if (!skuAssembled) {
            throw new IllegalStateException("活动 SKU 装配失败，拒绝发布 activityId=" + activityId);
        }
        boolean strategyAssembled = strategyArmory.assembleLotteryStrategyByActivityId(activityId);
        if (!strategyAssembled) {
            throw new IllegalStateException("策略装配失败，拒绝发布 activityId=" + activityId);
        }
        log.info("更新上架活动状态为装配完成 activityId:{} skuAssembled:{} strategyAssembled:{}", activityId, skuAssembled, strategyAssembled);
        raffleActivityStageService.updateStageActivity2Active(id);
        activityRepository.updateRaffleActivityState(activityId, ActivityStateVO.open.getCode());
        log.info("更新上架活动状态为生效完成 activityId:{}", activityId);
        return true;
    }

    @Transactional(rollbackFor = Exception.class)
    public boolean updateStageActivity2Expire(UpdateStageActivity2ActiveRequestDTO requestDTO) {
        Long id = requestDTO.getId();
        log.info("更新上架活动状态为下架开始 id:{}", id);
        Long activityId = raffleActivityStageService.queryStageActivity2ActiveById(id);
        raffleActivityStageService.updateStageActivity2Expire(id);
        activityRepository.updateRaffleActivityState(activityId, ActivityStateVO.close.getCode());
        log.info("更新上架活动状态为下架完成 activityId:{}", activityId);
        return true;
    }

    public List<RaffleActivityStageResponseDTO> queryStageList() {
        List<RaffleActivityStageResponseDTO> result = new ArrayList<>();
        List<RaffleActivityStageEntity> entities = raffleActivityStageService.queryStageActivityList();
        for (RaffleActivityStageEntity stage : entities) {
            result.add(RaffleActivityStageResponseDTO.builder()
                    .id(stage.getId())
                    .channel(stage.getChannel())
                    .source(stage.getSource())
                    .activityId(stage.getActivityId())
                    .state(stage.getState())
                    .build());
        }
        log.info("查询上架活动数据 {}", JsonUtils.toJSONString(result));
        return result;
    }
}
