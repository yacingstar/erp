package dz.erp.backend.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import dz.erp.backend.BackendApplication;
import dz.erp.backend.shared.config.ProductionSettingsCheck.ProductionSettingsException;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.diagnostics.FailureAnalysis;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

/** Profile "prod" without its settings: the start stops at once, with every problem in one clear message. */
class ProductionSettingsCheckTests {

	private static Map<String, String> complete() {
		Map<String, String> values = new HashMap<>();
		values.put("ERP_DB_URL", "jdbc:postgresql://postgres:5432/erp");
		values.put("ERP_DB_OWNER_USER", "erp_owner");
		values.put("ERP_DB_OWNER_PASSWORD", "0123456789abcdef");
		values.put("ERP_APP_DB_PASSWORD", "fedcba9876543210");
		values.put("ERP_GOTENBERG_URL", "http://gotenberg:3000");
		values.put("ERP_PUBLIC_BASE_URL", "https://erp.example.dz");
		values.put("ERP_TRUSTED_PROXY_REGEX", "172\\.30\\.0\\.10");
		return values;
	}

	@Test
	void everySettingPresentAndSafeIsOk() {
		assertThat(ProductionSettingsCheck.problems(complete()::get)).isEmpty();
	}

	@Test
	void eachMissingOrUnsafeSettingIsListed() {
		Map<String, String> values = complete();
		values.remove("ERP_DB_URL");
		values.put("ERP_GOTENBERG_URL", "  ");
		values.put("ERP_DB_OWNER_PASSWORD", "erp");                      // dev default of compose.yaml
		values.put("ERP_APP_DB_PASSWORD", "erp_app_dev");                // dev default of application.yaml
		values.put("ERP_PUBLIC_BASE_URL", "http://erp.example.dz");
		List<String> problems = ProductionSettingsCheck.problems(values::get);
		assertThat(problems).hasSize(5);
		assertThat(String.join("\n", problems)).contains("ERP_DB_URL is missing").contains("ERP_GOTENBERG_URL is missing")
			.contains("ERP_DB_OWNER_PASSWORD has the DEV default").contains("ERP_APP_DB_PASSWORD has the DEV default")
			.contains("ERP_PUBLIC_BASE_URL must start with https://")
			.doesNotContain("erp_app_dev");                               // never a value in the message
		values.put("ERP_APP_DB_PASSWORD", "with'quote");
		assertThat(ProductionSettingsCheck.problems(values::get)).anyMatch(p -> p.contains("single quote"));
	}

	@Test
	void startingWithTheProdProfileAndNoSettingsFailsBeforeAnythingElse() {
		StandardEnvironment environment = new StandardEnvironment();
		// no system property / environment variable of this machine or JVM may fill a setting by chance
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().addFirst(new MapPropertySource("test", Map.of("spring.main.banner-mode", "off")));
		SpringApplication application = new SpringApplication(BackendApplication.class);
		application.setEnvironment(environment);
		application.setWebApplicationType(WebApplicationType.NONE);
		application.setAdditionalProfiles("prod");
		assertThatThrownBy(application::run).isInstanceOfSatisfying(ProductionSettingsException.class,
				ex -> assertThat(ex.problems()).hasSize(ProductionSettingsCheck.REQUIRED.size()));

		FailureAnalysis analysis = new ProductionSettingsFailureAnalyzer()
			.analyze(new ProductionSettingsException(List.of("ERP_DB_URL is missing (x)")));
		assertThat(analysis.getDescription()).contains("\"prod\" profile").contains("  - ERP_DB_URL is missing");
		assertThat(analysis.getAction()).contains("deploy/.env").contains("DEPLOY.md");
	}

}
