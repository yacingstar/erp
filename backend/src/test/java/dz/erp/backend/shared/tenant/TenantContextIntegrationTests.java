package dz.erp.backend.shared.tenant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.postgresql.PostgreSQLContainer;

import dz.erp.backend.TestcontainersConfiguration;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * End-to-end proof of the tenant context, through the application's own beans (erp_app DataSource, transaction
 * manager, JdbcClient, JPA EntityManager), not through psql.
 * <p>
 * Pool size 1: every transaction gets the SAME physical connection, so "no leak on a reused pooled connection"
 * is really tested.
 * <p>
 * Test data is created by the OWNER role (the container superuser) with a separate JdbcClient, because erp_app
 * may not insert tenants.
 */
@SpringBootTest(properties = "spring.datasource.hikari.maximum-pool-size=1")
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TenantContextIntegrationTests {

	private static final String COMPANIES_SQL = "SELECT legal_name FROM company ORDER BY legal_name";

	@Autowired
	private JdbcClient jdbc;                         // the app's JdbcClient (erp_app)

	@PersistenceContext
	private EntityManager em;                        // the app's JPA EntityManager (erp_app)

	@Autowired
	private TransactionTemplate tx;                  // uses TenantAwareJpaTransactionManager

	@Autowired
	private PostgreSQLContainer postgres;

	private JdbcClient owner;

	private TenantId tenantA;

	private TenantId tenantB;

	@BeforeAll
	void createTwoTenantsAsOwner() {
		owner = JdbcClient.create(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
		tenantA = TenantId.of(insertTenantWithCompany("Tenant A", "Company A"));
		tenantB = TenantId.of(insertTenantWithCompany("Tenant B", "Company B"));
	}

	@AfterAll
	void deleteTestData() {
		owner.sql("DELETE FROM company WHERE tenant_id IN (:ids)")
			.param("ids", List.of(tenantA.value(), tenantB.value()))
			.update();
		owner.sql("DELETE FROM tenant WHERE id IN (:ids)")
			.param("ids", List.of(tenantA.value(), tenantB.value()))
			.update();
	}

	private long insertTenantWithCompany(String tenantName, String companyName) {
		long tenantId = owner.sql("INSERT INTO tenant (name, subscription_ends_on) VALUES (?, DATE '2099-12-31') RETURNING id")
			.param(tenantName)
			.query(Long.class)
			.single();
		owner.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, ?)")
			.param(tenantId)
			.param(companyName)
			.update();
		return tenantId;
	}

	// ---------- helpers: one transaction each, through JdbcClient or through JPA ----------

	private List<String> companiesViaJdbc() {
		return tx.execute(status -> jdbc.sql(COMPANIES_SQL).query(String.class).list());
	}

	@SuppressWarnings("unchecked")
	private List<String> companiesViaJpa() {
		return tx.execute(status -> em.createNativeQuery(COMPANIES_SQL, String.class).getResultList());
	}

	/** What one transaction sees: which physical connection, the tenant setting, the visible companies. */
	private record Snapshot(int backendPid, String tenantSetting, List<String> companies) {
	}

	private Snapshot snapshot() {
		return tx.execute(status -> new Snapshot(
				jdbc.sql("SELECT pg_backend_pid()").query(Integer.class).single(),
				jdbc.sql("SELECT current_setting('app.tenant_id', true)").query(String.class).optional().orElse(null),
				jdbc.sql(COMPANIES_SQL).query(String.class).list()));
	}

	// ---------- tests ----------

	@Test
	void appConnectsAsErpAppWithRlsEnforced() {
		Map<String, Object> role = jdbc
			.sql("SELECT current_user AS name, rolsuper, rolbypassrls FROM pg_roles WHERE rolname = current_user")
			.query()
			.singleRow();
		assertThat(role).containsEntry("name", "erp_app")
			.containsEntry("rolsuper", false)
			.containsEntry("rolbypassrls", false);
	}

	@Test
	void tenantASeesOnlyItsOwnCompany() {
		assertThat(TenantContext.callAs(tenantA, this::companiesViaJdbc)).containsExactly("Company A");
		assertThat(TenantContext.callAs(tenantA, this::companiesViaJpa)).containsExactly("Company A");
	}

	@Test
	void tenantBSeesOnlyItsOwnCompany() {
		assertThat(TenantContext.callAs(tenantB, this::companiesViaJdbc)).containsExactly("Company B");
		assertThat(TenantContext.callAs(tenantB, this::companiesViaJpa)).containsExactly("Company B");
	}

	@Test
	void withoutTenantNothingIsVisibleAndNoError() {
		assertThat(companiesViaJdbc()).isEmpty();
		assertThat(companiesViaJpa()).isEmpty();
		// outside any transaction (auto-commit): no tenant either
		assertThat(jdbc.sql(COMPANIES_SQL).query(String.class).list()).isEmpty();
	}

	@Test
	void noLeakOnTheSamePooledConnection() {
		Snapshot asA = TenantContext.callAs(tenantA, this::snapshot);
		Snapshot afterA = snapshot();                                  // next transaction, no tenant

		assertThat(afterA.backendPid()).as("same physical connection (pool size 1)").isEqualTo(asA.backendPid());
		assertThat(asA.tenantSetting()).isEqualTo(Long.toString(tenantA.value()));
		assertThat(asA.companies()).containsExactly("Company A");

		// After A's transaction the setting is '' (not NULL) on this connection: the case that crashed before V11.
		assertThat(afterA.tenantSetting()).isNullOrEmpty();
		assertThat(afterA.companies()).isEmpty();

		// and then B on the same connection sees only B
		Snapshot asB = TenantContext.callAs(tenantB, this::snapshot);
		assertThat(asB.backendPid()).isEqualTo(asA.backendPid());
		assertThat(asB.companies()).containsExactly("Company B");
	}

	@Test
	void writesForAnotherTenantAreRejected() {
		assertThatThrownBy(() -> TenantContext.runAs(tenantA, () -> tx.executeWithoutResult(status -> jdbc
			.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Intruder')")
			.param(tenantB.value())
			.update())))
			.rootCause()                              // Spring wraps the PSQLException
			.hasMessageContaining("new row violates row-level security policy for table \"company\"");
		assertThat(TenantContext.callAs(tenantB, this::companiesViaJdbc)).containsExactly("Company B");
	}

	@Test
	void tenantIsGoneAfterTheBlockEvenOnException() {
		assertThat(TenantContext.current()).isEmpty();
		assertThatThrownBy(() -> TenantContext.runAs(tenantA, () -> {
			assertThat(TenantContext.current()).contains(tenantA);
			throw new IllegalStateException("boom");
		})).hasMessage("boom");
		assertThat(TenantContext.current()).isEmpty();
	}

	@Test
	void cannotSwitchTenantInsideAnOpenTransaction() {
		// started with no tenant, then trying to become A: refused
		assertThatThrownBy(() -> tx.executeWithoutResult(status -> TenantContext.runAs(tenantA, () -> {
		}))).isInstanceOf(IllegalStateException.class);

		// started as A, then trying to become B: refused
		assertThatThrownBy(() -> TenantContext.runAs(tenantA,
				() -> tx.executeWithoutResult(status -> TenantContext.runAs(tenantB, () -> {
				})))).isInstanceOf(IllegalStateException.class);

		// started as A, "runAs(A)" again inside: allowed (same tenant)
		List<String> again = TenantContext.callAs(tenantA,
				() -> tx.execute(status -> TenantContext.callAs(tenantA,
						() -> jdbc.sql(COMPANIES_SQL).query(String.class).list())));
		assertThat(again).containsExactly("Company A");
	}

}
