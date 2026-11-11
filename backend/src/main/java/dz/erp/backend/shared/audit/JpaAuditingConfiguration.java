package dz.erp.backend.shared.audit;

import java.time.Instant;
import java.util.Optional;

import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.auditing.DateTimeProvider;
import org.springframework.data.domain.AuditorAware;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

/**
 * Turns on Spring Data JPA auditing for {@link AuditedEntity}:
 * <ul>
 *   <li>who = {@code CurrentUserContext.current().userId()} (empty outside a logged-in request);</li>
 *   <li>when = {@link Instant#now()} (stored in TIMESTAMPTZ columns).</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableJpaAuditing(auditorAwareRef = "currentUserAuditor", dateTimeProviderRef = "auditingDateTimeProvider")
class JpaAuditingConfiguration {

	@Bean
	AuditorAware<Long> currentUserAuditor() {
		return () -> CurrentUserContext.current().map(CurrentUser::userId);
	}

	@Bean
	DateTimeProvider auditingDateTimeProvider() {
		return () -> Optional.of(Instant.now());
	}

}
