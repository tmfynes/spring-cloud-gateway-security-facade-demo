package com.example.mgmt.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * No CORS mappings are registered: the SPA is same-origin only (served from {@code
 * classpath:/static/} by this same app) and the API must not be callable cross-origin.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {
}
