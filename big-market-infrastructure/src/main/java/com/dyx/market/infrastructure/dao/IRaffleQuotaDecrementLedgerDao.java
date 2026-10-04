package com.dyx.market.infrastructure.dao;

import com.dyx.market.infrastructure.dao.po.RaffleQuotaDecrementLedger;
import com.dyx.market.middleware.db.router.annotation.DBRouter;
import com.dyx.market.middleware.db.router.annotation.DBRouterStrategy;
import org.apache.ibatis.annotations.Mapper;

/**
 * 活动配额扣减幂等账本 {@code raffle_quota_decrement_ledger_{000..003}} 的 DAO。
 * <p>
 * INSERT 与配额扣减在同一 {@code transactionTemplate} 事务内执行；
 * 重复键必须读取原状态：applied 才表示原扣减生效；rolled_back 表示原号已取消。
 */
@Mapper
@DBRouterStrategy(splitTable = true)
public interface IRaffleQuotaDecrementLedgerDao {

    @DBRouter
    void insert(RaffleQuotaDecrementLedger ledger);

    /** Create a cancellation fence, or acquire an exclusive lock without changing original fields. */
    @DBRouter
    void insertRollbackTombstone(RaffleQuotaDecrementLedger ledger);

    /** Current locking read after a duplicate INSERT; shares its existing duplicate-key lock. */
    @DBRouter
    RaffleQuotaDecrementLedger queryByKeyForShare(RaffleQuotaDecrementLedger query);

    @DBRouter
    RaffleQuotaDecrementLedger queryByKey(RaffleQuotaDecrementLedger query);

    @DBRouter
    int updateStatusToRolledBack(RaffleQuotaDecrementLedger query);

}
