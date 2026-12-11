package com.example.mgmt.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.example.mgmt.cf.CfProperties;
import com.example.mgmt.cf.CloudFoundryOperations;
import com.example.mgmt.cf.LiveCloudFoundryOperations;
import com.example.mgmt.cf.MockCloudFoundryOperations;
import com.example.mgmt.security.AdminTokenFilter;
import com.example.mgmt.service.EventLog;
import com.example.mgmt.service.ManagementFacade;

@Configuration
@EnableConfigurationProperties(CfProperties.class)
public class AppConfig {

    @Bean
    public CloudFoundryOperations cloudFoundryOperations(CfProperties props) {
        return props.isMock() ? new MockCloudFoundryOperations() : new LiveCloudFoundryOperations(props);
    }

    @Bean
    public EventLog eventLog() {
        return new EventLog();
    }

    @Bean
    public ManagementFacade managementFacade(CloudFoundryOperations cf, CfProperties props, EventLog eventLog) {
        return new ManagementFacade(cf, props, eventLog);
    }

    /**
     * In mock mode with no admin token configured, default to "mock-admin-token" (local tests
     * and demos only). In live mode an unset token means no request can ever authenticate,
     * rather than silently accepting an empty credential.
     */
    @Bean
    public FilterRegistrationBean<AdminTokenFilter> adminTokenFilter(
            @Value("${mgmt.admin-token:}") String configuredToken, CfProperties cfProps) {
        String effectiveToken = (configuredToken == null || configuredToken.isBlank()) && cfProps.isMock()
            ? "mock-admin-token" : configuredToken;
        FilterRegistrationBean<AdminTokenFilter> registration = new FilterRegistrationBean<>(new AdminTokenFilter(effectiveToken));
        registration.addUrlPatterns("/api/*");
        return registration;
    }
}
