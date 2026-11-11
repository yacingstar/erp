package dz.erp.backend.platform.onboarding;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dz.erp.backend.TestcontainersConfiguration;
import dz.erp.backend.platform.ApiClient;
import dz.erp.backend.platform.Permission;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.shared.time.AlgeriaTime;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The onboarding CLI, run for real against the test database (as the owner role, then erp_admin), then checked
 * row by row as the owner, and finally used: the printed password logs in through the real API.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class OnboardingIntegrationTests {

	@Autowired
	private PostgreSQLContainer postgres;

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JsonMapper jsonMapper;

	/** The container superuser: sees every row (tests only). */
	private JdbcClient owner;

	private OnboardingTestSupport.Onboarded demo;

	@BeforeAll
	void onboardOnce() {
		owner = JdbcClient.create(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
		demo = OnboardingTestSupport.onboard(postgres, "Démo Onboarding", "0 560 00 00 01", "Owner.Demo@Example.DZ");
	}

	@Test
	void createsTenantCompanyDepotAndOwner() {
		Map<String, Object> tenant = owner.sql("SELECT name, status, plan, subscription_ends_on::text AS ends FROM tenant WHERE id = ?")
			.param(demo.tenantId()).query().singleRow();
		assertThat(tenant).containsEntry("name", "Démo Onboarding").containsEntry("status", "ACTIVE")
			.containsEntry("plan", "STANDARD").containsEntry("ends", "2099-12-31");

		assertThat(owner.sql("SELECT legal_name FROM company WHERE tenant_id = ?").param(demo.tenantId())
			.query(String.class).list()).containsExactly("Démo Onboarding SARL");
		assertThat(owner.sql("SELECT code || ' ' || name FROM depot WHERE company_id = ?").param(demo.companyId())
			.query(String.class).list()).containsExactly("PRIN Dépôt principal");

		Map<String, Object> user = owner.sql("""
				SELECT full_name, phone, email::text AS email, password_hash, is_owner, active, failed_login_count
				  FROM app_user WHERE tenant_id = ?""").param(demo.tenantId()).query().singleRow();
		assertThat(user).containsEntry("phone", "+213560000001")        // normalized
			.containsEntry("email", "owner.demo@example.dz")
			.containsEntry("is_owner", true).containsEntry("active", true).containsEntry("failed_login_count", 0);
		assertThat((String) user.get("password_hash")).startsWith("{bcrypt}$2").doesNotContain(demo.password());
		assertThat(demo.phone()).isEqualTo("+213560000001");
		assertThat(demo.password()).hasSize(12);
	}

	@Test
	void createsTheFiveSystemRolesWithTheirPermissions() {
		Map<String, List<String>> roles = owner.sql("""
				SELECT r.name, rp.permission FROM role r JOIN role_permission rp ON rp.role_id = r.id
				 WHERE r.tenant_id = ? AND r.is_system""").param(demo.tenantId())
			.query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2))).list().stream()
			.collect(Collectors.groupingBy(Map.Entry::getKey,
					Collectors.mapping(Map.Entry::getValue, Collectors.toList())));

		assertThat(roles).containsOnlyKeys("Propriétaire", "Gérant", "Caissier", "Magasinier", "Commercial");
		for (SystemRole role : SystemRole.values()) {
			assertThat(roles.get(role.displayName())).as(role.displayName())
				.containsExactlyInAnyOrderElementsOf(role.permissions().stream().map(Permission::code).toList());
		}
		assertThat(roles.get("Propriétaire")).hasSize(Permission.values().length);
		assertThat(roles.get("Caissier")).doesNotContain(Permission.COST_PRICE_VIEW.code());
		assertThat(roles.get("Commercial")).doesNotContain(Permission.COST_PRICE_VIEW.code());

		assertThat(owner.sql("""
				SELECT r.name FROM user_access ua JOIN role r ON r.id = ua.role_id
				 WHERE ua.tenant_id = ? AND ua.depot_id IS NULL""").param(demo.tenantId())
			.query(String.class).list()).containsExactly("Propriétaire");
	}

	@Test
	void createsTheStartingMasterData() {
		assertThat(owner.sql("SELECT code, rate FROM tax_rate WHERE company_id = ? ORDER BY rate DESC")
			.param(demo.companyId()).query((rs, n) -> rs.getString(1) + "=" + rs.getBigDecimal(2)).list())
			.containsExactly("TVA19=19.00", "TVA9=9.00", "EXO=0.00");
		assertThat(owner.sql("SELECT code FROM unit WHERE company_id = ?").param(demo.companyId())
			.query(String.class).list()).containsExactlyInAnyOrder("PCS", "KG", "L", "M");
		assertThat(owner.sql("SELECT name || ':' || is_default FROM price_level WHERE company_id = ? ORDER BY sort_order")
			.param(demo.companyId()).query(String.class).list())
			.containsExactly("Gros:true", "Demi-gros:false", "Détail:false");
		assertThat(owner.sql("""
				SELECT c.name || ':' || pl.name FROM customer c JOIN price_level pl ON pl.id = c.price_level_id
				 WHERE c.company_id = ? AND c.code = 'COMPTOIR'""").param(demo.companyId())
			.query(String.class).list()).containsExactly("Client comptoir:Gros");
		assertThat(owner.sql("""
				SELECT ta.name || ':' || ta.kind || ':' || d.code FROM treasury_account ta JOIN depot d ON d.id = ta.depot_id
				 WHERE ta.company_id = ?""").param(demo.companyId())
			.query(String.class).list()).containsExactly("Caisse principale:CASH:PRIN");

		int year = AlgeriaTime.today().getYear();
		Map<String, String> sequences = owner.sql("""
				SELECT doc_type, prefix FROM document_sequence
				 WHERE company_id = ? AND year = ? AND depot_id IS NULL AND next_number = 1""")
			.params(demo.companyId(), year)
			.query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2))).list().stream()
			.collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
		assertThat(sequences).hasSize(12)
			.containsEntry("SALES_INVOICE", "FA-" + year + "-")
			.containsEntry("SALES_PROFORMA", "PF-" + year + "-")
			.containsEntry("INVENTORY_COUNT", "INV-" + year + "-")
			.containsEntry("PAYMENT_OUT", "DC-" + year + "-");
		assertThat(owner.sql("SELECT count(*) FROM stamp_duty_bracket WHERE company_id = ?").param(demo.companyId())
			.query(Long.class).single()).as("no stamp duty brackets: the accountant provides them").isZero();
	}

	@Test
	void thePrintedPasswordLogsIn() {
		ApiClient client = new ApiClient(mvc, jsonMapper);
		MvcResult login = client.login("0560000001", demo.password());
		assertThat(login.getResponse().getStatus()).isEqualTo(200);

		JsonNode me = client.body(login);
		assertThat(me.at("/user/owner").asBoolean()).isTrue();
		assertThat(me.at("/tenant/name").asString()).isEqualTo("Démo Onboarding");
		assertThat(me.at("/currentCompany/id").asLong()).as("only one company: selected automatically")
			.isEqualTo(demo.companyId());
		assertThat(me.at("/permissions").size()).isEqualTo(Permission.values().length);

		assertThat(owner.sql("SELECT last_login_at IS NOT NULL FROM app_user WHERE tenant_id = ?")
			.param(demo.tenantId()).query(Boolean.class).single()).isTrue();
	}

	@Test
	void allOrNothingWhenSomethingFails() {
		// same owner phone as the demo tenant: the app_user insert fails after tenant/company/depot were inserted
		OnboardingTestSupport.Outcome outcome = OnboardingTestSupport.run(postgres, "--name", "Doublon",
				"--company", "Doublon SARL", "--owner-name", "X", "--owner-phone", "+213560000001",
				"--subscription-until", "2099-12-31");
		assertThat(outcome.exitCode()).isEqualTo(1);
		assertThat(outcome.err()).contains("nothing was created").contains("app_user_phone_key");
		assertThat(owner.sql("SELECT count(*) FROM tenant WHERE name = 'Doublon'").query(Long.class).single()).isZero();
		assertThat(owner.sql("SELECT count(*) FROM company WHERE legal_name = 'Doublon SARL'").query(Long.class).single())
			.isZero();
	}

	@Test
	void wrongOptionsAreRefusedBeforeTouchingTheDatabase() {
		assertThat(OnboardingTestSupport.run(postgres, "--name", "X").exitCode()).isEqualTo(2);
		assertThat(OnboardingTestSupport.run(postgres, "--name", "X", "--company", "Y", "--owner-name", "Z",
				"--owner-phone", "abc", "--subscription-until", "2099-12-31").err()).contains("invalid --owner-phone");
		assertThat(OnboardingTestSupport.run(postgres, "--name", "X", "--company", "Y", "--owner-name", "Z",
				"--owner-phone", "0550000099", "--subscription-until", "2001-01-01").err()).contains("in the past");
		assertThat(owner.sql("SELECT count(*) FROM tenant WHERE name = 'X'").query(Long.class).single()).isZero();
	}

	@Test
	void adminRoleHasNoSpecialPowers() {
		Map<String, Object> role = owner.sql("""
				SELECT rolcanlogin, rolsuper, rolbypassrls, rolcreaterole, rolcreatedb
				  FROM pg_roles WHERE rolname = 'erp_admin'""").query().singleRow();
		assertThat(role.values()).containsOnly(false);
		// erp_app cannot create tenants (no EXECUTE on platform_create_tenant)
		assertThat(owner.sql("SELECT has_function_privilege('erp_app', 'platform_create_tenant(text, date, text)', 'EXECUTE')")
			.query(Boolean.class).single()).isFalse();
		assertThat(Arrays.stream(new String[] { "auth_find_user(text)", "auth_record_login_result(bigint, boolean)",
				"platform_create_tenant(text, date, text)" })
			.map(f -> owner.sql("SELECT has_function_privilege('public', ?, 'EXECUTE')").param(f).query(Boolean.class).single())
			.toList()).as("no function is executable by PUBLIC").containsOnly(false);
	}

}
