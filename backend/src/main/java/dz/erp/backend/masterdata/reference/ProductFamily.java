package dz.erp.backend.masterdata.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** A product family; families form a tree through {@code parentId} (null = top level). */
@Entity
@Table(name = "product_family")
public class ProductFamily extends ArchivableEntity {

	@Column(name = "name", nullable = false)
	private String name;

	/** Plain id column (see CompanyScopedEntity): the DB checks (company_id, parent_id) → product_family. */
	@Column(name = "parent_id")
	private Long parentId;

	protected ProductFamily() {
	}

	public ProductFamily(CompanyScope scope, String name, Long parentId) {
		super(scope);
		change(name, parentId);
	}

	public void change(String name, Long parentId) {
		this.name = name;
		this.parentId = parentId;
	}

	public String getName() {
		return name;
	}

	public Long getParentId() {
		return parentId;
	}

}
