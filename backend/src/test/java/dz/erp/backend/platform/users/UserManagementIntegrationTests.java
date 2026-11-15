package dz.erp.backend.platform.users;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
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
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * User management (Paramètres > Utilisateurs / Rôles) through the real HTTP API (MockMvc + the whole filter chain),
 * the app connected as erp_app (RLS on): temporary password and forced change, plan limits, session invalidation,
 * the safety rules (owner only, last owner, self-protection, no privilege escalation, company and tenant isolation),
 * the audit rows, and the counter's bank accounts (prompt 22).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UserManagementIntegrationTests {

	private static final String NEW_PASSWORD = "Mon-Mot-De-Passe-22";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JsonMapper json;

	@Autowired
	private PostgreSQLContainer postgres;

	/** The container superuser (like "erp" in dev): to set limits and read the audit rows, as the CLI would. */
	private JdbcClient db;

	private Onboarded tenant;

	private Onboarded otherTenant;

	private final AtomicInteger phones = new AtomicInteger(1000);

	@BeforeAll
	void createTenants() {
		db = JdbcClient.create(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
		tenant = OnboardingTestSupport.onboard(postgres, "Tenant Utilisateurs", "0562000001", null);
		otherTenant = OnboardingTestSupport.onboard(postgres, "Tenant Voisin", "0562000002", null);
	}

	// ---------- helpers ----------

	private ApiClient client() {
		return new ApiClient(mvc, json);
	}

	private ApiClient owner(Onboarded t) {
		ApiClient c = client();
		assertThat(status(c.login(t.phone(), t.password()))).isEqualTo(200);
		return c;
	}

	private String nextPhone() {
		return "0563" + String.format("%06d", phones.incrementAndGet());
	}

	private static int status(MvcResult result) {
		return result.getResponse().getStatus();
	}

	private String code(MvcResult result) {
		return body(result).at("/code").asString();
	}

	private JsonNode body(MvcResult result) {
		return client().body(result);
	}

	private String quote(String value) {
		return json.writeValueAsString(value);
	}

	/** POST /api/settings/users; returns the 201 body ({user, temporaryPassword}). */
	private JsonNode createUser(ApiClient manager, String name, String phone) {
		MvcResult created = manager.post("/api/settings/users",
				"{\"fullName\":" + quote(name) + ",\"phone\":" + quote(phone) + ",\"language\":\"fr\"}");
		assertThat(status(created)).as(created.getResponse().getContentAsByteArray().length + " bytes: %s",
				new String(created.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8))
			.isEqualTo(201);
		return body(created);
	}

	private MvcResult addAccess(ApiClient manager, long userId, long companyId, Long depotId, long roleId) {
		return manager.post("/api/settings/users/" + userId + "/accesses", "{\"companyId\":" + companyId
				+ ",\"depotId\":" + depotId + ",\"roleId\":" + roleId + "}");
	}

	private long roleId(Onboarded t, SystemRole role) {
		return db.sql("SELECT id FROM role WHERE tenant_id = ? AND system_code = ?")
			.params(t.tenantId(), role.systemCode()).query(Long.class).single();
	}

	private long depotId(Onboarded t, String code) {
		return db.sql("SELECT id FROM depot WHERE company_id = ? AND code = ?")
			.params(t.companyId(), code).query(Long.class).single();
	}

	private long sessionsOf(long userId) {
		return db.sql("SELECT count(*) FROM spring_session WHERE principal_name = ?")
			.param(Long.toString(userId)).query(Long.class).single();
	}

	/** A custom role made by the owner of {@code t} (through the API). */
	private long createRole(ApiClient owner, String name, String... permissions) {
		List<String> quoted = new ArrayList<>();
		for (String p : permissions) {
			quoted.add(quote(p));
		}
		MvcResult result = owner.post("/api/settings/roles",
				"{\"name\":" + quote(name) + ",\"permissions\":[" + String.join(",", quoted) + "]}");
		assertThat(status(result)).isEqualTo(201);
		return body(result).at("/id").asLong();
	}

	/** A user with a temporary password, given {@code roleId} on all depots, who has chosen NEW_PASSWORD. */
	private record Person(long id, String phone, ApiClient client) {
	}

	private Person person(ApiClient owner, Onboarded t, String name, long roleId) {
		String phone = nextPhone();
		JsonNode created = createUser(owner, name, phone);
		long id = created.at("/user/id").asLong();
		assertThat(status(addAccess(owner, id, t.companyId(), null, roleId))).isEqualTo(201);
		ApiClient c = client();
		assertThat(status(c.login(phone, created.at("/temporaryPassword").asString()))).isEqualTo(200);
		assertThat(status(changePassword(c, created.at("/temporaryPassword").asString(), NEW_PASSWORD))).isEqualTo(204);
		return new Person(id, phone, c);
	}

	private MvcResult changePassword(ApiClient c, String current, String next) {
		return c.post("/api/auth/change-password",
				"{\"currentPassword\":" + quote(current) + ",\"newPassword\":" + quote(next) + "}");
	}

	// ---------- create -> temporary password -> forced change -> full access ----------

	@Test
	void createdUserLogsInWithTheTemporaryPasswordMustChangeItThenHasFullAccess() {
		ApiClient owner = owner(tenant);
		String phone = nextPhone();
		JsonNode created = createUser(owner, "Caissier PRIN", phone);
		String temporary = created.at("/temporaryPassword").asString();
		long id = created.at("/user/id").asLong();
		assertThat(temporary).hasSize(12);
		assertThat(created.at("/user/mustChangePassword").asBoolean()).isTrue();
		assertThat(created.at("/user/phone").asString()).isEqualTo("+213" + phone.substring(1));
		assertThat(db.sql("SELECT password_hash FROM app_user WHERE id = ?").param(id).query(String.class).single())
			.startsWith("{bcrypt}").doesNotContain(temporary);

		MvcResult access = addAccess(owner, id, tenant.companyId(), depotId(tenant, "PRIN"), roleId(tenant, SystemRole.CASHIER));
		assertThat(status(access)).isEqualTo(201);
		assertThat(body(access).at("/accesses/0/depotCode").asString()).isEqualTo("PRIN");
		assertThat(body(access).at("/accesses/0/roleName").asString()).isEqualTo("Caissier");

		ApiClient cashier = client();
		MvcResult login = cashier.login(phone, temporary);
		assertThat(status(login)).isEqualTo(200);
		assertThat(body(login).at("/user/mustChangePassword").asBoolean()).isTrue();

		// limited session: only me, change-password, logout
		MvcResult blocked = cashier.get("/api/treasury/counter-bank-accounts");
		assertThat(status(blocked)).isEqualTo(403);
		assertThat(code(blocked)).isEqualTo("PASSWORD_CHANGE_REQUIRED");
		assertThat(code(cashier.post("/api/auth/select-company", "{\"companyId\":" + tenant.companyId() + "}")))
			.isEqualTo("PASSWORD_CHANGE_REQUIRED");
		assertThat(status(cashier.get("/api/auth/me"))).isEqualTo(200);

		assertThat(status(changePassword(cashier, temporary, NEW_PASSWORD))).isEqualTo(204);

		JsonNode me = body(cashier.get("/api/auth/me"));
		assertThat(me.at("/user/mustChangePassword").asBoolean()).isFalse();
		assertThat(status(cashier.get("/api/treasury/counter-bank-accounts"))).isEqualTo(200);
		assertThat(status(cashier.get("/api/sales/documents?docType=INVOICE"))).isEqualTo(200);
		assertThat(db.sql("SELECT must_change_password FROM app_user WHERE id = ?").param(id).query(Boolean.class).single())
			.isFalse();
		// the temporary password no longer works
		assertThat(status(client().login(phone, temporary))).isEqualTo(401);
	}

	@Test
	void forcedChangeAlsoBlocksWritesAndLogoutStillWorks() {
		ApiClient owner = owner(tenant);
		String phone = nextPhone();
		JsonNode created = createUser(owner, "Nouveau", phone);
		ApiClient user = client();
		assertThat(status(user.login(phone, created.at("/temporaryPassword").asString()))).isEqualTo(200);
		assertThat(code(user.post("/api/settings/roles", "{\"name\":\"X\",\"permissions\":[]}")))
			.isEqualTo("PASSWORD_CHANGE_REQUIRED");
		assertThat(status(user.put("/api/auth/me/language", "{\"language\":\"ar\"}"))).isEqualTo(200);
		assertThat(status(user.post("/api/auth/logout"))).isEqualTo(204);
		assertThat(status(user.get("/api/auth/me"))).isEqualTo(401);
	}

	// ---------- plan limits ----------

	@Test
	void planLimitsBlockNewAndReactivatedUsersAndDepots() {
		Onboarded small = OnboardingTestSupport.onboard(postgres, "Tenant Petit Forfait", "0562000003", null);
		ApiClient owner = owner(small);
		long u1 = createUser(owner, "Un", nextPhone()).at("/user/id").asLong();
		// as the CLI does: 2 active users allowed (owner + Un), 1 depot (PRIN)
		db.sql("UPDATE tenant SET max_users = 2, max_depots = 1 WHERE id = ?").param(small.tenantId()).update();

		JsonNode plan = body(owner.get("/api/settings/plan"));
		assertThat(plan.at("/users/current").asLong()).isEqualTo(2);
		assertThat(plan.at("/users/max").asInt()).isEqualTo(2);
		assertThat(plan.at("/depots/current").asLong()).isEqualTo(1);

		MvcResult full = owner.post("/api/settings/users", "{\"fullName\":\"Deux\",\"phone\":" + quote(nextPhone())
				+ ",\"language\":\"fr\"}");
		assertThat(status(full)).isEqualTo(409);
		assertThat(code(full)).isEqualTo("PLAN_LIMIT_REACHED");
		assertThat(body(full).at("/details/resource").asString()).isEqualTo("USERS");
		assertThat(body(full).at("/details/current").asLong()).isEqualTo(2);
		assertThat(body(full).at("/details/max").asLong()).isEqualTo(2);

		// a deactivated user frees a seat; reactivating him when the seat was taken again is refused
		assertThat(status(owner.post("/api/settings/users/" + u1 + "/deactivate"))).isEqualTo(200);
		long u2 = createUser(owner, "Deux", nextPhone()).at("/user/id").asLong();
		assertThat(u2).isPositive();
		MvcResult reactivate = owner.post("/api/settings/users/" + u1 + "/reactivate");
		assertThat(code(reactivate)).isEqualTo("PLAN_LIMIT_REACHED");

		// depots: all companies of the tenant count
		MvcResult depot = owner.post("/api/settings/depots", "{\"code\":\"BLI\",\"name\":\"Blida\"}");
		assertThat(status(depot)).isEqualTo(409);
		assertThat(code(depot)).isEqualTo("PLAN_LIMIT_REACHED");
		assertThat(body(depot).at("/details/resource").asString()).isEqualTo("DEPOTS");
		db.sql("UPDATE tenant SET max_depots = NULL, max_users = NULL WHERE id = ?").param(small.tenantId()).update();
		long bli = body(owner.post("/api/settings/depots", "{\"code\":\"BLI\",\"name\":\"Blida\"}")).at("/id").asLong();
		assertThat(status(owner.post("/api/settings/depots/" + bli + "/archive"))).isEqualTo(200);
		db.sql("UPDATE tenant SET max_depots = 1 WHERE id = ?").param(small.tenantId()).update();
		assertThat(code(owner.post("/api/settings/depots/" + bli + "/unarchive"))).isEqualTo("PLAN_LIMIT_REACHED");
		assertThat(status(owner.post("/api/settings/users/" + u1 + "/reactivate"))).isEqualTo(200);   // unlimited now
	}

	// ---------- sessions ----------

	@Test
	void resetPasswordEndsEverySessionAndForcesAChange() {
		ApiClient owner = owner(tenant);
		Person p = person(owner, tenant, "Réinitialisé", roleId(tenant, SystemRole.SALESPERSON));
		ApiClient second = client();
		assertThat(status(second.login(p.phone(), NEW_PASSWORD))).isEqualTo(200);
		assertThat(sessionsOf(p.id())).isEqualTo(2);

		MvcResult reset = owner.post("/api/settings/users/" + p.id() + "/reset-password");
		assertThat(status(reset)).isEqualTo(200);
		String temporary = body(reset).at("/temporaryPassword").asString();
		assertThat(temporary).hasSize(12);

		assertThat(sessionsOf(p.id())).isZero();
		assertThat(status(p.client().get("/api/auth/me"))).isEqualTo(401);
		assertThat(status(second.get("/api/auth/me"))).isEqualTo(401);
		assertThat(status(client().login(p.phone(), NEW_PASSWORD))).isEqualTo(401);
		ApiClient again = client();
		assertThat(body(again.login(p.phone(), temporary)).at("/user/mustChangePassword").asBoolean()).isTrue();
	}

	@Test
	void unlockClearsTheLock() {
		ApiClient owner = owner(tenant);
		Person p = person(owner, tenant, "Bloqué", roleId(tenant, SystemRole.CASHIER));
		for (int i = 0; i < 5; i++) {
			client().login(p.phone(), "wrong-password");
		}
		assertThat(status(client().login(p.phone(), NEW_PASSWORD))).isEqualTo(423);
		assertThat(body(owner.get("/api/settings/users/" + p.id())).at("/locked").asBoolean()).isTrue();

		MvcResult unlocked = owner.post("/api/settings/users/" + p.id() + "/unlock");
		assertThat(status(unlocked)).isEqualTo(200);
		assertThat(body(unlocked).at("/locked").asBoolean()).isFalse();
		assertThat(db.sql("SELECT failed_login_count FROM app_user WHERE id = ?").param(p.id()).query(Integer.class)
			.single()).isZero();
		assertThat(status(client().login(p.phone(), NEW_PASSWORD))).isEqualTo(200);
	}

	@Test
	void changingARolesPermissionsEndsTheSessionsOfItsUsers() {
		ApiClient owner = owner(tenant);
		long role = createRole(owner, "Vendeur junior", "masterdata.view", "sales.view");
		Person p = person(owner, tenant, "Junior", role);
		assertThat(body(p.client().get("/api/auth/me")).at("/permissions").toString()).doesNotContain("stock.view");

		// a rename only: the permissions did not change, the session stays
		assertThat(status(owner.put("/api/settings/roles/" + role,
				"{\"name\":\"Vendeur débutant\",\"permissions\":[\"masterdata.view\",\"sales.view\"]}"))).isEqualTo(200);
		assertThat(status(p.client().get("/api/auth/me"))).isEqualTo(200);

		assertThat(status(owner.put("/api/settings/roles/" + role,
				"{\"name\":\"Vendeur débutant\",\"permissions\":[\"masterdata.view\",\"sales.view\",\"stock.view\"]}")))
			.isEqualTo(200);
		assertThat(status(p.client().get("/api/auth/me"))).isEqualTo(401);
		ApiClient again = client();
		assertThat(body(again.login(p.phone(), NEW_PASSWORD)).at("/permissions").toString()).contains("stock.view");
	}

	@Test
	void changingAnAccessOrDeactivatingEndsTheUsersSessions() {
		ApiClient owner = owner(tenant);
		Person p = person(owner, tenant, "Accès changé", roleId(tenant, SystemRole.CASHIER));
		long accessId = body(owner.get("/api/settings/users/" + p.id())).at("/accesses/0/id").asLong();
		MvcResult changed = owner.put("/api/settings/users/" + p.id() + "/accesses/" + accessId,
				"{\"companyId\":" + tenant.companyId() + ",\"depotId\":null,\"roleId\":"
						+ roleId(tenant, SystemRole.WAREHOUSE_KEEPER) + "}");
		assertThat(status(changed)).isEqualTo(200);
		assertThat(status(p.client().get("/api/auth/me"))).isEqualTo(401);
		ApiClient again = client();
		assertThat(body(again.login(p.phone(), NEW_PASSWORD)).at("/permissions").toString()).contains("stock.transfer")
			.doesNotContain("sales.counter");

		assertThat(status(owner.post("/api/settings/users/" + p.id() + "/deactivate"))).isEqualTo(200);
		assertThat(sessionsOf(p.id())).isZero();
		assertThat(code(client().login(p.phone(), NEW_PASSWORD))).isEqualTo("USER_INACTIVE");
	}

	// ---------- safety rules ----------

	@Test
	void aNonOwnerManagerCannotEscalate() {
		ApiClient owner = owner(tenant);
		long chef = createRole(owner, "Chef d'équipe", "platform.users.manage", "masterdata.view", "sales.view",
				"sales.counter");
		Person manager = person(owner, tenant, "Chef", chef);
		ApiClient m = manager.client();

		// a role with a permission he does not have
		MvcResult role = m.post("/api/settings/roles", "{\"name\":\"Super\",\"permissions\":[\"sales.view\",\"stock.adjust\"]}");
		assertThat(status(role)).isEqualTo(403);
		assertThat(code(role)).isEqualTo("PERMISSION_ESCALATION");
		assertThat(body(role).at("/details/permissions").toString()).contains("stock.adjust").doesNotContain("sales.view");
		// a role inside his own permissions is fine
		MvcResult ok = m.post("/api/settings/roles", "{\"name\":\"Guichet\",\"permissions\":[\"sales.view\",\"sales.counter\"]}");
		assertThat(status(ok)).isEqualTo(201);

		long target = createUser(m, "Recrue", nextPhone()).at("/user/id").asLong();
		MvcResult gerant = addAccess(m, target, tenant.companyId(), null, roleId(tenant, SystemRole.MANAGER));
		assertThat(status(gerant)).isEqualTo(403);
		assertThat(code(gerant)).isEqualTo("PERMISSION_ESCALATION");
		assertThat(status(addAccess(m, target, tenant.companyId(), null, body(ok).at("/id").asLong()))).isEqualTo(201);

		// editing a role to ADD a permission he lacks
		MvcResult edit = m.put("/api/settings/roles/" + body(ok).at("/id").asLong(),
				"{\"name\":\"Guichet\",\"permissions\":[\"sales.view\",\"sales.counter\",\"payments.cancel\"]}");
		assertThat(code(edit)).isEqualTo("PERMISSION_ESCALATION");

		// owners: only an owner
		MvcResult makeOwner = m.post("/api/settings/users",
				"{\"fullName\":\"Patron 2\",\"phone\":" + quote(nextPhone()) + ",\"language\":\"fr\",\"owner\":true}");
		assertThat(code(makeOwner)).isEqualTo("OWNER_ONLY");
		long ownerId = db.sql("SELECT id FROM app_user WHERE tenant_id = ? AND is_owner").param(tenant.tenantId())
			.query(Long.class).list().getFirst();
		assertThat(code(m.post("/api/settings/users/" + ownerId + "/reset-password"))).isEqualTo("OWNER_ONLY");
		assertThat(code(m.post("/api/settings/users/" + ownerId + "/deactivate"))).isEqualTo("OWNER_ONLY");
		assertThat(code(m.put("/api/settings/users/" + target,
				"{\"fullName\":\"Recrue\",\"phone\":null,\"email\":\"r@example.dz\",\"language\":\"fr\",\"owner\":true}")))
			.isEqualTo("OWNER_ONLY");
	}

	@Test
	void theLastActiveOwnerIsProtectedAndNobodyDisablesThemself() {
		Onboarded solo = OnboardingTestSupport.onboard(postgres, "Tenant Propriétaires", "0562000004", null);
		ApiClient owner = owner(solo);
		long ownerId = body(owner.get("/api/auth/me")).at("/user/id").asLong();

		assertThat(code(owner.post("/api/settings/users/" + ownerId + "/deactivate"))).isEqualTo("SELF_DEACTIVATION");
		assertThat(code(owner.post("/api/settings/users/" + ownerId + "/reset-password"))).isEqualTo("SELF_PASSWORD_RESET");
		MvcResult demote = owner.put("/api/settings/users/" + ownerId,
				"{\"fullName\":\"Owner\",\"phone\":" + quote(solo.phone()) + ",\"language\":\"fr\",\"owner\":false}");
		assertThat(status(demote)).isEqualTo(409);
		assertThat(code(demote)).isEqualTo("LAST_OWNER");
		long ownAccess = body(owner.get("/api/settings/users/" + ownerId)).at("/accesses/0/id").asLong();
		assertThat(code(owner.delete("/api/settings/users/" + ownerId + "/accesses/" + ownAccess))).isEqualTo("LAST_OWN_ACCESS");

		// with a second owner, the first one may be demoted; then the second is the last one
		String phone2 = nextPhone();
		MvcResult second = owner.post("/api/settings/users",
				"{\"fullName\":\"Associé\",\"phone\":" + quote(phone2) + ",\"language\":\"ar\",\"owner\":true}");
		assertThat(status(second)).isEqualTo(201);
		long secondId = body(second).at("/user/id").asLong();
		assertThat(status(owner.put("/api/settings/users/" + ownerId,
				"{\"fullName\":\"Owner\",\"phone\":" + quote(solo.phone()) + ",\"language\":\"fr\",\"owner\":false}")))
			.isEqualTo(200);
		ApiClient associate = client();
		String temporary = body(second).at("/temporaryPassword").asString();
		associate.login(phone2, temporary);
		changePassword(associate, temporary, NEW_PASSWORD);
		assertThat(code(associate.post("/api/settings/users/" + secondId + "/deactivate"))).isEqualTo("SELF_DEACTIVATION");
		assertThat(code(associate.put("/api/settings/users/" + secondId,
				"{\"fullName\":\"Associé\",\"phone\":" + quote(phone2) + ",\"language\":\"ar\",\"owner\":false}")))
			.isEqualTo("LAST_OWNER");
	}

	@Test
	void auditRowsRecordWhoAndWhatWithoutSecrets() {
		ApiClient owner = owner(tenant);
		long ownerId = body(owner.get("/api/auth/me")).at("/user/id").asLong();
		JsonNode created = createUser(owner, "Audité", nextPhone());
		long id = created.at("/user/id").asLong();
		addAccess(owner, id, tenant.companyId(), null, roleId(tenant, SystemRole.CASHIER));
		String reset = body(owner.post("/api/settings/users/" + id + "/reset-password")).at("/temporaryPassword").asString();
		owner.put("/api/settings/users/" + id, "{\"fullName\":\"Audité 2\",\"phone\":"
				+ quote(created.at("/user/phone").asString()) + ",\"language\":\"ar\"}");

		List<Map<String, Object>> rows = db.sql("""
				SELECT user_id, entity_type, action, old_values::text AS old_values, new_values::text AS new_values
				  FROM audit_log
				 WHERE tenant_id = ? AND ((entity_type = 'app_user' AND entity_id = ?)
				                          OR (entity_type = 'user_access' AND new_values->>'userId' = ?))
				 ORDER BY id""")
			.params(tenant.tenantId(), id, Long.toString(id))
			.query().listOfRows();
		assertThat(rows).extracting(r -> r.get("action"))
			.containsExactly("USER_CREATE", "ACCESS_ADD", "USER_PASSWORD_RESET", "USER_UPDATE");
		assertThat(rows).allSatisfy(r -> assertThat(r.get("user_id")).isEqualTo(ownerId));
		String all = rows.toString();
		assertThat(all).doesNotContain(created.at("/temporaryPassword").asString()).doesNotContain(reset)
			.doesNotContainIgnoringCase("bcrypt").doesNotContainIgnoringCase("hash");
		assertThat(rows.get(3).get("old_values").toString()).contains("\"fullName\": \"Audité\"");
		assertThat(rows.get(3).get("new_values").toString()).contains("\"fullName\": \"Audité 2\"", "\"language\": \"ar\"");
	}

	@Test
	void rolesSystemReadOnlyInUseNotArchivableArchivedNotGiven() {
		ApiClient owner = owner(tenant);
		JsonNode roles = body(owner.get("/api/settings/roles"));
		assertThat(roles.findValuesAsString("name")).contains("Propriétaire", "Gérant", "Caissier", "Magasinier", "Commercial");
		long cashier = roleId(tenant, SystemRole.CASHIER);
		assertThat(code(owner.put("/api/settings/roles/" + cashier, "{\"name\":\"Caisse\",\"permissions\":[]}")))
			.isEqualTo("SYSTEM_ROLE_READ_ONLY");
		assertThat(code(owner.post("/api/settings/roles/" + cashier + "/archive"))).isEqualTo("SYSTEM_ROLE_READ_ONLY");
		assertThat(code(owner.post("/api/settings/roles", "{\"name\":\"Caissier\",\"permissions\":[]}"))).isEqualTo("DUPLICATE_NAME");
		assertThat(code(owner.post("/api/settings/roles", "{\"name\":\"Bad\",\"permissions\":[\"nope.nothing\"]}")))
			.isEqualTo("VALIDATION_ERROR");

		long custom = createRole(owner, "Inventoriste", "stock.view", "stock.count");
		Person p = person(owner, tenant, "Compteur", custom);
		MvcResult inUse = owner.post("/api/settings/roles/" + custom + "/archive");
		assertThat(code(inUse)).isEqualTo("ROLE_IN_USE");
		assertThat(body(inUse).at("/details/users").asLong()).isEqualTo(1);
		long accessId = body(owner.get("/api/settings/users/" + p.id())).at("/accesses/0/id").asLong();
		// a second access first (removing the LAST access of someone else is allowed anyway)
		assertThat(status(owner.delete("/api/settings/users/" + p.id() + "/accesses/" + accessId))).isEqualTo(200);
		assertThat(status(owner.post("/api/settings/roles/" + custom + "/archive"))).isEqualTo(200);
		MvcResult archived = addAccess(owner, p.id(), tenant.companyId(), null, custom);
		assertThat(code(archived)).isEqualTo("INVALID_REFERENCE");
		assertThat(body(archived).at("/details/field").asString()).isEqualTo("roleId");

		JsonNode catalogue = body(owner.get("/api/settings/roles/permissions"));
		assertThat(catalogue.findValuesAsString("group")).startsWith("MASTERDATA");
		assertThat(catalogue.at("/0/permissions/0/code").asString()).isEqualTo("masterdata.view");
		assertThat(catalogue.at("/0/permissions/0/descriptionFr").asString()).startsWith("Voir les produits");
		assertThat(catalogue.at("/0/permissions/0/descriptionAr").asString()).isNotBlank();
	}

	// ---------- isolation ----------

	@Test
	void aManagerOfOneCompanySeesAndChangesOnlyThatCompanysUsers() {
		Onboarded multi = OnboardingTestSupport.onboard(postgres, "Tenant Deux Sociétés", "0562000005", null);
		long companyB = db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Société B') RETURNING id")
			.param(multi.tenantId()).query(Long.class).single();
		db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'B1', 'Dépôt B')")
			.params(multi.tenantId(), companyB).update();
		ApiClient owner = owner(multi);
		owner.selectCompany(multi.companyId());
		long chefA = createRole(owner, "Chef A", "platform.users.manage", "masterdata.view", "sales.view");
		long cashier = roleId(multi, SystemRole.CASHIER);

		Person managerA = person(owner, multi, "Gestionnaire A", chefA);
		long onlyB = createUser(owner, "Seulement B", nextPhone()).at("/user/id").asLong();
		addAccess(owner, onlyB, companyB, null, cashier);
		long both = createUser(owner, "A et B", nextPhone()).at("/user/id").asLong();
		addAccess(owner, both, multi.companyId(), null, cashier);
		addAccess(owner, both, companyB, null, cashier);

		ApiClient m = managerA.client();
		List<String> names = body(m.get("/api/settings/users?status=all")).findValuesAsString("fullName");
		assertThat(names).contains("Gestionnaire A", "A et B").doesNotContain("Seulement B");
		assertThat(status(m.get("/api/settings/users/" + onlyB))).isEqualTo(404);
		JsonNode bothSeen = body(m.get("/api/settings/users/" + both));
		assertThat(bothSeen.at("/accesses").size()).as("only the access of company A is shown").isEqualTo(1);
		assertThat(bothSeen.at("/manageable").asBoolean()).isFalse();
		assertThat(code(m.post("/api/settings/users/" + both + "/deactivate"))).isEqualTo("USER_NOT_MANAGEABLE");
		assertThat(code(addAccess(m, both, companyB, null, cashier))).isEqualTo("COMPANY_NOT_MANAGEABLE");
		JsonNode options = body(m.get("/api/settings/users/options"));
		assertThat(options.at("/companies").size()).isEqualTo(1);
		assertThat(options.at("/companies/0/id").asLong()).isEqualTo(multi.companyId());

		// the role used in company B can't be edited by the manager of A
		long sharedRole = createRole(owner, "Partagé", "masterdata.view");
		addAccess(owner, onlyB, companyB, depotIdOf(companyB, "B1"), sharedRole);
		assertThat(code(m.put("/api/settings/roles/" + sharedRole, "{\"name\":\"Partagé\",\"permissions\":[]}")))
			.isEqualTo("ROLE_USED_ELSEWHERE");
	}

	private long depotIdOf(long companyId, String code) {
		return db.sql("SELECT id FROM depot WHERE company_id = ? AND code = ?").params(companyId, code)
			.query(Long.class).single();
	}

	@Test
	void usersOfAnotherTenantAreInvisibleAndItsCompaniesAndRolesUnusable() {
		ApiClient owner = owner(tenant);
		long foreign = createUser(owner(otherTenant), "Voisin", nextPhone()).at("/user/id").asLong();
		assertThat(status(owner.get("/api/settings/users/" + foreign))).isEqualTo(404);
		assertThat(status(owner.post("/api/settings/users/" + foreign + "/reset-password"))).isEqualTo(404);
		assertThat(body(owner.get("/api/settings/users?status=all")).findValuesAsString("fullName")).doesNotContain("Voisin");

		long mine = createUser(owner, "Local", nextPhone()).at("/user/id").asLong();
		MvcResult otherCompany = addAccess(owner, mine, otherTenant.companyId(), null, roleId(tenant, SystemRole.CASHIER));
		assertThat(code(otherCompany)).isEqualTo("INVALID_REFERENCE");
		MvcResult otherRole = addAccess(owner, mine, tenant.companyId(), null, roleId(otherTenant, SystemRole.CASHIER));
		assertThat(code(otherRole)).isEqualTo("INVALID_REFERENCE");
		assertThat(status(owner.get("/api/settings/roles/" + roleId(otherTenant, SystemRole.CASHIER)))).isEqualTo(404);

		// phone / e-mail are unique in the whole system: the other tenant's phone is refused (no detail about it)
		MvcResult taken = owner.post("/api/settings/users",
				"{\"fullName\":\"Doublon\",\"phone\":" + quote(otherTenant.phone()) + ",\"language\":\"fr\"}");
		assertThat(status(taken)).isEqualTo(409);
		assertThat(code(taken)).isEqualTo("LOGIN_TAKEN");
		assertThat(body(taken).at("/details/field").asString()).isEqualTo("phone");
		assertThat(code(owner.post("/api/settings/users", "{\"fullName\":\"Sans login\",\"language\":\"fr\"}")))
			.isEqualTo("VALIDATION_ERROR");
	}

	@Test
	void withoutUsersManageEverythingIsForbidden() {
		ApiClient owner = owner(tenant);
		Person cashier = person(owner, tenant, "Caissier sans droits", roleId(tenant, SystemRole.CASHIER));
		assertThat(status(cashier.client().get("/api/settings/users"))).isEqualTo(403);
		assertThat(status(cashier.client().get("/api/settings/roles"))).isEqualTo(403);
		assertThat(status(cashier.client().get("/api/settings/plan"))).isEqualTo(403);
	}

	// ---------- counter bank accounts (prompt 22, part 1a) ----------

	@Test
	void theCounterListsActiveBankAccountsForSalesCounterOnly() {
		Onboarded shop = OnboardingTestSupport.onboard(postgres, "Tenant Banques", "0562000006", null);
		ApiClient owner = owner(shop);
		assertThat(status(owner.post("/api/treasury/accounts", "{\"code\":\"BNA\",\"name\":\"BNA Blida\",\"kind\":\"BANK\"}")))
			.isEqualTo(201);
		assertThat(status(owner.post("/api/treasury/accounts", "{\"code\":\"CCP\",\"name\":\"CCP\",\"kind\":\"CCP\"}")))
			.isEqualTo(201);
		long old = body(owner.post("/api/treasury/accounts", "{\"code\":\"OLD\",\"name\":\"Ancienne\",\"kind\":\"BANK\"}"))
			.at("/id").asLong();
		owner.post("/api/treasury/accounts/" + old + "/archive");

		Person cashier = person(owner, shop, "Caissier banques", roleId(shop, SystemRole.CASHIER));
		MvcResult list = cashier.client().get("/api/treasury/counter-bank-accounts");
		assertThat(status(list)).isEqualTo(200);
		JsonNode accounts = body(list);
		assertThat(accounts.findValuesAsString("code")).containsExactly("BNA", "CCP");   // not CAISSE, not archived
		assertThat(accounts.get(0).propertyNames()).containsExactlyInAnyOrder("id", "code", "name");
		assertThat(status(cashier.client().get("/api/treasury/accounts"))).as("the full list still needs treasury.view")
			.isEqualTo(403);

		Person keeper = person(owner, shop, "Magasinier banques", roleId(shop, SystemRole.WAREHOUSE_KEEPER));
		assertThat(status(keeper.client().get("/api/treasury/counter-bank-accounts"))).isEqualTo(403);
	}

}
