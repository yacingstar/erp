package dz.erp.backend.shared.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.MappedSuperclass;

import dz.erp.backend.shared.security.CompanyScope;

/**
 * A company-scoped row that is archived, never deleted (master data, depots...): the {@code active} column.
 * Archived rows are hidden from lists by default ({@link ArchiveFilter#ACTIVE}) but stay in the database, because
 * documents keep pointing to them.
 */
@MappedSuperclass
public abstract class ArchivableEntity extends CompanyScopedEntity {

	@Column(name = "active", nullable = false)
	private boolean active = true;

	protected ArchivableEntity() {
	}

	protected ArchivableEntity(CompanyScope scope) {
		super(scope);
	}

	public boolean isActive() {
		return active;
	}

	/** The caller checks the business rules first (e.g. "not used by active rows"). */
	public void archive() {
		this.active = false;
	}

	public void unarchive() {
		this.active = true;
	}

}
