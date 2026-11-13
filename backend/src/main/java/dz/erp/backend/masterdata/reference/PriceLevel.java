package dz.erp.backend.masterdata.reference;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** A selling price level (Gros, Demi-gros, Détail...). Exactly one level of the company is the default. */
@Entity
@Table(name = "price_level")
public class PriceLevel extends ArchivableEntity {

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@Column(name = "is_default", nullable = false)
	private boolean isDefault;

	protected PriceLevel() {
	}

	public PriceLevel(CompanyScope scope, String name, int sortOrder) {
		super(scope);
		change(name, sortOrder);
	}

	public void change(String name, int sortOrder) {
		this.name = name;
		this.sortOrder = sortOrder;
	}

	/** Only {@link PriceLevelService} calls these, after unsetting the previous default. */
	void markDefault(boolean isDefault) {
		this.isDefault = isDefault;
	}

	public String getName() {
		return name;
	}

	public int getSortOrder() {
		return sortOrder;
	}

	public boolean isDefault() {
		return isDefault;
	}

}
