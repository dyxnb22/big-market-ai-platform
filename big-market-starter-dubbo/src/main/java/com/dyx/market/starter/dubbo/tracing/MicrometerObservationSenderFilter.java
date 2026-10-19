package com.dyx.market.starter.dubbo.tracing;

import org.apache.dubbo.common.extension.Activate;
import org.apache.dubbo.rpc.model.ApplicationModel;
import org.apache.dubbo.tracing.filter.ObservationSenderFilter;

/** Dubbo 3.3 的默认激活标记引用了 Micrometer 1.17 已移除的内部类。 */
@Activate(group = "consumer", order = Integer.MIN_VALUE + 50,
        onClass = "io.micrometer.observation.ObservationRegistry")
public final class MicrometerObservationSenderFilter extends ObservationSenderFilter {
    public MicrometerObservationSenderFilter(ApplicationModel applicationModel) {
        super(applicationModel);
    }
}
