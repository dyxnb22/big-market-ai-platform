package com.dyx.market.starter.dubbo.tracing;

import io.micrometer.observation.ObservationRegistry;
import org.apache.dubbo.common.URL;
import org.apache.dubbo.rpc.Filter;
import org.apache.dubbo.rpc.cluster.filter.ClusterFilter;
import org.apache.dubbo.rpc.model.ApplicationModel;
import org.apache.dubbo.rpc.model.FrameworkModel;
import org.apache.dubbo.tracing.filter.ObservationReceiverFilter;
import org.apache.dubbo.tracing.filter.ObservationSenderFilter;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ObservationFilterActivationTest {

    @Test
    void rpcObservationFiltersActivateAgainstTheCurrentMicrometerApi() {
        ApplicationModel application = FrameworkModel.defaultModel().newApplication();
        try {
            application.getBeanFactory().registerBean(ObservationRegistry.create());
            URL url = URL.valueOf("dubbo://127.0.0.1:20880/audit.Service")
                    .setScopeModel(application.getDefaultModule());
            var senders = application.getDefaultModule().getExtensionLoader(ClusterFilter.class)
                    .getActivateExtension(url, "reference.filter", "consumer");
            var receivers = application.getDefaultModule().getExtensionLoader(Filter.class)
                    .getActivateExtension(url, "service.filter", "provider");
            assertEquals(1, senders.stream().filter(ObservationSenderFilter.class::isInstance).count(),
                    "Exactly one observation filter must handle outgoing RPC calls");
            assertEquals(1, receivers.stream().filter(ObservationReceiverFilter.class::isInstance).count(),
                    "Exactly one observation filter must handle incoming RPC calls");
        } finally {
            application.destroy();
        }
    }
}
