package dz.erp.backend;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Test database: a throw-away PostgreSQL 18 container (same image as compose.yaml).
 * <p>
 * Same roles as dev / production:
 * <ul>
 *   <li>Flyway migrates as the container's owner role (its superuser, like "erp" in dev), so V10 can create
 *       erp_app and afterMigrate.sql can set its password;</li>
 *   <li>the application DataSource keeps {@code username: erp_app} and
 *       {@code password: ${ERP_APP_DB_PASSWORD:erp_app_dev}} from application.yaml: only the URL is replaced.</li>
 * </ul>
 * So tests run as erp_app, with Row-Level Security enforced exactly like production.
 * <p>
 * Not {@code @ServiceConnection} on purpose: it would replace the DataSource AND Flyway credentials with the
 * container's superuser, and the app would ignore RLS in tests.
 * <p>
 * PDF printing: a Gotenberg container, the SAME image and options as compose.yaml ({@link GotenbergTestContainer},
 * checked by {@code GotenbergImageTests}); {@code erp.gotenberg.url} points to it.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	PostgreSQLContainer postgresContainer() {
		return new PostgreSQLContainer(DockerImageName.parse("postgres:18"));
	}

	@Bean
	GenericContainer<?> gotenbergContainer() {
		return GotenbergTestContainer.create();
	}

	@Bean
	DynamicPropertyRegistrar gotenbergProperties(GenericContainer<?> gotenbergContainer) {
		return registry -> registry.add("erp.gotenberg.url", () -> GotenbergTestContainer.url(gotenbergContainer));
	}

	@Bean
	DynamicPropertyRegistrar databaseProperties(PostgreSQLContainer postgres) {
		return registry -> {
			registry.add("spring.datasource.url", postgres::getJdbcUrl);
			registry.add("spring.flyway.url", postgres::getJdbcUrl);
			registry.add("spring.flyway.user", postgres::getUsername);
			registry.add("spring.flyway.password", postgres::getPassword);
			// The whole suite logs in from ONE address (MockMvc: 127.0.0.1) and many tests type wrong passwords on
			// purpose: the per-IP login limit (10 failures / 5 min) is lifted here. The limit itself is tested by
			// LoginRateLimiterTests and, with the real values, by NonSuperuserOwnerProductionTests.
			registry.add("erp.login-rate-limit.max-failures-per-ip", () -> "1000000");
		};
	}

}
