package com.dyx.market.market.platform;

import com.dyx.market.trigger.api.support.AssetCommands;
import java.util.Set;

final class PlatformPublicationPolicy {
    private PlatformPublicationPolicy() {}
    static void require(Object command) {
        if (command == null) throw AssetCommands.invalid("发布内容不能为空");
    }
    static void state(String value) {
        if (value == null || !Set.of("ACTIVE", "PAUSED").contains(value)) throw AssetCommands.invalid("发布状态非法");
    }
    static void window(long start, long end) {
        if (start < 1 || end <= start || end - start > 90L * 86400000) throw AssetCommands.invalid("窗口须明确且不超过90天");
    }
}
