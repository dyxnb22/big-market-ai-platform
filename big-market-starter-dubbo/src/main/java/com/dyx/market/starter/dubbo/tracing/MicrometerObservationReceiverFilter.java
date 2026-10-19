package com.dyx.market.starter.dubbo.tracing;

import org.apache.dubbo.common.extension.Activate;
import org.apache.dubbo.rpc.model.ApplicationModel;
import org.apache.dubbo.tracing.filter.ObservationReceiverFilter;

/** 使用稳定的公开 Observation API 激活现有 Dubbo 入站观测过滤器。 */
@Activate(group = "provider", order = Integer.MIN_VALUE + 50,
        onClass = "io.micrometer.observation.ObservationRegistry")
public final class MicrometerObservationReceiverFilter extends ObservationReceiverFilter {
    public MicrometerObservationReceiverFilter(ApplicationModel applicationModel) {
        super(applicationModel);
    }
}
