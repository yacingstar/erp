package dz.erp.backend.shared.web;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * Registers {@link RequestIdFilter} for every request, as one of the very first filters: before Spring Session
 * (order {@code Integer.MIN_VALUE + 50}) and Spring Security (-100), so even an error while loading the session or
 * a 401 / 403 answered by Spring Security has a request id. Only for REQUEST dispatches (the Spring Boot default):
 * the /error forward of the same request keeps the id of the first pass (request attribute).
 */
@Configuration(proxyBeanMethods = false)
class RequestIdFilterConfiguration {

	static final int ORDER = Ordered.HIGHEST_PRECEDENCE + 20;

	@Bean
	FilterRegistrationBean<RequestIdFilter> requestIdFilter() {
		FilterRegistrationBean<RequestIdFilter> registration = new FilterRegistrationBean<>(new RequestIdFilter());
		registration.setOrder(ORDER);
		registration.addUrlPatterns("/*");
		return registration;
	}

}
