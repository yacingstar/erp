package dz.erp.backend.platform.onboarding;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** The CLIs' database settings: dev defaults on a PC, NO default in the production container (report 25). */
class CliDbSettingsTests {

	@Test
	void devDefaultsOutsideProduction() {
		OnboardingCli.DbSettings db = OnboardingCli.DbSettings.fromEnvironment(Map.of());
		assertThat(db.url()).isEqualTo("jdbc:postgresql://localhost:5432/erp");
		assertThat(db.user()).isEqualTo("erp");
	}

	@Test
	void productionRequiresTheThreeVariables() {
		assertThatThrownBy(() -> OnboardingCli.DbSettings.fromEnvironment(Map.of("SPRING_PROFILES_ACTIVE", "prod",
				"ERP_DB_URL", "jdbc:postgresql://postgres:5432/erp")))
			.isInstanceOf(IllegalArgumentException.class)
			.hasMessageContaining("ERP_DB_OWNER_USER").hasMessageContaining("ERP_DB_OWNER_PASSWORD")
			.hasMessageNotContaining("ERP_DB_URL,");
		OnboardingCli.DbSettings db = OnboardingCli.DbSettings.fromEnvironment(Map.of("SPRING_PROFILES_ACTIVE",
				"default, prod", "ERP_DB_URL", "jdbc:postgresql://postgres:5432/erp", "ERP_DB_OWNER_USER", "erp_owner",
				"ERP_DB_OWNER_PASSWORD", "secret"));
		assertThat(db.user()).isEqualTo("erp_owner");
	}

}
