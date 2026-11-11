package dz.erp.backend.shared.audit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Set;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.testcontainers.postgresql.PostgreSQLContainer;

import dz.erp.backend.TestcontainersConfiguration;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.tenant.TenantContext;
import dz.erp.backend.shared.tenant.TenantId;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

/** Spring Data JPA auditing fills created_* / updated_* from the current user, through RLS as erp_app. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AuditingIntegrationTests {

	@Autowired
	private PostgreSQLContainer postgres;

	@Autowired
	private TransactionTemplate tx;

	@PersistenceContext
	private EntityManager em;

	private JdbcClient owner;

	private TenantId tenant;

	private long companyId;

	@BeforeAll
	void createTenant() {
		owner = JdbcClient.create(
				new DriverManagerDataSource(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword()));
		tenant = TenantId.of(owner.sql("INSERT INTO tenant (name, subscription_ends_on) VALUES ('Audit', DATE '2099-12-31') RETURNING id")
			.query(Long.class).single());
		companyId = owner.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Audit SARL') RETURNING id")
			.param(tenant.value()).query(Long.class).single();
	}

	private CurrentUser user(long userId) {
		return new CurrentUser(userId, tenant, companyId, Set.of(), Set.of(), false);
	}

	private Map<String, Object> auditColumns(long id) {
		return owner.sql("SELECT created_by, updated_by, created_at IS NOT NULL AS c, updated_at >= created_at AS u FROM unit WHERE id = ?")
			.param(id).query().singleRow();
	}

	@Test
	void createdAndUpdatedByComeFromTheCurrentUser() {
		long id = CurrentUserContext.callAs(user(42), () -> tx.execute(status -> {
			AuditedUnit unit = new AuditedUnit(tenant.value(), companyId, "AUD1", "Audit 1");
			em.persist(unit);
			em.flush();
			return unit.getId();
		}));
		assertThat(auditColumns(id)).containsEntry("created_by", 42L).containsEntry("updated_by", 42L)
			.containsEntry("c", true).containsEntry("u", true);

		CurrentUserContext.runAs(user(43), () -> tx.executeWithoutResult(status -> {
			em.find(AuditedUnit.class, id).rename("Audit 1 bis");
		}));
		assertThat(auditColumns(id)).as("only updated_by changes").containsEntry("created_by", 42L)
			.containsEntry("updated_by", 43L);
	}

	@Test
	void withoutAUserTheAuditorIsNull() {
		long id = TenantContext.callAs(tenant, () -> tx.execute(status -> {
			AuditedUnit unit = new AuditedUnit(tenant.value(), companyId, "AUD2", "Audit 2");
			em.persist(unit);
			em.flush();
			return unit.getId();
		}));
		assertThat(auditColumns(id)).containsEntry("created_by", null).containsEntry("updated_by", null);
	}

	@Test
	void bindingAUserAlsoBindsItsTenant() {
		CurrentUserContext.runAs(user(7), () -> {
			assertThat(TenantContext.current()).contains(tenant);
			assertThat(CurrentUserContext.require().userId()).isEqualTo(7);
		});
		assertThat(CurrentUserContext.current()).isEmpty();
		assertThat(TenantContext.current()).isEmpty();
	}

}
