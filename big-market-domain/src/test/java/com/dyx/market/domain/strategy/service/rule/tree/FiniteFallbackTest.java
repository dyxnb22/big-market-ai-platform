package com.dyx.market.domain.strategy.service.rule.tree;

import com.dyx.market.domain.strategy.repository.IStrategyRepository;
import com.dyx.market.domain.strategy.model.valobj.StrategyAwardStockKeyVO;
import com.dyx.market.domain.strategy.service.rule.tree.impl.RuleFiniteFallbackLogicTreeNode;
import com.dyx.market.types.enums.ResponseCode;
import com.dyx.market.types.exception.AppException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

public class FiniteFallbackTest {
    @Test public void fallbackMustReserveItsOwnFiniteStockUnderTheOriginalOrder() {
        var stocks = mock(IStrategyRepository.class);
        var reservation = StrategyAwardStockKeyVO.builder().strategyId(9L).awardId(2).reservationId("original").lockSurplus(0L).build();
        when(stocks.reserveFallbackAwardStock(9L, 2, null, "original")).thenReturn(reservation);
        var result = new RuleFiniteFallbackLogicTreeNode(stocks).logic("u", 9L, 1, "2", null, "original");
        assertSame(reservation, result.getStrategyAwardVO().getStockReservation()); assertTrue(result.getStrategyAwardVO().getStockReserved());
        assertEquals(Integer.valueOf(2), result.getStrategyAwardVO().getAwardId());
    }
    @Test public void exhaustionDoesNotProduceAnUnlimitedPrize() {
        var node = new RuleFiniteFallbackLogicTreeNode(mock(IStrategyRepository.class));
        AppException error = assertThrows(AppException.class, () -> node.logic("u", 9L, 1, "2", null, "original"));
        assertEquals(ResponseCode.POOL_STOCK_EXHAUSTED.getCode(), error.getCode());
    }
}
