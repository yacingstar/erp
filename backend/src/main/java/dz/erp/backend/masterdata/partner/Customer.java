package dz.erp.backend.masterdata.partner;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.security.CompanyScope;

/** A customer. The COMPTOIR customer (counter sales) is created at onboarding and can't be archived. */
@Entity
@Table(name = "customer")
public class Customer extends Partner {

	/** Code of the counter-sale customer created by the onboarding. */
	public static final String COUNTER_CODE = "COMPTOIR";

	@Column(name = "tax_regime", nullable = false)
	private String taxRegime;

	@Column(name = "tva_exempt", nullable = false)
	private boolean tvaExempt;

	@Column(name = "price_level_id", nullable = false)
	private Long priceLevelId;

	/** null = no limit. */
	@Column(name = "credit_limit", precision = 18, scale = 2)
	private BigDecimal creditLimit;

	protected Customer() {
	}

	public Customer(CompanyScope scope, PartnerFields fields, CustomerTerms terms) {
		super(scope, fields);
		applyTerms(terms);
	}

	public void apply(PartnerFields fields, CustomerTerms terms) {
		applyFields(fields);
		applyTerms(terms);
	}

	private void applyTerms(CustomerTerms terms) {
		this.taxRegime = terms.taxRegime();
		this.tvaExempt = terms.tvaExempt();
		this.priceLevelId = terms.priceLevelId();
		this.creditLimit = terms.creditLimit();
	}

	public CustomerTerms terms() {
		return new CustomerTerms(taxRegime, tvaExempt, priceLevelId, creditLimit);
	}

	public boolean isCounterCustomer() {
		return COUNTER_CODE.equals(getCode());
	}

	public Long getPriceLevelId() {
		return priceLevelId;
	}

}
