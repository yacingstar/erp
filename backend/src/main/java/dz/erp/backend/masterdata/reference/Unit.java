package dz.erp.backend.masterdata.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** A unit of measure (PCS, KG, L...): the base unit in which a product's stock is kept. */
@Entity
@Table(name = "unit")
public class Unit extends ArchivableEntity {

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "name_fr", nullable = false)
	private String nameFr;

	@Column(name = "name_ar")
	private String nameAr;

	protected Unit() {
	}

	public Unit(CompanyScope scope, String code, String nameFr, String nameAr) {
		super(scope);
		change(code, nameFr, nameAr);
	}

	public void change(String code, String nameFr, String nameAr) {
		this.code = code;
		this.nameFr = nameFr;
		this.nameAr = nameAr;
	}

	public String getCode() {
		return code;
	}

	public String getNameFr() {
		return nameFr;
	}

	public String getNameAr() {
		return nameAr;
	}

}
