package com.systemdesign.ratelimiter.config;

import com.systemdesign.ratelimiter.filter.RateLimiterFilter;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

@Configuration
public class FilterConfig {

    @Bean
    FilterRegistrationBean<RateLimiterFilter> rateLimiterFilterRegistration(RateLimiterFilter filter) {
        FilterRegistrationBean<RateLimiterFilter> registration = new FilterRegistrationBean<>();
        registration.setFilter(filter);
        registration.addUrlPatterns("/api/*");
        registration.setOrder(0);
        return registration;
    }
}

/*
Your RateLimiterFilter is already a Spring bean because it has:

@Component
public class RateLimiterFilter extends OncePerRequestFilter

But just creating a filter bean is not always enough when you want to control:

Which URL pattern should this filter apply to?
What should be the filter execution order?

So FilterConfig.java explicitly registers the filter.

Meaning:

RateLimiterFilter should run only for APIs starting with /api/
*/