package dz.erp.backend.platform.onboarding;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dz.erp.backend.ProductionComposeTests;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;

/**
 * PRODUCTION DATABASE ROLES, proven (BLUEPRINT "Pending hardening": prod owner with CREATEROLE but not superuser,
 * re-test owner_login_lookup there). Everything runs as in deploy/compose.prod.yaml:
 * <ul>
 *   <li>PostgreSQL (the image of the "postgres" service, read from compose.prod.yaml) starts
 *       with deploy/postgres-init/10-erp-roles.sh: the image superuser creates erp_owner (NOSUPERUSER, CREATEROLE),
 *       erp_backup and the database erp, and is never used again by the application;</li>
 *   <li>the application starts with the profile "prod" (application-prod.yaml, settings as environment variables,
 *       here system properties), a REAL Tomcat (forward headers, cookies): Flyway migrates V1..latest as erp_owner,
 *       afterMigrate.sql sets erp_app's password, the app connects as erp_app;</li>
 *   <li>the onboarding / update-tenant / list-tenants CLIs connect as erp_owner and SET ROLE erp_admin
 *       (policy platform_create_tenant); login goes through auth_find_user / auth_record_login_result as the
 *       non-superuser owner (policies owner_login_lookup / owner_login_update);</li>
 *   <li>the login rate limit with its real values (10 failures / 5 min / IP, the IP taken from X-Forwarded-For of the
 *       trusted proxy), Secure cookies, /api/health public, Actuator only health;</li>
 *   <li>backup.sh's pg_dump as erp_backup and restore.sh's pg_restore into a NEW database.</li>
 * </ul>
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class NonSuperuserOwnerProductionTests {

	/** Read from deploy/compose.prod.yaml, so a version bump there cannot drift from this test. */
	private static final String POSTGRES_IMAGE = postgresImage();

	private static final String OWNER_PASSWORD = "owner-0123456789abcdef";

	private static final String APP_PASSWORD = "app-0123456789abcdef";

	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(DockerImageName.parse(POSTGRES_IMAGE)
		.asCompatibleSubstituteFor("postgres"))
		.withDatabaseName("postgres")
		.withUsername("postgres")
		.withPassword("superuser-0123456789abcdef")
		.withEnv("ERP_DB_OWNER_USER", "erp_owner")
		.withEnv("ERP_DB_OWNER_PASSWORD", OWNER_PASSWORD)
		.withEnv("TZ", "Africa/Algiers")
		.withCopyFileToContainer(MountableFile.forHostPath(Path.of("..", "deploy", "postgres-init", "10-erp-roles.sh"), 0755),
				"/docker-entrypoint-initdb.d/10-erp-roles.sh");

	private static String postgresImage() {
		try {
			return ProductionComposeTests.postgresImage();
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** The production environment variables (deploy/.env + compose.prod.yaml), as system properties. */
	private static final Map<String, String> SETTINGS = new LinkedHashMap<>();

	static {
		POSTGRES.start();
		SETTINGS.put("ERP_DB_URL", erpUrl());
		SETTINGS.put("ERP_DB_OWNER_USER", "erp_owner");
		SETTINGS.put("ERP_DB_OWNER_PASSWORD", OWNER_PASSWORD);
		SETTINGS.put("ERP_APP_DB_PASSWORD", APP_PASSWORD);
		SETTINGS.put("ERP_GOTENBERG_URL", "http://127.0.0.1:9");             // not used here
		SETTINGS.put("ERP_PUBLIC_BASE_URL", "https://erp.example.test");
		// the test's HTTP client plays the role of Caddy: requests from 127.0.0.1 are "the trusted proxy"
		SETTINGS.put("ERP_TRUSTED_PROXY_REGEX", "127\\.0\\.0\\.1|0:0:0:0:0:0:0:1");
		SETTINGS.forEach(System::setProperty);
	}

	@AfterAll
	void forgetSettings() {
		SETTINGS.keySet().forEach(System::clearProperty);
		POSTGRES.stop();
	}

	@LocalServerPort
	private int port;

	@Autowired
	private JsonMapper json;

	@Autowired
	private JdbcClient appJdbc;

	private final HttpClient http = HttpClient.newHttpClient();

	private static String erpUrl() {
		return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/erp";
	}

	private static JdbcClient as(String user, String password) {
		return JdbcClient.create(new DriverManagerDataSource(erpUrl(), user, password));
	}

	@Test
	void theWholeChainWorksWithANonSuperuserOwner() throws Exception {
		JdbcClient owner = as("erp_owner", OWNER_PASSWORD);

		// ---------- the roles of the init script ----------
		Map<String, Object> ownerRole = owner.sql("""
				SELECT rolsuper, rolcreaterole, rolbypassrls, rolcreatedb FROM pg_roles WHERE rolname = 'erp_owner'""")
			.query().singleRow();
		assertThat(ownerRole).containsEntry("rolsuper", false).containsEntry("rolcreaterole", true)
			.containsEntry("rolbypassrls", false).containsEntry("rolcreatedb", false);
		Map<String, Object> backupRole = owner.sql("""
				SELECT rolsuper, rolbypassrls, rolcanlogin,
				       pg_has_role('erp_backup', 'pg_read_all_data', 'MEMBER') AS reads_all
				  FROM pg_roles WHERE rolname = 'erp_backup'""").query().singleRow();
		assertThat(backupRole).containsEntry("rolsuper", false).containsEntry("rolbypassrls", true)
			.containsEntry("reads_all", true);
		assertThat(owner.sql("SELECT pg_get_userbyid(datdba) FROM pg_database WHERE datname = 'erp'")
			.query(String.class).single()).isEqualTo("erp_owner");

		// ---------- Flyway ran V1..latest as erp_owner (and afterMigrate) ----------
		List<Map<String, Object>> history = owner.sql("""
				SELECT version, installed_by, success FROM flyway_schema_history WHERE version IS NOT NULL
				 ORDER BY installed_rank""").query().listOfRows();
		assertThat(history).hasSizeGreaterThanOrEqualTo(23);
		assertThat(history).allSatisfy(row -> {
			assertThat(row.get("installed_by")).isEqualTo("erp_owner");
			assertThat(row.get("success")).isEqualTo(true);
		});
		assertThat(history.getLast().get("version")).isEqualTo(String.valueOf(latestMigration()));
		assertThat(owner.sql("""
				SELECT COUNT(*) FROM pg_tables WHERE schemaname = 'public' AND tableowner <> 'erp_owner'""")
			.query(Long.class).single()).as("every table belongs to erp_owner").isZero();
		// the application itself is connected as erp_app (no superuser, no BYPASSRLS)
		assertThat(appJdbc.sql("SELECT current_user").query(String.class).single()).isEqualTo("erp_app");
		assertThat(owner.sql("SELECT rolsuper OR rolbypassrls FROM pg_roles WHERE rolname = 'erp_app'")
			.query(Boolean.class).single()).isFalse();
		// afterMigrate.sql set erp_app's password from ERP_APP_DB_PASSWORD (the variable, not a default)
		try (Connection c = DriverManager.getConnection(erpUrl(), "erp_app", APP_PASSWORD)) {
			assertThat(c.isValid(2)).isTrue();
		}

		// ---------- onboarding CLI: owner connection + SET ROLE erp_admin + platform_create_tenant ----------
		OnboardingCli.DbSettings db = new OnboardingCli.DbSettings(erpUrl(), "erp_owner", OWNER_PASSWORD);
		Out onboarding = cli(out -> OnboardingCli.run(new String[] { "--name", "Prod Owner Test", "--company",
				"Prod Owner Test SARL", "--owner-name", "Patron Prod", "--owner-phone", "0551234501",
				"--subscription-until", "2099-12-31" }, db, out.out(), out.err()));
		assertThat(onboarding.code()).as("%s", onboarding.err()).isZero();
		long tenantId = Long.parseLong(onboarding.find("Tenant {2}: .* \\(id (\\d+)\\)"));
		String password = onboarding.find("Password: (\\S+)");

		// ---------- login through the real HTTP chain (owner_login_lookup / owner_login_update) ----------
		Browser browser = new Browser("198.51.100.1");
		assertThat(browser.login("0551234501", "wrong-password").statusCode()).isEqualTo(401);
		// auth_record_login_result counted it: the NON-superuser owner reads app_user through owner_login_lookup
		assertThat(owner.sql("SELECT failed_login_count FROM app_user WHERE phone = '+213551234501'")
			.query(Integer.class).single()).isEqualTo(1);
		HttpResponse<String> ok = browser.login("0551234501", password);
		assertThat(ok.statusCode()).as(ok.body()).isEqualTo(200);
		assertThat(json.readTree(ok.body()).at("/tenant/id").asLong()).isEqualTo(tenantId);
		assertThat(owner.sql("""
				SELECT failed_login_count = 0 AND last_login_at IS NOT NULL FROM app_user WHERE phone = '+213551234501'""")
			.query(Boolean.class).single()).isTrue();
		// prod cookies: Secure + HttpOnly + SameSite (SESSION), Secure + SameSite (XSRF-TOKEN, readable by JS)
		String session = ok.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("SESSION=")).findFirst()
			.orElseThrow();
		assertThat(session).contains("Secure").contains("HttpOnly").containsIgnoringCase("SameSite=Lax");
		String csrf = ok.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("XSRF-TOKEN=")).findFirst()
			.orElseThrow();
		assertThat(csrf).contains("Secure").containsIgnoringCase("SameSite=Lax").doesNotContain("HttpOnly");
		assertThat(browser.get("/api/auth/me").statusCode()).isEqualTo(200);

		// ---------- update-tenant / list-tenants as erp_owner -> erp_admin ----------
		Out suspended = cli(out -> TenantAdminCli.updateTenant(new String[] { "--tenant-id", Long.toString(tenantId),
				"--status", "SUSPENDED" }, db, out.out(), out.err()));
		assertThat(suspended.code()).as("%s", suspended.err()).isZero();
		assertThat(suspended.text()).contains("status: ACTIVE -> SUSPENDED");
		assertThat(browser.get("/api/auth/me").statusCode()).as("the open session ends").isEqualTo(401);
		HttpResponse<String> refused = new Browser("198.51.100.2").login("0551234501", password);
		assertThat(json.readTree(refused.body()).at("/code").asString()).isEqualTo("TENANT_INACTIVE");
		Out list = cli(out -> TenantAdminCli.listTenants(new String[0], db, out.out(), out.err()));
		assertThat(list.code()).as("%s", list.err()).isZero();
		assertThat(list.text()).contains("Prod Owner Test").contains("SUSPENDED");
		assertThat(cli(out -> TenantAdminCli.updateTenant(new String[] { "--tenant-id", Long.toString(tenantId),
				"--status", "ACTIVE" }, db, out.out(), out.err())).code()).isZero();
		// the two audit rows of the CLI, read in the tenant as the application role
		try (Connection c = DriverManager.getConnection(erpUrl(), "erp_app", APP_PASSWORD);
				var st = c.createStatement()) {
			st.execute("SELECT set_config('app.tenant_id', '" + tenantId + "', false)");
			try (var rs = st.executeQuery("SELECT COUNT(*) FROM audit_log WHERE action = 'TENANT_UPDATE'")) {
				rs.next();
				assertThat(rs.getLong(1)).isEqualTo(2);
			}
		}
	}

	@Test
	void loginRateLimitWithTheRealValuesAndTheClientIpOfTheTrustedProxy() throws Exception {
		Browser attacker = new Browser("203.0.113.7");
		for (int i = 0; i < 10; i++) {
			HttpResponse<String> failed = attacker.login("05599900" + (10 + i), "guess-" + i);   // 10 different logins
			assertThat(failed.statusCode()).as("attempt %d: %s", i + 1, failed.body()).isEqualTo(401);
		}
		HttpResponse<String> limited = attacker.login("0559990099", "guess-x");
		assertThat(limited.statusCode()).isEqualTo(429);
		JsonNode body = json.readTree(limited.body());
		assertThat(body.at("/code").asString()).isEqualTo("TOO_MANY_ATTEMPTS");
		long retryAfter = Long.parseLong(limited.headers().firstValue("Retry-After").orElseThrow());
		assertThat(retryAfter).isBetween(240L, 300L);
		assertThat(body.at("/details/retryAfterSeconds").asLong()).isEqualTo(retryAfter);
		assertThat(body.at("/details/retryAfterMinutes").asLong()).isEqualTo(5);
		// the client IP comes from X-Forwarded-For (sent by the trusted proxy): another client is not limited
		assertThat(new Browser("203.0.113.8").login("0559990099", "guess-x").statusCode()).isEqualTo(401);
	}

	@Test
	void healthIsPublicButOnlyAsAStatusAndActuatorShowsNothingElse() throws Exception {
		HttpResponse<String> health = new Browser("198.51.100.9").get("/api/health");
		assertThat(health.statusCode()).isEqualTo(200);
		assertThat(json.readTree(health.body()).toString()).isEqualTo("{\"status\":\"UP\"}");
		assertThat(health.headers().firstValue("Cache-Control").orElse("")).contains("no-store");

		Browser docker = new Browser(null);
		HttpResponse<String> readiness = docker.get("/actuator/health/readiness");
		assertThat(readiness.statusCode()).isEqualTo(200);
		assertThat(readiness.body()).contains("UP").doesNotContain("components").doesNotContain("db");
		assertThat(docker.get("/actuator/health/liveness").statusCode()).isEqualTo(200);
		assertThat(docker.get("/actuator/health").body()).doesNotContain("components");
		for (String endpoint : List.of("/actuator", "/actuator/env", "/actuator/beans", "/actuator/heapdump",
				"/actuator/metrics", "/actuator/info")) {
			assertThat(docker.get(endpoint).statusCode()).as(endpoint).isIn(401, 403, 404);
		}
	}

	@Test
	void backupAsErpBackupAndRestoreIntoANewDatabase() throws Exception {
		// what backup.sh runs inside the postgres container (local socket, no password)
		ExecResult dump = POSTGRES.execInContainer("pg_dump", "-U", "erp_backup", "-d", "erp", "-Fc", "-f",
				"/tmp/erp.dump");
		assertThat(dump.getExitCode()).as(dump.getStderr()).isZero();
		ExecResult list = POSTGRES.execInContainer("pg_restore", "--list", "/tmp/erp.dump");
		assertThat(list.getExitCode()).isZero();
		// erp_backup can read everything but write nothing
		ExecResult write = POSTGRES.execInContainer("psql", "-U", "erp_backup", "-d", "erp", "-c",
				"DELETE FROM document_sequence");
		assertThat(write.getExitCode()).isNotZero();
		assertThat(write.getStderr()).contains("permission denied");
		// ... and has no password: it can't log in over the network
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> DriverManager.getConnection(erpUrl(), "erp_backup", ""))
			.isInstanceOf(java.sql.SQLException.class);

		// what restore.sh runs: a NEW database owned by erp_owner, pg_restore as the image superuser
		ExecResult create = POSTGRES.execInContainer("psql", "-v", "ON_ERROR_STOP=1", "-U", "postgres", "-d", "postgres",
				"-c", "CREATE DATABASE erp_restore_check OWNER erp_owner ENCODING 'UTF8' TEMPLATE template0");
		assertThat(create.getExitCode()).as(create.getStderr()).isZero();
		ExecResult restore = POSTGRES.execInContainer("pg_restore", "-U", "postgres", "-d", "erp_restore_check",
				"--exit-on-error", "/tmp/erp.dump");
		assertThat(restore.getExitCode()).as(restore.getStderr()).isZero();
		String count = "SELECT (SELECT COUNT(*) FROM tenant) || '/' || (SELECT COUNT(*) FROM app_user) || '/' || "
				+ "(SELECT max(version::int) FROM flyway_schema_history)";
		ExecResult original = POSTGRES.execInContainer("psql", "-U", "postgres", "-d", "erp", "-tAc", count);
		ExecResult restored = POSTGRES.execInContainer("psql", "-U", "postgres", "-d", "erp_restore_check", "-tAc", count);
		assertThat(restored.getStdout().strip()).isEqualTo(original.getStdout().strip());
		// the restored copy keeps its security: RLS forced, policies for erp_owner, erp_app grants
		ExecResult forced = POSTGRES.execInContainer("psql", "-U", "postgres", "-d", "erp_restore_check", "-tAc",
				"SELECT COUNT(*) FROM pg_class WHERE relname IN ('tenant', 'app_user', 'customer', 'audit_log')"
						+ " AND relforcerowsecurity");
		assertThat(forced.getStdout().strip()).isEqualTo("4");
		POSTGRES.execInContainer("psql", "-U", "postgres", "-d", "postgres", "-c",
				"DROP DATABASE erp_restore_check WITH (FORCE)");
	}

	// ---------- helpers ----------

	private static int latestMigration() throws Exception {
		try (var files = java.nio.file.Files.list(Path.of("src", "main", "resources", "db", "migration"))) {
			return files.map(p -> p.getFileName().toString())
				.filter(n -> n.matches("V\\d+__.*\\.sql"))
				.mapToInt(n -> Integer.parseInt(n.substring(1, n.indexOf("__"))))
				.max().orElseThrow();
		}
	}

	private record Streams(PrintStream out, PrintStream err) {
	}

	private record Out(int code, String text, String err) {

		String find(String regex) {
			java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(text);
			assertThat(m.find()).as("'%s' in %s", regex, text).isTrue();
			return m.group(1);
		}

	}

	private static Out cli(Function<Streams, Integer> command) {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		ByteArrayOutputStream err = new ByteArrayOutputStream();
		int code = command.apply(new Streams(new PrintStream(out, true, StandardCharsets.UTF_8),
				new PrintStream(err, true, StandardCharsets.UTF_8)));
		return new Out(code, out.toString(StandardCharsets.UTF_8), err.toString(StandardCharsets.UTF_8));
	}

	/**
	 * A browser behind the proxy: keeps its cookies BY HAND (they are Secure: java.net's cookie manager would not send
	 * them over the test's plain http), does the CSRF dance like the SPA, and sends X-Forwarded-For = its client IP
	 * like Caddy does (null = a request from inside the container, like Docker's healthcheck).
	 */
	private final class Browser {

		private final String clientIp;

		private final Map<String, String> cookies = new LinkedHashMap<>();

		Browser(String clientIp) {
			this.clientIp = clientIp;
		}

		HttpResponse<String> get(String path) throws Exception {
			return send(request(path).GET());
		}

		HttpResponse<String> login(String login, String password) throws Exception {
			if (!cookies.containsKey("XSRF-TOKEN")) {
				get("/api/auth/csrf");
			}
			String body = json.writeValueAsString(Map.of("login", login, "password", password));
			return send(request("/api/auth/login").header("Content-Type", "application/json")
				.header("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN"))
				.POST(HttpRequest.BodyPublishers.ofString(body)));
		}

		private HttpRequest.Builder request(String path) {
			HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
			if (clientIp != null) {
				builder.header("X-Forwarded-For", clientIp);
			}
			if (!cookies.isEmpty()) {
				List<String> pairs = new ArrayList<>();
				cookies.forEach((name, value) -> pairs.add(name + "=" + value));
				builder.header("Cookie", String.join("; ", pairs));
			}
			return builder;
		}

		private HttpResponse<String> send(HttpRequest.Builder builder) throws Exception {
			HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
			for (String setCookie : response.headers().allValues("Set-Cookie")) {
				String pair = setCookie.split(";", 2)[0];
				String name = pair.substring(0, pair.indexOf('='));
				String value = pair.substring(pair.indexOf('=') + 1);
				if (value.isEmpty() || setCookie.contains("Max-Age=0")) {
					cookies.remove(name);
				}
				else {
					cookies.put(name, value);
				}
			}
			return response;
		}

	}

}
