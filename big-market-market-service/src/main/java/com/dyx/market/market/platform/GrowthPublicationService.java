package com.dyx.market.market.platform;

import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import static com.dyx.market.market.platform.PlatformPublicationPolicy.*;

@Service
@ConditionalOnProperty(name = "platform.growth.storage-enabled", havingValue = "true")
public class GrowthPublicationService {
    private final PlatformStore store;
    public GrowthPublicationService(PlatformStore store) { this.store = store; }

    public Object channel(String actor, PlatformCommands.Channel command) {
        require(command); AssetCommands.identifier(command.channelId(), 64); AssetCommands.identifier(command.campaignId(), 64);
        window(command.startsAt(), command.endsAt()); state(command.state());
        if (command.version() < 1) throw AssetCommands.invalid("渠道版本非法");
        return store.centralTransaction(() -> {
            var old = store.jdbc.queryForList("SELECT starts_at,ends_at FROM growth_channel WHERE channel_id=? AND campaign_id=? AND version=? FOR UPDATE",
                    command.channelId(), command.campaignId(), command.version());
            if (!old.isEmpty() && (command.startsAt() != PlatformStore.number(old.get(0), "starts_at") || command.endsAt() != PlatformStore.number(old.get(0), "ends_at")))
                throw AssetCommands.invalid("渠道版本和时窗不能覆盖");
            store.jdbc.update("INSERT INTO growth_channel (channel_id,campaign_id,version,starts_at,ends_at,state) VALUES (?,?,?,?,?,?) ON DUPLICATE KEY UPDATE state=VALUES(state)",
                    command.channelId(), command.campaignId(), command.version(), command.startsAt(), command.endsAt(), command.state());
            store.audit(actor, "CHANNEL", command.channelId(), command.state(), command.version(), command.campaignId());
            return Map.of("published", true);
        });
    }

    public Object campaign(String actor, PlatformCommands.Campaign command) {
        require(command); AssetCommands.identifier(command.campaignId(), 64); window(command.startsAt(), command.endsAt()); state(command.state());
        if (command.channelId() != null) AssetCommands.identifier(command.channelId(), 64);
        if (command.maximumRedemptions() < 1 || command.maximumRedemptions() > 10000) throw AssetCommands.invalid("活动名额须为1至10000");
        return store.centralTransaction(() -> {
            var old = store.jdbc.queryForList("SELECT * FROM growth_campaign WHERE campaign_id=? FOR UPDATE", command.campaignId());
            if (old.isEmpty()) {
                store.jdbc.update("INSERT INTO growth_campaign (campaign_id,rule_id,state,starts_at,ends_at,maximum_redemptions,channel_id) VALUES (?,'campaign_code',?,?,?,?,?)",
                        command.campaignId(), command.state(), command.startsAt(), command.endsAt(), command.maximumRedemptions(), command.channelId());
            } else {
                var value = old.get(0);
                if (command.startsAt() != PlatformStore.number(value, "starts_at") || command.endsAt() != PlatformStore.number(value, "ends_at")
                        || command.maximumRedemptions() != PlatformStore.number(value, "maximum_redemptions") || !Objects.equals(command.channelId(), value.get("channel_id")))
                    throw AssetCommands.invalid("活动资格不能因更改配置重新发放");
                store.jdbc.update("UPDATE growth_campaign SET state=? WHERE campaign_id=?", command.state(), command.campaignId());
            }
            store.audit(actor, "CAMPAIGN", command.campaignId(), command.state(), 1, "Bounded campaign publication");
            return Map.of("published", true);
        });
    }

    public Object code(String actor, PlatformCommands.Code command) {
        require(command); store.text(command.code(), 128); AssetCommands.identifier(command.campaignId(), 64);
        if (command.mode() == null || !Set.of("PUBLIC", "ONCE").contains(command.mode())) throw AssetCommands.invalid("活动码须为公开码或一次性码");
        String digest = PlatformStore.hash(command.code().strip());
        return store.centralTransaction(() -> {
            if (store.jdbc.queryForList("SELECT campaign_id FROM growth_campaign WHERE campaign_id=? FOR UPDATE", command.campaignId()).isEmpty()) throw AssetCommands.invalid("活动尚未发布");
            var old = store.jdbc.queryForList("SELECT campaign_id,mode FROM growth_campaign_code WHERE code_digest=?", digest);
            if (!old.isEmpty() && (!command.campaignId().equals(old.get(0).get("campaign_id")) || !command.mode().equals(old.get(0).get("mode")))) throw AssetCommands.invalid("活动码不能跨活动重用或更换类型");
            store.jdbc.update("INSERT IGNORE INTO growth_campaign_code (code_digest,campaign_id,mode,state) VALUES (?,?,?,'ACTIVE')", digest, command.campaignId(), command.mode());
            store.audit(actor, "CAMPAIGN", command.campaignId(), "CODE", 1, command.mode() + " " + digest.substring(0, 12));
            return Map.of("published", true, "code", command.code());
        });
    }

    public Object theme(String actor, PlatformCommands.Theme command) {
        require(command); AssetCommands.identifier(command.themeId(), 64); store.text(command.title(), 128); store.text(command.requirements(), 2000);
        window(command.startsAt(), command.endsAt()); state(command.state());
        if (command.version() < 1 || command.maximumAccepted() < 1 || command.maximumAccepted() > 10000) throw AssetCommands.invalid("主题版本或名额非法");
        return store.centralTransaction(() -> {
            if (!store.jdbc.queryForList("SELECT theme_id FROM contribution_theme WHERE theme_id=? AND version=?", command.themeId(), command.version()).isEmpty()) throw AssetCommands.invalid("主题版本不可覆盖");
            store.jdbc.update("INSERT INTO contribution_theme (theme_id,version,title,requirements,starts_at,ends_at,maximum_accepted,state) VALUES (?,?,?,?,?,?,?,?)",
                    command.themeId(), command.version(), command.title(), command.requirements(), command.startsAt(), command.endsAt(), command.maximumAccepted(), command.state());
            store.audit(actor, "THEME", command.themeId(), command.state(), command.version(), command.requirements());
            return Map.of("published", true);
        });
    }
}
