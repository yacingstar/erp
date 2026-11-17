package dz.erp.backend.shared.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.Profiles;

/**
 * Profile "prod" only (SPRING_PROFILES_ACTIVE=prod, deploy/compose.prod.yaml): BEFORE anything starts (no database
 * connection, no Flyway), every required environment variable must be set, and none may hold a dev default. Otherwise
 * the application stops at once with ONE clear message listing every problem ({@link ProductionSettingsFailureAnalyzer}
 * prints it as "APPLICATION FAILED TO START").
 * <p>
 * application.yaml has dev defaults (local Docker database, erp / erp, erp_app_dev); application-prod.yaml replaces
 * them by these variables WITHOUT default, and this check makes sure they are really there. Never prints a value.
 * <p>
 * Registered in META-INF/spring.factories; runs after the configuration files are read (so the profile is known).
 */
public class ProductionSettingsCheck implements EnvironmentPostProcessor, Ordered {

	/** The variables the prod profile needs, with what they are for (shown when one is missing). */
	static final Map<String, String> REQUIRED = requiredVariables();

	private static Map<String, String> requiredVariables() {
		Map<String, String> map = new LinkedHashMap<>();
		map.put("ERP_DB_URL", "JDBC URL of the database (jdbc:postgresql://postgres:5432/erp)");
		map.put("ERP_DB_OWNER_USER", "owner role used by Flyway (erp_owner)");
		map.put("ERP_DB_OWNER_PASSWORD", "password of the owner role");
		map.put("ERP_APP_DB_PASSWORD", "password of erp_app, the role the application connects with");
		map.put("ERP_GOTENBERG_URL", "URL of the PDF service (http://gotenberg:3000)");
		map.put("ERP_PUBLIC_BASE_URL", "public address of the ERP (https://erp.example.dz)");
		map.put("ERP_TRUSTED_PROXY_REGEX", "IP of the reverse proxy whose X-Forwarded-* headers are believed");
		return java.util.Collections.unmodifiableMap(map);          // keeps the order (Map.copyOf would not)
	}

	/** Dev-only values of application.yaml / compose.yaml: refused in production. */
	private static final Map<String, List<String>> DEV_VALUES = Map.of(
			"ERP_DB_OWNER_PASSWORD", List.of("erp"),
			"ERP_APP_DB_PASSWORD", List.of("erp_app_dev"));

	@Override
	public int getOrder() {
		return Ordered.LOWEST_PRECEDENCE;            // after ConfigDataEnvironmentPostProcessor (profiles known)
	}

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		if (!environment.acceptsProfiles(Profiles.of("prod"))) {
			return;
		}
		List<String> problems = problems(name -> environment.getProperty(name));
		if (!problems.isEmpty()) {
			throw new ProductionSettingsException(problems);
		}
	}

	/** Every problem found (empty = OK). {@code values}: variable name → its value or null. */
	static List<String> problems(java.util.function.Function<String, String> values) {
		List<String> problems = new ArrayList<>();
		REQUIRED.forEach((name, purpose) -> {
			String value = values.apply(name);
			if (value == null || value.isBlank()) {
				problems.add(name + " is missing (" + purpose + ")");
			}
			else if (DEV_VALUES.getOrDefault(name, List.of()).contains(value)) {
				problems.add(name + " has the DEV default value: set a real secret (openssl rand -hex 32)");
			}
		});
		String appPassword = values.apply("ERP_APP_DB_PASSWORD");
		if (appPassword != null && appPassword.contains("'")) {
			problems.add("ERP_APP_DB_PASSWORD must not contain a single quote (it is pasted into an SQL literal by "
					+ "db/migration/afterMigrate.sql)");
		}
		String baseUrl = values.apply("ERP_PUBLIC_BASE_URL");
		if (baseUrl != null && !baseUrl.isBlank() && !baseUrl.startsWith("https://")) {
			problems.add("ERP_PUBLIC_BASE_URL must start with https:// (got another scheme)");
		}
		return problems;
	}

	/** Thrown when the prod profile is started without its settings. */
	public static class ProductionSettingsException extends IllegalStateException {

		private final List<String> problems;

		ProductionSettingsException(List<String> problems) {
			super("Production settings missing or unsafe: " + String.join("; ", problems));
			this.problems = List.copyOf(problems);
		}

		public List<String> problems() {
			return problems;
		}

	}

}
