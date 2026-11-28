package com.thanhdatpb.listingguard.api.perf;

import java.lang.reflect.Proxy;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Wraps the application's data source so that {@link QueryCounter} sees every statement. Import it next to {@code TestcontainersConfig} in the test that
 * counts; the other tests keep their cached contexts. The wrapper delegates everything and writes to a list only while a count is running.
 */
@TestConfiguration(proxyBeanMethods = false)
public class CountingDataSourceConfig {

    @Bean
    static BeanPostProcessor countingDataSource() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                return bean instanceof DataSource dataSource && !Proxy.isProxyClass(bean.getClass()) ? QueryCounter.wrap(dataSource) : bean;
            }
        };
    }
}
