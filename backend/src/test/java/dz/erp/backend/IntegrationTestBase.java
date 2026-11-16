package dz.erp.backend;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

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
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Base of the API integration tests (master data, settings, import): the whole app over MockMvc, connected as
 * erp_app (RLS on), tenants created by the real onboarding CLI. All subclasses share ONE Spring context and ONE
 * database container, so every test creates its own tenant / codes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
public abstract class IntegrationTestBase {

	protected static final String PASSWORD = "Correct-Horse-7";

	private static final PasswordEncoder ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	/** Shared by all test classes of the JVM: phones are unique system-wide. */
	private static final AtomicInteger PHONE = new AtomicInteger();

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected JsonMapper json;

	@Autowired
	protected PostgreSQLContainer postgres;

	/** The container's owner role: to prepare data the API can't create (users, second companies...). */
	protected JdbcClient db;

	@BeforeAll
	void connectAsOwner() {
		db = JdbcClient.create(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
	}

	protected static String nextPhone() {
		return String.format("0577%06d", PHONE.incrementAndGet());
	}

	/** A new tenant (company, depot PRIN, default TVA rates / units / price levels, COMPTOIR customer). */
	protected Onboarded onboard(String name) {
		return OnboardingTestSupport.onboard(postgres, name, nextPhone(), null);
	}

	/** A user of {@code tenant} with {@code role} in {@code companyId} (all depots). Returns the phone. */
	protected String createUser(Onboarded tenant, long companyId, SystemRole role) {
		return createUser(tenant, companyId, role, null);
	}

	/** Same, limited to ONE depot ({@code depotId}; null = all depots). Returns the phone. */
	protected String createUser(Onboarded tenant, long companyId, SystemRole role, Long depotId) {
		String phone = "+213" + nextPhone().substring(1);
		long roleId = db.sql("SELECT id FROM role WHERE tenant_id = ? AND name = ?")
			.params(tenant.tenantId(), role.displayName()).query(Long.class).single();
		long userId = db.sql("""
				INSERT INTO app_user (tenant_id, full_name, phone, password_hash)
				VALUES (?, ?, ?, ?) RETURNING id""")
			.params(tenant.tenantId(), role.displayName() + " " + phone, phone, ENCODER.encode(PASSWORD))
			.query(Long.class).single();
		db.sql("INSERT INTO user_access (tenant_id, user_id, company_id, depot_id, role_id) VALUES (?, ?, ?, ?, ?)")
			.params(tenant.tenantId(), userId, companyId, depotId, roleId).update();
		return phone;
	}

	/** The owner of {@code tenant}, logged in (company auto-selected when there is only one). */
	protected Api owner(Onboarded tenant) {
		return login(tenant.phone(), tenant.password());
	}

	protected Api login(String phone, String password) {
		Api api = new Api(new ApiClient(mvc, json), json);
		Res res = api.post("/api/auth/login", Map.of("login", phone, "password", password));
		if (res.status() != 200) {
			throw new IllegalStateException("login failed: " + res);
		}
		return api;
	}

	/** id of a row of {@code table} of {@code companyId} found by a column value (owner role, no RLS issue). */
	protected long idOf(String table, long companyId, String column, String value) {
		return db.sql("SELECT id FROM " + table + " WHERE company_id = ? AND " + column + " = ?")
			.params(companyId, value).query(Long.class).single();
	}

	/** A JSON object for a request body; unlike Map.of it accepts null values ("key", value, "key", value...). */
	protected static Map<String, Object> body(Object... keyValues) {
		Map<String, Object> map = new java.util.LinkedHashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put((String) keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

	/** One HTTP answer: status + JSON body (null when empty). */
	public record Res(int status, JsonNode body) {

		public String code() {
			return body != null && body.hasNonNull("code") ? body.get("code").asString() : null;
		}

		public long id() {
			return body.path("id").asLong();
		}

		public JsonNode at(String pointer) {
			return body.at(pointer);
		}

	}

	/** A logged-in user over the real HTTP chain (session cookie + CSRF), with JSON in and out. */
	public static final class Api {

		private final ApiClient client;

		private final JsonMapper json;

		Api(ApiClient client, JsonMapper json) {
			this.client = client;
			this.json = json;
		}

		public Res get(String url) {
			return res(client.get(url));
		}

		public Res post(String url, Object body) {
			return res(client.post(url, json.writeValueAsString(body)));
		}

		public Res post(String url) {
			return res(client.post(url));
		}

		public Res put(String url, Object body) {
			return res(client.put(url, json.writeValueAsString(body)));
		}

		/**
		 * PUT of a versioned row (optimistic locking, V22): reads the row's current {@code version} with a GET of the
		 * same URL, adds it to the body, then PUTs. When the GET is refused (403, 404), the PUT is sent as is so the
		 * test sees the PUT's own answer.
		 */
		public Res putCurrent(String url, Object body) {
			tools.jackson.databind.node.ObjectNode node = json.valueToTree(body);
			Res current = get(url);
			if (current.status() == 200 && current.body() != null && current.body().has("version")) {
				node.put("version", current.body().get("version").asLong());
			}
			return res(client.put(url, json.writeValueAsString(node)));
		}

		public Res delete(String url) {
			return res(client.delete(url));
		}

		public Res upload(String url, String fileName, byte[] content) {
			return res(client.upload(url, fileName, content));
		}

		public MvcResult raw(String url) {
			return client.get(url);
		}

		public Res selectCompany(long companyId) {
			return post("/api/auth/select-company", Map.of("companyId", companyId));
		}

		private Res res(MvcResult result) {
			try {
				byte[] bytes = result.getResponse().getContentAsByteArray();
				JsonNode body = bytes.length == 0 || !String.valueOf(result.getResponse().getContentType()).contains("json")
						? null : json.readTree(bytes);
				return new Res(result.getResponse().getStatus(), body);
			}
			catch (RuntimeException ex) {
				throw new IllegalStateException(ex);
			}
		}

	}

}
