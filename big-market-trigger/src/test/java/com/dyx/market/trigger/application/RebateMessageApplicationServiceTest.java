package com.dyx.market.trigger.application;

import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * GOV-C03：send_rebate 重放、INDEX_DUP（以及 SKU 库存重复处理）对消费者都应是无害的。
 */
public class RebateMessageApplicationServiceTest {

    private final RebateMessageApplicationService service = new RebateMessageApplicationService();

    @Test
    public void isBenignConsumerError_indexDup() {
        assertTrue(service.isBenignConsumerError(
                new AppException(ResponseCode.INDEX_DUP.getCode(), ResponseCode.INDEX_DUP.getInfo())));
    }

    @Test
    public void isBenignConsumerError_activitySkuStock_isRetryable() {
        assertFalse(service.isBenignConsumerError(
                new AppException(ResponseCode.ACTIVITY_SKU_STOCK_ERROR.getCode(),
                        ResponseCode.ACTIVITY_SKU_STOCK_ERROR.getInfo())));
    }

    @Test
    public void isBenignConsumerError_otherCodesAreNotBenign() {
        assertFalse(service.isBenignConsumerError(
                new AppException(ResponseCode.ILLEGAL_PARAMETER.getCode(),
                        ResponseCode.ILLEGAL_PARAMETER.getInfo())));
        assertFalse(service.isBenignConsumerError(
                new AppException(ResponseCode.UN_ERROR.getCode(), ResponseCode.UN_ERROR.getInfo())));
    }
}
