package com.dyx.market.starter.web.config;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Jackson 2 的 {@link ObjectMapper} 自动配置。
 * <p>
 * Spring Boot 4 的内置 Jackson 自动配置已切换到 Jackson 3（tools.jackson），
 * 而本仓库的应用层（chatbot invocation 等）与 Retrofit/jjwt 生态仍运行在
 * Jackson 2 上。这里补回 Jackson 2 的共享 {@code ObjectMapper} bean，
 * 语义对齐 Boot 3 默认值（忽略未知字段，通过 ServiceLoader 注册 jsr310 等模块）。
 * 待生态完成 Jackson 3 适配后，此配置可整体移除。
 */
@AutoConfiguration
@ConditionalOnClass(ObjectMapper.class)
public class Jackson2ObjectMapperAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(ObjectMapper.class)
    public ObjectMapper objectMapper(ObjectProvider<com.fasterxml.jackson.databind.Module> modules) {
        ObjectMapper mapper = new ObjectMapper();
        mapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
        mapper.findAndRegisterModules();
        modules.forEach(mapper::registerModule);
        return mapper;
    }
}
