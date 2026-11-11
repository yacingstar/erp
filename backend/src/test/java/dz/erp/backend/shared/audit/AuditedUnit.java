package dz.erp.backend.shared.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * TEST-ONLY entity on the real {@code unit} table, used to prove that {@link AuditedEntity} fills the audit columns.
 * (Only the columns needed here are mapped; Hibernate's "validate" accepts that.)
 */
@Entity
@Table(name = "unit")
class AuditedUnit extends AuditedEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "tenant_id", nullable = false)
	private long tenantId;

	@Column(name = "company_id", nullable = false)
	private long companyId;

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "name_fr", nullable = false)
	private String nameFr;

	protected AuditedUnit() {
	}

	AuditedUnit(long tenantId, long companyId, String code, String nameFr) {
		this.tenantId = tenantId;
		this.companyId = companyId;
		this.code = code;
		this.nameFr = nameFr;
	}

	Long getId() {
		return id;
	}

	void rename(String newName) {
		this.nameFr = newName;
	}

}
