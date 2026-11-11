package dz.erp.backend.platform.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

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
import dz.erp.backend.platform.onboarding.OnboardingTestSupport;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;
import dz.erp.backend.shared.time.AlgeriaTime;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Login, sessions, CSRF, company selection, permissions and isolation, through the real HTTP API (MockMvc with
 * the whole filter chain: Spring Session JDBC, Spring Security, CurrentUserFilter), the app connected as erp_app.
 * <p>
 * Data: tenants are created by the real onboarding CLI; extra users / companies are inserted as the container
 * owner (there is no user-management API yet).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuthIntegrationTests {

	private static final String PASSWORD = "Correct-Horse-7";

	private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	/** A test-only endpoint protected by a permission, to prove @PreAuthorize works with our authorities. */
	@RestController
	static class CostPriceProbe {

		@GetMapping("/api/test/cost-prices")
		@PreAuthorize("hasAuthority('masterdata.cost.view')")
		public Map<String, String> costPrices() {
			return Map.of("cost", "visible");
		}

	}

	@TestConfiguration(proxyBeanMethods = false)
	static class ProbeConfiguration {

		@Bean
		CostPriceProbe costPriceProbe() {
			return new CostPriceProbe();
		}

	}

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private PostgreSQLContainer postgres;

	private JdbcClient owner;

	private Onboarded tenantA;

	private Onboarded tenantB;

	private long companyA2;

	private final AtomicInteger phoneCounter = new AtomicInteger(100);

	@BeforeAll
	void createData() {
		owner = JdbcClient.create(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
		tenantA = OnboardingTestSupport.onboard(postgres, "Tenant A", "0551000001", "owner.a@example.dz");
		tenantB = OnboardingTestSupport.onboard(postgres, "Tenant B", "0552000001", "owner.b@example.dz");

		// tenant A gets a second company (with a depot): the owner can switch, a cashier of company 1 cannot
		companyA2 = owner.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Company A2') RETURNING id")
			.param(tenantA.tenantId()).query(Long.class).single();
		owner.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'A2D', 'Dépôt A2')")
			.params(tenantA.tenantId(), companyA2).update();
	}

	// ---------- helpers ----------

	private ApiClient client() {
		return new ApiClient(mvc, jsonMapper);
	}

	private String nextPhone() {
		return "+21355900" + String.format("%04d", phoneCounter.incrementAndGet());
	}

	/** A user of tenant A with one role in company A1 (all depots). Returns its phone. */
	private String createUserInA(SystemRole role, String email, boolean active) {
		String phone = nextPhone();
		long roleId = owner.sql("SELECT id FROM role WHERE tenant_id = ? AND name = ?")
			.params(tenantA.tenantId(), role.displayName()).query(Long.class).single();
		long userId = owner.sql("""
				INSERT INTO app_user (tenant_id, full_name, phone, email, password_hash, active)
				VALUES (?, ?, ?, ?, ?, ?) RETURNING id""")
			.params(tenantA.tenantId(), role.displayName() + " " + phone, phone, email, ENCODER.encode(PASSWORD), active)
			.query(Long.class).single();
		owner.sql("INSERT INTO user_access (tenant_id, user_id, company_id, depot_id, role_id) VALUES (?, ?, ?, NULL, ?)")
			.params(tenantA.tenantId(), userId, tenantA.companyId(), roleId).update();
		return phone;
	}

	private long userId(String phone) {
		return owner.sql("SELECT id FROM app_user WHERE phone = ?").param(phone).query(Long.class).single();
	}

	private static int status(MvcResult result) {
		return result.getResponse().getStatus();
	}

	private String code(ApiClient client, MvcResult result) {
		return client.body(result).at("/code").asString();
	}

	private static List<String> texts(JsonNode array, String field) {
		List<String> values = new ArrayList<>();
		array.forEach(node -> values.add(node.get(field).asString()));
		return values;
	}

	// ---------- login ----------

	@Test
	void loginByPhoneInAnyFormat() {
		String phone = createUserInA(SystemRole.CASHIER, null, true);              // +21355900xxxx
		String national = "0" + phone.substring(4, 7) + " " + phone.substring(7, 9) + "-" + phone.substring(9);
		ApiClient client = client();

		MvcResult login = client.login(national, PASSWORD);

		assertThat(status(login)).isEqualTo(200);
		assertThat(client.body(login).at("/user/phone").asString()).isEqualTo(phone);
		assertThat(status(client.get("/api/auth/me"))).isEqualTo(200);
	}

	@Test
	void loginByEmailIgnoringCase() {
		createUserInA(SystemRole.CASHIER, "mail.login@example.dz", true);
		ApiClient client = client();

		MvcResult login = client.login("  Mail.Login@EXAMPLE.dz ", PASSWORD);

		assertThat(status(login)).isEqualTo(200);
		assertThat(client.body(login).at("/user/email").asString()).isEqualTo("mail.login@example.dz");
	}

	@Test
	void wrongPasswordAndUnknownLoginGiveTheSameGenericError() {
		String phone = createUserInA(SystemRole.CASHIER, null, true);
		ApiClient client = client();

		MvcResult wrongPassword = client.login(phone, "wrong-password");
		MvcResult unknownLogin = client.login("+213599999999", "wrong-password");

		assertThat(status(wrongPassword)).isEqualTo(401);
		assertThat(status(unknownLogin)).isEqualTo(401);
		assertThat(client.body(wrongPassword)).isEqualTo(client.body(unknownLogin));
		assertThat(code(client, wrongPassword)).isEqualTo("INVALID_CREDENTIALS");
		assertThat(client.cookie("SESSION")).as("no session for a failed login").isNull();
	}

	@Test
	void fiveWrongPasswordsLockTheAccountForFifteenMinutes() {
		String phone = createUserInA(SystemRole.CASHIER, null, true);
		long id = userId(phone);
		ApiClient client = client();

		for (int attempt = 1; attempt <= 4; attempt++) {
			assertThat(code(client, client.login(phone, "wrong-" + attempt))).isEqualTo("INVALID_CREDENTIALS");
		}
		assertThat(owner.sql("SELECT failed_login_count FROM app_user WHERE id = ?").param(id).query(Integer.class)
			.single()).isEqualTo(4);

		MvcResult fifth = client.login(phone, "wrong-5");
		assertThat(code(client, fifth)).as("the 5th failure still looks like any failure").isEqualTo("INVALID_CREDENTIALS");
		Map<String, Object> locked = owner.sql("""
				SELECT failed_login_count, locked_until > now() + interval '14 minutes' AS fifteen_minutes,
				       locked_until < now() + interval '16 minutes' AS not_more
				  FROM app_user WHERE id = ?""").param(id).query().singleRow();
		assertThat(locked).containsEntry("failed_login_count", 0)
			.containsEntry("fifteen_minutes", true).containsEntry("not_more", true);

		// locked: even the right password is refused; a wrong one still gets the generic error and is not counted
		MvcResult rightButLocked = client.login(phone, PASSWORD);
		assertThat(status(rightButLocked)).isEqualTo(423);
		assertThat(code(client, rightButLocked)).isEqualTo("ACCOUNT_LOCKED");
		assertThat(client.body(rightButLocked).at("/details/lockedUntil").asString()).isNotBlank();
		assertThat(code(client, client.login(phone, "wrong-6"))).isEqualTo("INVALID_CREDENTIALS");
		assertThat(owner.sql("SELECT failed_login_count FROM app_user WHERE id = ?").param(id).query(Integer.class)
			.single()).isZero();

		// when locked_until has passed, the right password works again and the counters are cleared
		owner.sql("UPDATE app_user SET locked_until = now() - interval '1 second' WHERE id = ?").param(id).update();
		assertThat(status(client.login(phone, PASSWORD))).isEqualTo(200);
		Map<String, Object> after = owner.sql("""
				SELECT failed_login_count, locked_until, last_login_at IS NOT NULL AS logged
				  FROM app_user WHERE id = ?""").param(id).query().singleRow();
		assertThat(after).containsEntry("failed_login_count", 0).containsEntry("locked_until", null)
			.containsEntry("logged", true);
	}

	@Test
	void inactiveUserIsRefused() {
		String phone = createUserInA(SystemRole.CASHIER, null, false);
		ApiClient client = client();

		MvcResult right = client.login(phone, PASSWORD);
		assertThat(status(right)).isEqualTo(403);
		assertThat(code(client, right)).isEqualTo("USER_INACTIVE");
		// without the right password, nothing tells that the account exists
		assertThat(code(client, client.login(phone, "wrong"))).isEqualTo("INVALID_CREDENTIALS");
	}

	@Test
	void suspendedTenantIsRefusedAndItsSessionsDie() {
		Onboarded tenant = OnboardingTestSupport.onboard(postgres, "Tenant Suspendu", "0553000001", null);
		ApiClient client = client();
		assertThat(status(client.login(tenant.phone(), tenant.password()))).isEqualTo(200);
		assertThat(status(client.get("/api/auth/me"))).isEqualTo(200);

		owner.sql("UPDATE tenant SET status = 'SUSPENDED' WHERE id = ?").param(tenant.tenantId()).update();

		MvcResult next = client.get("/api/auth/me");
		assertThat(status(next)).isEqualTo(401);
		assertThat(code(client, next)).isEqualTo("UNAUTHENTICATED");
		MvcResult again = client.login(tenant.phone(), tenant.password());
		assertThat(status(again)).isEqualTo(403);
		assertThat(code(client, again)).isEqualTo("TENANT_INACTIVE");
	}

	@Test
	void expiredSubscriptionIsRefusedAndItsSessionsDie() {
		Onboarded tenant = OnboardingTestSupport.onboard(postgres, "Tenant Expiré", "0554000001", null);
		ApiClient client = client();
		assertThat(status(client.login(tenant.phone(), tenant.password()))).isEqualTo(200);

		owner.sql("UPDATE tenant SET subscription_ends_on = ? WHERE id = ?")
			.params(AlgeriaTime.today().minusDays(1), tenant.tenantId()).update();

		assertThat(status(client.get("/api/auth/me"))).isEqualTo(401);
		MvcResult again = client.login(tenant.phone(), tenant.password());
		assertThat(status(again)).isEqualTo(403);
		assertThat(code(client, again)).isEqualTo("SUBSCRIPTION_EXPIRED");

		// the last day of the subscription is still valid
		owner.sql("UPDATE tenant SET subscription_ends_on = ? WHERE id = ?")
			.params(AlgeriaTime.today(), tenant.tenantId()).update();
		assertThat(status(client.login(tenant.phone(), tenant.password()))).isEqualTo(200);
	}

	// ---------- companies and permissions ----------

	@Test
	void ownerPicksACompanyAndGetsEveryPermission() {
		ApiClient client = client();
		JsonNode afterLogin = client.body(client.login(tenantA.phone(), tenantA.password()));

		assertThat(afterLogin.at("/currentCompany").isNull()).as("two companies: no automatic choice").isTrue();
		assertThat(texts(afterLogin.at("/companies"), "legalName")).containsExactly("Company A2", "Tenant A SARL");
		assertThat(afterLogin.at("/permissions").isEmpty()).isTrue();
		assertThat(status(client.get("/api/test/cost-prices"))).as("no company yet: no permission").isEqualTo(403);

		JsonNode me = client.body(client.selectCompany(tenantA.companyId()));
		assertThat(me.at("/currentCompany/id").asLong()).isEqualTo(tenantA.companyId());
		List<String> permissions = new ArrayList<>();
		me.at("/permissions").forEach(p -> permissions.add(p.asString()));
		assertThat(permissions).hasSize(Permission.values().length).contains(Permission.COST_PRICE_VIEW.code());
		assertThat(texts(me.at("/depots"), "code")).containsExactly("PRIN");
		assertThat(status(client.get("/api/test/cost-prices"))).isEqualTo(200);

		// switch to the other company at any time
		JsonNode switched = client.body(client.selectCompany(companyA2));
		assertThat(switched.at("/currentCompany/legalName").asString()).isEqualTo("Company A2");
		assertThat(texts(switched.at("/depots"), "code")).containsExactly("A2D");
		assertThat(client.body(client.get("/api/auth/me")).at("/currentCompany/id").asLong()).isEqualTo(companyA2);
	}

	@Test
	void cashierGetsTheCashierPermissionsWithoutCostPrices() {
		String phone = createUserInA(SystemRole.CASHIER, null, true);
		ApiClient client = client();

		JsonNode me = client.body(client.login(phone, PASSWORD));

		assertThat(me.at("/user/owner").asBoolean()).isFalse();
		assertThat(me.at("/currentCompany/id").asLong()).as("only one company: selected automatically")
			.isEqualTo(tenantA.companyId());
		assertThat(texts(me.at("/companies"), "legalName")).containsExactly("Tenant A SARL");
		List<String> permissions = new ArrayList<>();
		me.at("/permissions").forEach(p -> permissions.add(p.asString()));
		assertThat(permissions).containsExactlyInAnyOrderElementsOf(
				SystemRole.CASHIER.permissions().stream().map(Permission::code).toList())
			.doesNotContain(Permission.COST_PRICE_VIEW.code(), Permission.REPORTS_MARGINS.code());
		assertThat(texts(me.at("/depots"), "code")).as("depot_id NULL = all depots of the company").containsExactly("PRIN");

		MvcResult probe = client.get("/api/test/cost-prices");
		assertThat(status(probe)).isEqualTo(403);
		assertThat(code(client, probe)).isEqualTo("FORBIDDEN");
	}

	@Test
	void selectCompanyWithoutAccessIsRefused() {
		String phone = createUserInA(SystemRole.SALESPERSON, null, true);
		ApiClient client = client();
		client.login(phone, PASSWORD);

		MvcResult otherCompanyOfMyTenant = client.selectCompany(companyA2);
		MvcResult companyOfAnotherTenant = client.selectCompany(tenantB.companyId());
		MvcResult unknownCompany = client.selectCompany(999_999_999L);

		for (MvcResult refused : List.of(otherCompanyOfMyTenant, companyOfAnotherTenant, unknownCompany)) {
			assertThat(status(refused)).isEqualTo(403);
			assertThat(code(client, refused)).isEqualTo("COMPANY_NOT_ACCESSIBLE");
		}
		assertThat(client.body(client.get("/api/auth/me")).at("/currentCompany/id").asLong())
			.as("still in its own company").isEqualTo(tenantA.companyId());
	}

	@Test
	void aUserOfTenantANeverSeesTenantBThroughMe() {
		ApiClient a = client();
		a.login(tenantA.phone(), tenantA.password());
		MvcResult refused = a.selectCompany(tenantB.companyId());
		assertThat(status(refused)).isEqualTo(403);

		JsonNode meA = a.body(a.selectCompany(tenantA.companyId()));
		assertThat(meA.at("/tenant/id").asLong()).isEqualTo(tenantA.tenantId());
		assertThat(meA.at("/tenant/name").asString()).isEqualTo("Tenant A");
		assertThat(texts(meA.at("/companies"), "legalName")).doesNotContain("Tenant B SARL");
		List<Long> companyIds = new ArrayList<>();
		meA.at("/companies").forEach(c -> companyIds.add(c.get("id").asLong()));
		assertThat(companyIds).doesNotContain(tenantB.companyId());
		assertThat(meA.toString()).doesNotContain("Tenant B").doesNotContain(tenantB.phone());

		ApiClient b = client();
		JsonNode meB = b.body(b.login(tenantB.phone(), tenantB.password()));
		assertThat(meB.at("/tenant/name").asString()).isEqualTo("Tenant B");
		assertThat(texts(meB.at("/companies"), "legalName")).containsExactly("Tenant B SARL");
		assertThat(meB.toString()).doesNotContain("Tenant A").doesNotContain("Company A2");
	}

	// ---------- sessions ----------

	@Test
	void deactivatingAUserKillsTheirNextRequest() {
		String phone = createUserInA(SystemRole.WAREHOUSE_KEEPER, null, true);
		long id = userId(phone);
		ApiClient client = client();
		client.login(phone, PASSWORD);
		assertThat(status(client.get("/api/auth/me"))).isEqualTo(200);
		assertThat(sessionsOf(id)).isEqualTo(1);

		owner.sql("UPDATE app_user SET active = FALSE WHERE id = ?").param(id).update();

		MvcResult next = client.get("/api/auth/me");
		assertThat(status(next)).isEqualTo(401);
		assertThat(code(client, next)).isEqualTo("UNAUTHENTICATED");
		assertThat(sessionsOf(id)).as("session deleted from spring_session").isZero();
		assertThat(client.cookie("SESSION")).as("session cookie expired").isNull();
	}

	@Test
	void sessionGetsANewIdAtLoginAndExpiresAfterTwoIdleHours() {
		// (HttpOnly / SameSite of the cookies are checked over real HTTP in SessionCookieHttpTests: in a MockMvc
		// context Spring Boot takes the session cookie settings from the mock ServletContext, not from application.yaml.)
		String phone = createUserInA(SystemRole.CASHIER, null, true);
		ApiClient client = client();

		client.login(phone, PASSWORD);
		String firstSession = client.cookie("SESSION");
		assertThat(firstSession).isNotNull();

		client.login(phone, PASSWORD);                                   // same browser, logs in again
		String secondSession = client.cookie("SESSION");
		assertThat(secondSession).isNotNull().isNotEqualTo(firstSession);

		String sessionId = new String(Base64.getDecoder().decode(secondSession), StandardCharsets.UTF_8);
		Map<String, Object> row = owner.sql("SELECT max_inactive_interval, principal_name FROM spring_session WHERE session_id = ?")
			.param(sessionId).query().singleRow();
		assertThat(row).containsEntry("max_inactive_interval", 7200)
			.containsEntry("principal_name", Long.toString(userId(phone)));
		String oldId = new String(Base64.getDecoder().decode(firstSession), StandardCharsets.UTF_8);
		assertThat(owner.sql("SELECT count(*) FROM spring_session WHERE session_id = ?").param(oldId)
			.query(Long.class).single()).as("the old session id no longer exists").isZero();
	}

	@Test
	void logoutEndsTheSession() {
		String phone = createUserInA(SystemRole.CASHIER, null, true);
		ApiClient client = client();
		client.login(phone, PASSWORD);

		MvcResult logout = client.post("/api/auth/logout", "{}");

		assertThat(status(logout)).isEqualTo(204);
		assertThat(status(client.get("/api/auth/me"))).isEqualTo(401);
		assertThat(sessionsOf(userId(phone))).isZero();
	}

	// ---------- errors: 401 JSON, CSRF ----------

	@Test
	void unauthenticatedRequestsGet401JsonNeverARedirect() {
		ApiClient client = client();
		for (String url : List.of("/api/auth/me", "/api/products", "/")) {
			MvcResult result = client.get(url);
			assertThat(status(result)).as(url).isEqualTo(401);
			assertThat(result.getResponse().getContentType()).as(url).startsWith("application/json");
			assertThat(result.getResponse().getHeader("Location")).as(url).isNull();
			assertThat(code(client, result)).as(url).isEqualTo("UNAUTHENTICATED");
		}
		assertThat(client.cookie("SESSION")).as("anonymous calls create no session").isNull();
	}

	@Test
	void postWithoutValidCsrfTokenIs403() {
		String phone = createUserInA(SystemRole.CASHIER, null, true);
		ApiClient client = client();
		String loginBody = "{\"login\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\"}";

		MvcResult noToken = client.postWithoutCsrf("/api/auth/login", loginBody);
		assertThat(status(noToken)).isEqualTo(403);
		assertThat(code(client, noToken)).isEqualTo("CSRF_INVALID");

		client.get("/api/auth/csrf");                                   // the cookie exists, but a wrong header value
		MvcResult wrongToken = client.postWithCsrfToken("/api/auth/login", loginBody, "forged-value");
		assertThat(status(wrongToken)).isEqualTo(403);

		// logged in, a state-changing request without the token is refused too
		assertThat(status(client.login(phone, PASSWORD))).isEqualTo(200);
		MvcResult loggedInNoToken = client.postWithoutCsrf("/api/auth/select-company",
				"{\"companyId\":" + tenantA.companyId() + "}");
		assertThat(status(loggedInNoToken)).isEqualTo(403);
		assertThat(code(client, loggedInNoToken)).isEqualTo("CSRF_INVALID");
		MvcResult logoutNoToken = client.postWithoutCsrf("/api/auth/logout", "{}");
		assertThat(status(logoutNoToken)).isEqualTo(403);
		assertThat(status(client.get("/api/auth/me"))).as("still logged in").isEqualTo(200);
	}

	@Test
	void csrfEndpointReturnsTheTokenOfTheCookie() {
		ApiClient client = client();
		JsonNode csrf = client.body(client.get("/api/auth/csrf"));
		assertThat(csrf.at("/headerName").asString()).isEqualTo(ApiClient.CSRF_HEADER);
		assertThat(csrf.at("/token").asString()).isEqualTo(client.cookie("XSRF-TOKEN"));

		String before = client.cookie("XSRF-TOKEN");
		client.login(tenantB.phone(), tenantB.password());
		assertThat(client.cookie("XSRF-TOKEN")).as("new CSRF token after login").isNotNull().isNotEqualTo(before);
	}

	@Test
	void invalidLoginBodyIs400Json() {
		ApiClient client = client();
		MvcResult result = client.post("/api/auth/login", "{\"login\":\"\"}");
		assertThat(status(result)).isEqualTo(400);
		assertThat(code(client, result)).isEqualTo("VALIDATION_ERROR");
	}

	private long sessionsOf(long userId) {
		return owner.sql("SELECT count(*) FROM spring_session WHERE principal_name = ?")
			.param(Long.toString(userId)).query(Long.class).single();
	}

}
