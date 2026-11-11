package dz.erp.backend.shared.tenant;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.transaction.autoconfigure.TransactionManagerCustomizers;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Replaces Spring Boot's default JPA transaction manager with {@link TenantAwareJpaTransactionManager}.
 * Boot creates its own only when no transaction manager bean exists, so it steps back automatically.
 * The bean is built exactly like Boot's (same name, same customizers, e.g. spring.transaction.* properties);
 * the EntityManagerFactory is found by the transaction manager itself in the bean factory.
 */
@Configuration(proxyBeanMethods = false)
class TenantTransactionConfiguration {

	@Bean
	PlatformTransactionManager transactionManager(ObjectProvider<TransactionManagerCustomizers> customizers) {
		TenantAwareJpaTransactionManager transactionManager = new TenantAwareJpaTransactionManager();
		customizers.ifAvailable(c -> c.customize(transactionManager));
		return transactionManager;
	}

}
