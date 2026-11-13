package dz.erp.backend.masterdata.partner;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.security.CompanyScope;

/** A supplier: the shared partner fields only. */
@Entity
@Table(name = "supplier")
public class Supplier extends Partner {

	protected Supplier() {
	}

	public Supplier(CompanyScope scope, PartnerFields fields) {
		super(scope, fields);
	}

	public void apply(PartnerFields fields) {
		applyFields(fields);
	}

}
