package com.dyx.market.trigger.api;

import com.dyx.market.trigger.api.dto.CreditOrderResponseDTO;
import com.dyx.market.trigger.api.dto.CreditTradeRequestDTO;
import com.dyx.market.trigger.api.dto.CreditTradeReceiptResponseDTO;
import com.dyx.market.trigger.api.response.Response;

import java.math.BigDecimal;
import java.util.List;

/**
 * 跨服务 Dubbo 接口：积分账户操作。
 *
 * <p>接口定义在本模块；Provider 实现在 big-market-account-service。
 * Docker 调用方使用 RPC；dev/local/test 中的进程内实现由各启动器配置选择。</p>
 */
public interface IAccountCreditService {

    /**
     * 创建积分交易订单（赚取或消费积分）。
     *
     * @param request 交易参数：userId、tradeName、tradeType、amount、outBusinessNo
     * @return 成功时返回 orderId
     */
    Response<String> createOrder(CreditTradeRequestDTO request);

    /**
     * 查询用户当前可用积分余额。
     *
     * @param userId 用户 ID
     * @return 可用积分金额
     */
    Response<BigDecimal> queryUserCreditAccount(String userId);

    /**
     * 按幂等键查询积分流水是否已存在（远程写对账）。
     */
    Response<Boolean> existsCreditOrder(String userId, String outBusinessNo);

    /**
     * 查询原交易的订单、方向和金额，以核对已确认的账户结果。
     * NOT_FOUND 不能解释为操作已被永久取消；旧布尔查询保留兼容。
     */
    Response<CreditTradeReceiptResponseDTO> queryCreditTradeReceipt(String userId, String outBusinessNo);

    /**
     * 查询用户积分流水（按交易时间倒序，服务端积分账本展示）。
     *
     * @param userId 用户 ID
     * @param limit  最大返回条数
     * @return 积分流水集合
     */
    Response<List<CreditOrderResponseDTO>> queryUserCreditOrders(String userId, int limit);

}
