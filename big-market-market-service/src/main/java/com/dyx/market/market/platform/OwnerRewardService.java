package com.dyx.market.market.platform;

import com.dyx.market.market.reward.RewardApplicationService;
import com.dyx.market.market.reward.RewardClaim;
import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class OwnerRewardService {
    private final RewardRepository repository;private final RewardApplicationService delivery;private final BudgetIntents budgets;
    @Value("${rewards.enabled:false}") private boolean enabled;
    public OwnerRewardService(RewardRepository repository,RewardApplicationService delivery,BudgetIntents budgets){this.repository=repository;this.delivery=delivery;this.budgets=budgets;}
    public RewardClaim acceptReserved(String intent,String user,String task,String scope,String window,String source,RewardRepository.Rule rule){
        RewardClaim claim=repository.eligibility(user,task,scope,window);
        if(claim==null)claim=repository.createEligibility(user,task,scope,window,source,rule);
        budgets.transfer(intent,claim);delivery.progress(claim);return repository.find(user,claim.getClaimId());
    }
    public RewardRepository.Rule rule(String task) {var rule=repository.rule(task);if(!enabled||rule==null)throw AssetCommands.invalid("此项奖励尚未发布或已暂停");return rule;}
    public RewardClaim accept(String user,String task,String scope,String window,String source,RewardRepository.Rule snapshot) {
        RewardClaim claim=repository.eligibility(user,task,scope,window);
        if(claim==null)claim=repository.createEligibility(user,task,scope,window,source,snapshot);
        delivery.progress(claim);return repository.find(user,claim.getClaimId());
    }
    public RewardClaim query(String user,String task,String scope,String window){return repository.eligibility(user,task,scope,window);}
}
