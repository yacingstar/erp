package dz.erp.backend.platform.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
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

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * The user's own account (change password, interface language) and the per-request re-check of the current
 * company, through the real HTTP API (MockMvc + whole filter chain), the app connected as erp_app.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccountIntegrationTests {

	private static final String PASSWORD = "Correct-Horse-7";

	private static final String NEW_PASSWORD = "Nouveau-Mot-2026";

	private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JsonMapper jsonMapper;

	@Autowired
	private PostgreSQLContainer postgres;

	private JdbcClient owner;

	private Onboarded tenant;

	private final AtomicInteger phoneCounter = new AtomicInteger(100);

	@BeforeAll
	void createData() {
		owner = JdbcClient.create(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
		tenant = OnboardingTestSupport.onboard(postgres, "Tenant Compte", "0561000001", null);
	}

	// ---------- helpers ----------

	private ApiClient client() {
		return new ApiClient(mvc, jsonMapper);
	}

	/** A cashier of the tenant's first company (all depots). Returns its phone. */
	private String createCashier() {
		String phone = "+21356100" + String.format("%04d", phoneCounter.incrementAndGet());
		long roleId = owner.sql("SELECT id FROM role WHERE tenant_id = ? AND name = ?")
			.params(tenant.tenantId(), SystemRole.CASHIER.displayName()).query(Long.class).single();
		long userId = owner.sql("""
				INSERT INTO app_user (tenant_id, full_name, phone, password_hash)
				VALUES (?, ?, ?, ?) RETURNING id""")
			.params(tenant.tenantId(), "Caissier " + phone, phone, ENCODER.encode(PASSWORD))
			.query(Long.class).single();
		owner.sql("INSERT INTO user_access (tenant_id, user_id, company_id, depot_id, role_id) VALUES (?, ?, ?, NULL, ?)")
			.params(tenant.tenantId(), userId, tenant.companyId(), roleId).update();
		return phone;
	}

	private long userId(String phone) {
		return owner.sql("SELECT id FROM app_user WHERE phone = ?").param(phone).query(Long.class).single();
	}

	private String passwordHash(long userId) {
		return owner.sql("SELECT password_hash FROM app_user WHERE id = ?").param(userId).query(String.class).single();
	}

	private long sessionsOf(long userId) {
		return owner.sql("SELECT count(*) FROM spring_session WHERE principal_name = ?")
			.param(Long.toString(userId)).query(Long.class).single();
	}

	private static int status(MvcResult result) {
		return result.getResponse().getStatus();
	}

	private static String code(ApiClient client, MvcResult result) {
		return client.body(result).at("/code").asString();
	}

	private MvcResult changePassword(ApiClient client, String current, String next) {
		return client.post("/api/auth/change-password",
				"{\"currentPassword\":" + jsonMapper.writeValueAsString(current)
						+ ",\"newPassword\":" + jsonMapper.writeValueAsString(next) + "}");
	}

	// ---------- a) change password ----------

	@Test
	void changePasswordKeepsThisSessionAndEndsTheOthers() {
		String phone = createCashier();
		long id = userId(phone);
		ApiClient here = client();
		ApiClient elsewhere = client();                                   // the same user on another device
		assertThat(status(here.login(phone, PASSWORD))).isEqualTo(200);
		assertThat(status(elsewhere.login(phone, PASSWORD))).isEqualTo(200);
		assertThat(sessionsOf(id)).isEqualTo(2);

		MvcResult changed = changePassword(here, PASSWORD, NEW_PASSWORD);

		assertThat(status(changed)).isEqualTo(204);
		String hash = passwordHash(id);
		assertThat(hash).startsWith("{bcrypt}");
		assertThat(ENCODER.matches(NEW_PASSWORD, hash)).isTrue();
		assertThat(owner.sql("SELECT updated_by FROM app_user WHERE id = ?").param(id).query(Long.class).single())
			.as("the user is the author of the change").isEqualTo(id);

		assertThat(status(here.get("/api/auth/me"))).as("this session stays logged in").isEqualTo(200);
		MvcResult other = elsewhere.get("/api/auth/me");
		assertThat(status(other)).as("the other session is ended").isEqualTo(401);
		assertThat(code(elsewhere, other)).isEqualTo("UNAUTHENTICATED");
		assertThat(sessionsOf(id)).isEqualTo(1);

		ApiClient fresh = client();
		assertThat(code(fresh, fresh.login(phone, PASSWORD))).isEqualTo("INVALID_CREDENTIALS");
		assertThat(status(fresh.login(phone, NEW_PASSWORD))).isEqualTo(200);
	}

	@Test
	void changePasswordRefusesBadInputWithClearCodes() {
		String phone = createCashier();
		long id = userId(phone);
		String hashBefore = passwordHash(id);
		ApiClient client = client();
		client.login(phone, PASSWORD);

		MvcResult wrongCurrent = changePassword(client, "not-my-password", NEW_PASSWORD);
		assertThat(status(wrongCurrent)).as("never 401: that would mean 'logged out' to the SPA").isEqualTo(400);
		assertThat(code(client, wrongCurrent)).isEqualTo("CURRENT_PASSWORD_INVALID");

		MvcResult tooShort = changePassword(client, PASSWORD, "7-chars");
		assertThat(status(tooShort)).isEqualTo(400);
		assertThat(code(client, tooShort)).isEqualTo("PASSWORD_TOO_SHORT");
		assertThat(client.body(tooShort).at("/details/minLength").asInt()).isEqualTo(8);

		MvcResult tooLong = changePassword(client, PASSWORD, "x".repeat(73));
		assertThat(code(client, tooLong)).isEqualTo("PASSWORD_TOO_LONG");

		MvcResult unchanged = changePassword(client, PASSWORD, PASSWORD);
		assertThat(status(unchanged)).isEqualTo(400);
		assertThat(code(client, unchanged)).isEqualTo("PASSWORD_UNCHANGED");

		MvcResult missing = client.post("/api/auth/change-password", "{\"currentPassword\":\"" + PASSWORD + "\"}");
		assertThat(status(missing)).isEqualTo(400);
		assertThat(code(client, missing)).isEqualTo("VALIDATION_ERROR");

		MvcResult noCsrf = client.postWithoutCsrf("/api/auth/change-password",
				"{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"" + NEW_PASSWORD + "\"}");
		assertThat(status(noCsrf)).isEqualTo(403);
		assertThat(code(client, noCsrf)).isEqualTo("CSRF_INVALID");

		assertThat(passwordHash(id)).as("nothing was changed").isEqualTo(hashBefore);
		assertThat(status(client.get("/api/auth/me"))).as("still logged in").isEqualTo(200);

		ApiClient anonymous = client();
		MvcResult notLoggedIn = changePassword(anonymous, PASSWORD, NEW_PASSWORD);
		assertThat(status(notLoggedIn)).isEqualTo(401);
		assertThat(code(anonymous, notLoggedIn)).isEqualTo("UNAUTHENTICATED");
	}

	@Test
	void wrongCurrentPasswordCountsAsAFailedLoginAndTheLockEndsAllSessions() {
		String phone = createCashier();
		long id = userId(phone);
		ApiClient here = client();
		ApiClient elsewhere = client();
		here.login(phone, PASSWORD);
		elsewhere.login(phone, PASSWORD);
		assertThat(sessionsOf(id)).isEqualTo(2);

		for (int attempt = 1; attempt <= 4; attempt++) {
			MvcResult wrong = changePassword(here, "not-my-password", NEW_PASSWORD);
			assertThat(status(wrong)).isEqualTo(400);
			assertThat(code(here, wrong)).isEqualTo("CURRENT_PASSWORD_INVALID");
		}
		assertThat(owner.sql("SELECT failed_login_count FROM app_user WHERE id = ?").param(id).query(Integer.class)
			.single()).as("counted like failed logins").isEqualTo(4);
		assertThat(sessionsOf(id)).as("not locked yet: sessions untouched").isEqualTo(2);

		MvcResult fifth = changePassword(here, "not-my-password", NEW_PASSWORD);

		assertThat(status(fifth)).isEqualTo(423);
		assertThat(code(here, fifth)).isEqualTo("ACCOUNT_LOCKED");
		assertThat(here.body(fifth).at("/details/lockedUntil").asString()).isNotBlank();
		assertThat(sessionsOf(id)).as("ALL sessions ended, this one too").isZero();
		assertThat(status(here.get("/api/auth/me"))).isEqualTo(401);
		assertThat(status(elsewhere.get("/api/auth/me"))).isEqualTo(401);
		ApiClient fresh = client();
		assertThat(code(fresh, fresh.login(phone, PASSWORD))).as("locked: even the right password is refused")
			.isEqualTo("ACCOUNT_LOCKED");
		assertThat(ENCODER.matches(PASSWORD, passwordHash(id))).as("password unchanged").isTrue();
	}

	@Test
	void changePasswordGivesThisSessionANewId() {
		String phone = createCashier();
		ApiClient client = client();
		client.login(phone, PASSWORD);
		String oldSessionId = client.cookie("SESSION");

		assertThat(status(changePassword(client, PASSWORD, NEW_PASSWORD))).isEqualTo(204);

		String newSessionId = client.cookie("SESSION");
		assertThat(newSessionId).isNotNull().isNotEqualTo(oldSessionId);
		assertThat(status(client.get("/api/auth/me"))).as("the new id works").isEqualTo(200);
		ApiClient replay = client().withCookie("SESSION", oldSessionId);
		assertThat(status(replay.get("/api/auth/me"))).as("the old id is dead").isEqualTo(401);
		assertThat(sessionsOf(userId(phone))).isEqualTo(1);
	}

	// ---------- b) language ----------

	@Test
	void languageChosenOnTheLoginPageIsSaved() {
		String phone = createCashier();
		long id = userId(phone);
		ApiClient client = client();

		MvcResult arabic = client.post("/api/auth/login",
				"{\"login\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\",\"language\":\"ar\"}");

		assertThat(status(arabic)).isEqualTo(200);
		assertThat(client.body(arabic).at("/user/language").asString()).isEqualTo("ar");
		assertThat(owner.sql("SELECT language FROM app_user WHERE id = ?").param(id).query(String.class).single())
			.isEqualTo("ar");
		ApiClient noChoice = client();
		assertThat(noChoice.body(noChoice.login(phone, PASSWORD)).at("/user/language").asString())
			.as("no language in the body: the saved one stays").isEqualTo("ar");
		ApiClient french = client();
		MvcResult backToFrench = french.post("/api/auth/login",
				"{\"login\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\",\"language\":\"fr\"}");
		assertThat(french.body(backToFrench).at("/user/language").asString()).isEqualTo("fr");

		ApiClient english = client(); // English: a third interface language since prompt 33 (V24)
		MvcResult inEnglish = english.post("/api/auth/login",
				"{\"login\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\",\"language\":\"en\"}");
		assertThat(english.body(inEnglish).at("/user/language").asString()).isEqualTo("en");
		ApiClient backToFrenchAgain = client();
		backToFrenchAgain.post("/api/auth/login",
				"{\"login\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\",\"language\":\"fr\"}");

		ApiClient german = client();
		MvcResult refused = german.post("/api/auth/login",
				"{\"login\":\"" + phone + "\",\"password\":\"" + PASSWORD + "\",\"language\":\"de\"}");
		assertThat(status(refused)).isEqualTo(400);
		assertThat(code(german, refused)).isEqualTo("VALIDATION_ERROR");
		ApiClient wrongPassword = client();
		wrongPassword.post("/api/auth/login",
				"{\"login\":\"" + phone + "\",\"password\":\"wrong-one\",\"language\":\"ar\"}");
		assertThat(owner.sql("SELECT language FROM app_user WHERE id = ?").param(id).query(String.class).single())
			.as("a failed login saves nothing").isEqualTo("fr");
	}

	@Test
	void languageIsSavedAndReturnedByMe() {
		String phone = createCashier();
		long id = userId(phone);
		ApiClient client = client();
		assertThat(client.body(client.login(phone, PASSWORD)).at("/user/language").asString()).isEqualTo("fr");

		MvcResult arabic = client.put("/api/auth/me/language", "{\"language\":\"ar\"}");

		assertThat(status(arabic)).isEqualTo(200);
		assertThat(client.body(arabic).at("/user/language").asString()).as("answers the new me").isEqualTo("ar");
		assertThat(client.body(client.get("/api/auth/me")).at("/user/language").asString()).isEqualTo("ar");
		assertThat(owner.sql("SELECT language FROM app_user WHERE id = ?").param(id).query(String.class).single())
			.isEqualTo("ar");
		ApiClient again = client();
		assertThat(again.body(again.login(phone, PASSWORD)).at("/user/language").asString())
			.as("kept for the next login").isEqualTo("ar");

		MvcResult english = client.put("/api/auth/me/language", "{\"language\":\"en\"}");
		assertThat(status(english)).isEqualTo(200);
		assertThat(client.body(english).at("/user/language").asString()).isEqualTo("en");
		MvcResult german = client.put("/api/auth/me/language", "{\"language\":\"de\"}");
		assertThat(status(german)).isEqualTo(400);
		assertThat(code(client, german)).isEqualTo("VALIDATION_ERROR");

		MvcResult noCsrf = client.putWithoutCsrf("/api/auth/me/language", "{\"language\":\"fr\"}");
		assertThat(status(noCsrf)).isEqualTo(403);
		assertThat(code(client, noCsrf)).isEqualTo("CSRF_INVALID");

		ApiClient anonymous = client();
		assertThat(status(anonymous.put("/api/auth/me/language", "{\"language\":\"fr\"}"))).isEqualTo(401);
		assertThat(owner.sql("SELECT language FROM app_user WHERE id = ?").param(id).query(String.class).single())
			.as("the refused requests changed nothing: still the English saved above").isEqualTo("en");
	}

	// ---------- c) the current company is re-checked on every request ----------

	@Test
	void deactivatingTheCurrentCompanyClearsItButKeepsTheSession() {
		Onboarded own = OnboardingTestSupport.onboard(postgres, "Tenant Deux Sociétés", "0561000002", null);
		long second = owner.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Seconde SARL') RETURNING id")
			.param(own.tenantId()).query(Long.class).single();
		ApiClient client = client();
		client.login(own.phone(), own.password());
		JsonNode selected = client.body(client.selectCompany(second));
		assertThat(selected.at("/currentCompany/id").asLong()).isEqualTo(second);
		assertThat(selected.at("/permissions").size()).isEqualTo(Permission.values().length);

		owner.sql("UPDATE company SET active = FALSE WHERE id = ?").param(second).update();

		MvcResult next = client.get("/api/auth/me");
		assertThat(status(next)).as("not logged out").isEqualTo(200);
		JsonNode me = client.body(next);
		assertThat(me.at("/currentCompany").isNull()).as("must pick a company again").isTrue();
		assertThat(me.at("/permissions").isEmpty()).isTrue();
		assertThat(ids(me.at("/companies"))).containsExactly(own.companyId());
		assertThat(sessionsOf(userId(own.phone()))).isEqualTo(1);

		MvcResult refused = client.selectCompany(second);
		assertThat(status(refused)).isEqualTo(403);
		assertThat(code(client, refused)).isEqualTo("COMPANY_NOT_ACCESSIBLE");
		assertThat(client.body(client.selectCompany(own.companyId())).at("/currentCompany/id").asLong())
			.isEqualTo(own.companyId());
	}

	@Test
	void removingTheUsersAccessClearsTheCurrentCompany() {
		String phone = createCashier();
		long id = userId(phone);
		ApiClient client = client();
		JsonNode afterLogin = client.body(client.login(phone, PASSWORD));
		assertThat(afterLogin.at("/currentCompany/id").asLong()).isEqualTo(tenant.companyId());

		owner.sql("DELETE FROM user_access WHERE user_id = ?").param(id).update();

		MvcResult next = client.get("/api/auth/me");
		assertThat(status(next)).isEqualTo(200);
		JsonNode me = client.body(next);
		assertThat(me.at("/currentCompany").isNull()).isTrue();
		assertThat(me.at("/permissions").isEmpty()).isTrue();
		assertThat(me.at("/companies").isEmpty()).isTrue();
		assertThat(sessionsOf(id)).as("still logged in").isEqualTo(1);
	}

	@Test
	void aStillValidCompanyIsKept() {
		String phone = createCashier();
		ApiClient client = client();
		client.login(phone, PASSWORD);

		JsonNode me = client.body(client.get("/api/auth/me"));

		assertThat(me.at("/currentCompany/id").asLong()).isEqualTo(tenant.companyId());
		assertThat(me.at("/permissions").isEmpty()).isFalse();
	}

	private static List<Long> ids(JsonNode companies) {
		List<Long> ids = new ArrayList<>();
		companies.forEach(c -> ids.add(c.get("id").asLong()));
		return ids;
	}

}
