package dz.erp.backend.shared.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.MappedSuperclass;

import dz.erp.backend.shared.audit.AuditedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * Base class of every entity that belongs to ONE company (all master data, depots, documents...):
 * id + tenant_id + company_id + the 4 audit columns (from {@link AuditedEntity}).
 * <p>
 * tenant_id and company_id are set once, in the constructor, from the {@link CompanyScope} of the logged-in user,
 * and are never updatable: a row can never move to another company.
 * <p>
 * References to other rows (family, unit, price level...) are mapped as plain id columns ({@code Long familyId}),
 * not as {@code @ManyToOne}: see the report "13-masterdata-backend" for why. The database's composite foreign keys
 * (company_id, x_id) stay the last guard; the services check the references first to answer clean errors.
 */
@MappedSuperclass
public abstract class CompanyScopedEntity extends AuditedEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "tenant_id", nullable = false, updatable = false)
	private long tenantId;

	@Column(name = "company_id", nullable = false, updatable = false)
	private long companyId;

	/** For JPA only. */
	protected CompanyScopedEntity() {
	}

	protected CompanyScopedEntity(CompanyScope scope) {
		this.tenantId = scope.tenantId().value();
		this.companyId = scope.companyId();
	}

	public Long getId() {
		return id;
	}

	public long getTenantId() {
		return tenantId;
	}

	public long getCompanyId() {
		return companyId;
	}

}
