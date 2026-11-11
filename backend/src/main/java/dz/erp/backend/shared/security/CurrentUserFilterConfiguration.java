package dz.erp.backend.shared.security;

import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Registers {@link CurrentUserFilter} just after the Spring Security filter chain.
 * <p>
 * Spring Security runs as one servlet filter at order {@code SecurityFilterProperties.DEFAULT_FILTER_ORDER}
 * (-100). Order -99 = the next filter: by then the user is authenticated (or not), and Spring Security's
 * context is still set (it is cleared only when the whole chain returns).
 * Spring Session's filter runs much earlier (it must load the session first).
 */
@Configuration(proxyBeanMethods = false)
class CurrentUserFilterConfiguration {

	static final int ORDER = SecurityFilterProperties.DEFAULT_FILTER_ORDER + 1;

	@Bean
	FilterRegistrationBean<CurrentUserFilter> currentUserFilter() {
		FilterRegistrationBean<CurrentUserFilter> registration = new FilterRegistrationBean<>(new CurrentUserFilter());
		registration.setOrder(ORDER);
		registration.addUrlPatterns("/*");
		return registration;
	}

}
