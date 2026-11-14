package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.junit.jupiter.api.Test;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * V13 on a database that already has tenants (as in production): a throw-away database in the test container is
 * migrated up to V12, filled like the onboarding CLI did before V13, then migrated to the end. Also: the CLI sets
 * role.system_code for new tenants.
 */
class SalesRulesMigrationTests extends IntegrationTestBase {

	@Value("${spring.datasource.password}")
	private String appPassword;

	@Test
	void v13GrantsCreditOverrideToExistingOwnerAndManagerRoles() {
		String database = "v13_check";
		db.sql("DROP DATABASE IF EXISTS " + database).update();
		db.sql("CREATE DATABASE " + database).update();
		try {
			String url = postgres.getJdbcUrl().replaceFirst("/[^/?]+(\\?|$)", "/" + database + "$1");
			flyway(url).target("12").load().migrate();

			JdbcClient old = JdbcClient.create(new DriverManagerDataSource(url, postgres.getUsername(),
					postgres.getPassword()));
			long t1 = tenantWithRoles(old, "Ancien 1");
			long t2 = tenantWithRoles(old, "Ancien 2");

			flyway(url).load().migrate();

			// system codes filled from the names, custom role untouched
			List<Map<String, Object>> roles = old.sql("SELECT tenant_id, name, system_code FROM role ORDER BY id")
				.query().listOfRows();
			for (Map<String, Object> role : roles) {
				String expected = switch ((String) role.get("name")) {
					case "Propriétaire" -> "OWNER";
					case "Gérant" -> "MANAGER";
					case "Caissier" -> "CASHIER";
					case "Magasinier" -> "STOREKEEPER";
					case "Commercial" -> "SALES";
					default -> null;
				};
				assertThat(role.get("system_code")).as("%s", role).isEqualTo(expected);
			}
			// sales.credit_override: OWNER and MANAGER of both tenants, nobody else
			List<String> granted = old.sql("""
					SELECT r.tenant_id || ':' || r.system_code FROM role_permission rp JOIN role r ON r.id = rp.role_id
					 WHERE rp.permission = 'sales.credit_override' ORDER BY 1""").query(String.class).list();
			assertThat(granted).containsExactlyInAnyOrder(t1 + ":OWNER", t1 + ":MANAGER", t2 + ":OWNER", t2 + ":MANAGER");
			// the other permissions are kept
			assertThat(old.sql("SELECT COUNT(*) FROM role_permission WHERE permission = 'sales.view'")
				.query(Long.class).single()).as("4 roles x 2 tenants").isEqualTo(8);
			// company setting with its default; RLS forced again on the role tables
			assertThat(old.sql("SELECT max_discount_pct FROM company WHERE tenant_id = ?").param(t1)
				.query(BigDecimal.class).single()).isEqualByComparingTo("0");
			assertThat(old.sql("SELECT relforcerowsecurity FROM pg_class WHERE relname IN ('role', 'role_permission')")
				.query(Boolean.class).list()).containsOnly(true);
			// one role per system code and tenant
			Long duplicate = old.sql("SELECT COUNT(*) FROM role WHERE tenant_id = ? AND system_code = 'OWNER'")
				.param(t1).query(Long.class).single();
			assertThat(duplicate).isEqualTo(1);
		}
		finally {
			db.sql("DROP DATABASE IF EXISTS " + database + " WITH (FORCE)").update();
		}
	}

	@Test
	void theOnboardingCliSetsTheSystemCodes() {
		Onboarded tenant = onboard("Codes Systeme");
		Map<String, String> codes = new java.util.HashMap<>();
		db.sql("SELECT name, system_code FROM role WHERE tenant_id = ?").param(tenant.tenantId())
			.query(rs -> {
				codes.put(rs.getString("name"), rs.getString("system_code"));
			});
		for (SystemRole role : SystemRole.values()) {
			assertThat(codes.get(role.displayName())).isEqualTo(role.systemCode());
		}
		assertThat(db.sql("""
				SELECT COUNT(*) FROM role_permission rp JOIN role r ON r.id = rp.role_id
				 WHERE r.tenant_id = ? AND rp.permission = 'sales.credit_override'""").param(tenant.tenantId())
			.query(Long.class).single()).as("owner + manager").isEqualTo(2);
	}

	/** Same migrations and placeholder as the app (afterMigrate.sql sets erp_app's password: keep the app's one). */
	private FluentConfiguration flyway(String url) {
		return Flyway.configure()
			.dataSource(url, postgres.getUsername(), postgres.getPassword())
			.locations("classpath:db/migration")
			.placeholders(Map.of("erp_app_password", appPassword));
	}

	/** A tenant as the CLI made it before V13: 5 system roles (names only) + one custom role, a company. */
	private static long tenantWithRoles(JdbcClient jdbc, String name) {
		long tenant = jdbc.sql("INSERT INTO tenant (name, subscription_ends_on) VALUES (?, DATE '2030-12-31') RETURNING id")
			.param(name).query(Long.class).single();
		jdbc.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, ?)").params(tenant, name + " SARL").update();
		for (String role : List.of("Propriétaire", "Gérant", "Caissier", "Magasinier", "Commercial")) {
			long roleId = jdbc.sql("INSERT INTO role (tenant_id, name, is_system) VALUES (?, ?, TRUE) RETURNING id")
				.params(tenant, role).query(Long.class).single();
			if (!role.equals("Magasinier")) {
				jdbc.sql("INSERT INTO role_permission (tenant_id, role_id, permission) VALUES (?, ?, 'sales.view')")
					.params(tenant, roleId).update();
			}
		}
		jdbc.sql("INSERT INTO role (tenant_id, name, is_system) VALUES (?, 'Vendeur maison', FALSE)").param(tenant).update();
		return tenant;
	}

}
