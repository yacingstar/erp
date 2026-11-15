package dz.erp.backend.platform.onboarding;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.postgresql.PostgreSQLContainer;

import dz.erp.backend.TestcontainersConfiguration;
import dz.erp.backend.platform.onboarding.OnboardingCli.DbSettings;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Outcome;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The platform commands update-tenant and list-tenants (and the new limits of onboard-tenant), run for real against
 * the test database as the owner role, then erp_admin (prompt 22).
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantAdminCliIntegrationTests {

	@Autowired
	private PostgreSQLContainer postgres;

	private JdbcClient owner;

	private Onboarded tenant;

	@BeforeAll
	void createTenant() {
		owner = JdbcClient.create(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
		Outcome outcome = OnboardingTestSupport.run(postgres, "--name", "Tenant Forfait", "--company", "Forfait SARL",
				"--owner-name", "Patron", "--owner-phone", "0564000001", "--subscription-until", "2099-12-31",
				"--max-users", "3", "--max-depots=2");
		assertThat(outcome.exitCode()).as(outcome.err()).isZero();
		assertThat(outcome.out()).contains("Limits  : users 3, depots 2");
		tenant = new Onboarded(tenantId("Tenant Forfait"), 0, "+213564000001", null, outcome.out());
	}

	private long tenantId(String name) {
		return owner.sql("SELECT id FROM tenant WHERE name = ?").param(name).query(Long.class).single();
	}

	private Outcome update(String... args) {
		return capture((out, err) -> TenantAdminCli.updateTenant(args, db(), out, err));
	}

	private Outcome list(String... args) {
		return capture((out, err) -> TenantAdminCli.listTenants(args, db(), out, err));
	}

	private DbSettings db() {
		return new DbSettings(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
	}

	private interface Command {

		int run(PrintStream out, PrintStream err);

	}

	private static Outcome capture(Command command) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		int code = command.run(new PrintStream(out, true, StandardCharsets.UTF_8),
				new PrintStream(err, true, StandardCharsets.UTF_8));
		return new Outcome(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
	}

	private Map<String, Object> row(long tenantId) {
		return owner.sql("SELECT plan, status, subscription_ends_on, max_users, max_depots FROM tenant WHERE id = ?")
			.param(tenantId).query().singleRow();
	}

	@Test
	void onboardingStoresTheLimitsAndUnlimitedIsNull() {
		Outcome limited = OnboardingTestSupport.run(postgres, "--name", "Tenant Limité", "--company", "Limité SARL",
				"--owner-name", "Patron", "--owner-phone", "0564000005", "--subscription-until", "2099-12-31",
				"--max-users=4", "--max-depots", "2");
		assertThat(limited.exitCode()).as(limited.err()).isZero();
		assertThat(row(tenantId("Tenant Limité"))).containsEntry("max_users", 4).containsEntry("max_depots", 2);
		Outcome unlimited = OnboardingTestSupport.run(postgres, "--name", "Tenant Illimité", "--company", "Illimité SARL",
				"--owner-name", "Patron", "--owner-phone", "0564000002", "--subscription-until", "2099-12-31",
				"--max-users", "unlimited");
		assertThat(unlimited.exitCode()).isZero();
		assertThat(row(tenantId("Tenant Illimité"))).containsEntry("max_users", null).containsEntry("max_depots", null);
		assertThat(OnboardingTestSupport.run(postgres, "--name", "Tenant Faux", "--company", "Faux SARL",
				"--owner-name", "Patron", "--owner-phone", "0564000003", "--subscription-until", "2099-12-31",
				"--max-users", "0").exitCode()).isEqualTo(2);
	}

	@Test
	void updateTenantChangesOnlyTheGivenColumnsPrintsOldToNewAndWritesAnAuditRow() {
		Outcome outcome = update("--tenant-id", Long.toString(tenant.tenantId()), "--subscription-until", "2030-06-30",
				"--status", "suspended", "--max-users", "unlimited", "--plan", "PRO");
		assertThat(outcome.exitCode()).as(outcome.err()).isZero();
		assertThat(outcome.out()).contains("subscription_ends_on: 2099-12-31 -> 2030-06-30", "status: ACTIVE -> SUSPENDED",
				"max_users: 3 -> unlimited", "plan: STANDARD -> PRO", "users : 1/unlimited", "depots: 1/2");
		Map<String, Object> after = row(tenant.tenantId());
		assertThat(after).containsEntry("plan", "PRO").containsEntry("status", "SUSPENDED")
			.containsEntry("max_users", null).containsEntry("max_depots", 2);
		assertThat(after.get("subscription_ends_on").toString()).isEqualTo("2030-06-30");

		Map<String, Object> audit = owner.sql("""
				SELECT user_id, action, old_values::text AS old_values, new_values::text AS new_values FROM audit_log
				 WHERE tenant_id = ? AND entity_type = 'tenant' ORDER BY id DESC LIMIT 1""")
			.param(tenant.tenantId()).query().singleRow();
		assertThat(audit.get("user_id")).isNull();
		assertThat(audit.get("action")).isEqualTo("TENANT_UPDATE");
		assertThat(audit.get("old_values").toString()).contains("\"status\": \"ACTIVE\"", "\"max_users\": 3");
		assertThat(audit.get("new_values").toString()).contains("\"status\": \"SUSPENDED\"", "\"max_users\": null");

		// back to normal, and a limit below the usage only warns
		Outcome back = update("--tenant-id=" + tenant.tenantId(), "--status", "ACTIVE", "--max-depots", "1");
		assertThat(back.exitCode()).isZero();
		Outcome below = update("--tenant-id", Long.toString(tenant.tenantId()), "--max-users", "1");
		assertThat(below.exitCode()).isZero();
		owner.sql("INSERT INTO app_user (tenant_id, full_name, phone, password_hash) VALUES (?, 'Deux', '+213564000099', 'x')")
			.param(tenant.tenantId()).update();
		Outcome warn = update("--tenant-id", Long.toString(tenant.tenantId()), "--plan", "STANDARD");
		assertThat(warn.out()).contains("WARNING: 2 active users > limit 1");
	}

	@Test
	void wrongOptionsExitWith2AndAnUnknownTenantWith1WithoutChangingAnything() {
		assertThat(update().exitCode()).isEqualTo(2);
		assertThat(update("--tenant-id", "10").err()).contains("nothing to change");
		assertThat(update("--tenant-id", "x", "--plan", "A").exitCode()).isEqualTo(2);
		assertThat(update("--tenant-id", "10", "--status", "CLOSED").err()).contains("invalid --status");
		assertThat(update("--tenant-id", "10", "--max-depots", "-1").err()).contains("invalid --max-depots");
		assertThat(update("--tenant-id", "10", "--subscription-until", "31/12/2030").err())
			.contains("invalid --subscription-until");
		assertThat(update("--tenant-id", "10", "--color", "red").err()).contains("unknown option --color");
		assertThat(list("--all").exitCode()).isEqualTo(2);

		Outcome unknown = update("--tenant-id", "999999", "--plan", "PRO");
		assertThat(unknown.exitCode()).isEqualTo(1);
		assertThat(unknown.err()).contains("tenant 999999 not found");
	}

	@Test
	void listTenantsShowsEveryTenantWithItsUsage() {
		long other = tenantId("Tenant Forfait");
		Outcome outcome = list();
		assertThat(outcome.exitCode()).as(outcome.err()).isZero();
		assertThat(outcome.out()).contains("ID", "NAME", "STATUS", "SUBSCRIPTION END", "USERS/MAX", "DEPOTS/MAX");
		String line = outcome.out().lines().filter(l -> l.startsWith(other + " ")).findFirst().orElseThrow();
		assertThat(line).contains("Tenant Forfait");
		long count = owner.sql("SELECT count(*) FROM tenant").query(Long.class).single();
		assertThat(outcome.out()).contains(count + " tenant(s).");
		assertThat(outcome.out().lines().filter(l -> l.matches("^\\d+ .*") && !l.endsWith("tenant(s).")).count())
			.isEqualTo(count);
	}

	@Test
	void anExpiredSubscriptionIsMarked() {
		Outcome created = OnboardingTestSupport.run(postgres, "--name", "Tenant Expiré", "--company", "Expiré SARL",
				"--owner-name", "Patron", "--owner-phone", "0564000004", "--subscription-until", "2099-12-31");
		assertThat(created.exitCode()).isZero();
		long id = tenantId("Tenant Expiré");
		assertThat(update("--tenant-id", Long.toString(id), "--subscription-until",
				LocalDate.now().minusDays(10).toString()).exitCode()).isZero();
		String line = list().out().lines().filter(l -> l.startsWith(id + " ")).findFirst().orElseThrow();
		assertThat(line).contains("EXPIRED");
		assertThat(update("--tenant-id", Long.toString(id), "--subscription-until", "2099-12-31").out())
			.contains("the subscription was expired");
	}

	@Test
	void theAppRoleStillCannotChangeTenantsNorListThem() {
		assertThat(owner.sql("SELECT has_table_privilege('erp_app', 'tenant', 'UPDATE')").query(Boolean.class).single())
			.isFalse();
		assertThat(owner.sql("SELECT has_function_privilege('erp_app', 'platform_list_tenants()', 'EXECUTE')")
			.query(Boolean.class).single()).isFalse();
		assertThat(owner.sql("SELECT has_function_privilege('public', 'platform_list_tenants()', 'EXECUTE')")
			.query(Boolean.class).single()).isFalse();
		assertThat(owner.sql("SELECT has_column_privilege('erp_admin', 'tenant', 'name', 'UPDATE')")
			.query(Boolean.class).single()).as("erp_admin may only update the plan columns").isFalse();
		assertThat(owner.sql("SELECT has_column_privilege('erp_admin', 'tenant', 'max_users', 'UPDATE')")
			.query(Boolean.class).single()).isTrue();
	}

}
