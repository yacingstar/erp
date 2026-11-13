package dz.erp.backend.masterdata.reference;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** A TVA rate of the company (TVA19 = 19.00 %, EXO = 0 %...). */
@Entity
@Table(name = "tax_rate")
public class TaxRate extends ArchivableEntity {

	@Column(name = "code", nullable = false)
	private String code;

	@Column(name = "name", nullable = false)
	private String name;

	/** Percent, 2 decimals: 19.00 = 19 %. */
	@Column(name = "rate", nullable = false, precision = 5, scale = 2)
	private BigDecimal rate;

	protected TaxRate() {
	}

	public TaxRate(CompanyScope scope, String code, String name, BigDecimal rate) {
		super(scope);
		change(code, name, rate);
	}

	public void change(String code, String name, BigDecimal rate) {
		this.code = code;
		this.name = name;
		this.rate = rate;
	}

	public String getCode() {
		return code;
	}

	public String getName() {
		return name;
	}

	public BigDecimal getRate() {
		return rate;
	}

}
