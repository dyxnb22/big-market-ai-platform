package com.dyx.market.market.platform;

import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.util.Map;
import static com.dyx.market.market.platform.PlatformPublicationPolicy.*;

@Service
@ConditionalOnProperty(name = "platform.growth.storage-enabled", havingValue = "true")
public class ResourceProductPublicationService {
    private final PlatformStore store;
    public ResourceProductPublicationService(PlatformStore store) { this.store = store; }

    public Object publish(String actor, PlatformCommands.Product command) {
        require(command); AssetCommands.identifier(command.productId(), 64); AssetCommands.identifier(command.physicalId(), 64);
        store.text(command.title(), 128); state(command.state()); AssetCommands.amount(command.units()); AssetCommands.amount(command.priceCredit());
        AssetCommands.amount(command.estimatedCostPerGrant()); AssetCommands.amount(command.estimatedSupplyBudget());
        if (command.model() == null || !command.model().matches("[A-Za-z0-9._:/-]{1,128}") || command.currency() == null || !command.currency().matches("[A-Z]{3,8}")
                || command.units().signum() == 0 || command.version() < 1 || command.durationDays() < 1 || command.durationDays() > 90
                || command.maximumGrants() < 1 || command.maximumGrants() > 1000 || command.estimatedCostPerGrant().signum() == 0
                || command.estimatedCostPerGrant().multiply(BigDecimal.valueOf(command.maximumGrants())).compareTo(command.estimatedSupplyBudget()) > 0)
            throw AssetCommands.invalid("权益商品须有明确模型、期限及供给估算名额");
        return store.centralTransaction(() -> {
            var models = store.jdbc.queryForList("SELECT snapshot_json FROM ai_model WHERE model_id=? AND state='ACTIVE'", command.model());
            if (models.isEmpty()) throw AssetCommands.invalid("商品指定模型未开放");
            var snapshot = store.decode((String) models.get(0).get("snapshot_json"), Map.class);
            if (!command.physicalId().equals(snapshot.get("resourceId"))) throw AssetCommands.invalid("商品须绑定模型当前物理供给");
            var capacity = store.jdbc.queryForList("SELECT currency,cost_budget-held_cost-used_cost AS remaining FROM supplier_capacity WHERE resource_id=? FOR UPDATE", command.physicalId());
            if (capacity.isEmpty() || !command.currency().equals(capacity.get(0).get("currency")) || command.estimatedSupplyBudget().compareTo((BigDecimal) capacity.get(0).get("remaining")) > 0)
                throw AssetCommands.invalid("商品名额估算超过当前供给成本预算");
            if (!store.jdbc.queryForList("SELECT product_id FROM resource_product WHERE product_id=? AND version=?", command.productId(), command.version()).isEmpty()) throw AssetCommands.invalid("权益商品版本不能覆盖");
            store.jdbc.update("INSERT INTO resource_product (product_id,version,title,model_id,physical_id,allowance_units,price_credit,duration_days,maximum_grants,estimated_cost_per_grant,currency,estimated_supply_budget,state) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    command.productId(), command.version(), command.title(), command.model(), command.physicalId(), command.units(), command.priceCredit(), command.durationDays(), command.maximumGrants(), command.estimatedCostPerGrant(), command.currency(), command.estimatedSupplyBudget(), command.state());
            store.audit(actor, "PRODUCT", command.productId(), command.state(), command.version(), "Issuance estimates are separate from confirmed supplier costs");
            return Map.of("published", true);
        });
    }
}
