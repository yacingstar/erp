package dz.erp.backend.payments.opening;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * The opening balance (solde initial) of ONE customer or ONE supplier (BLUEPRINT Group 6, unique index: one per
 * partner): the debt that existed before the company started with the ERP. Positive = the customer owes us / we owe
 * the supplier; negative = the opposite. Payments can be allocated to it like to an invoice. The partner never changes.
 */
@Entity
@Table(name = "opening_balance")
public class OpeningBalance extends CompanyScopedEntity {

	@Column(name = "customer_id", updatable = false)
	private Long customerId;

	@Column(name = "supplier_id", updatable = false)
	private Long supplierId;

	@Column(name = "balance_date", nullable = false)
	private LocalDate balanceDate;

	@Column(name = "amount", nullable = false, precision = 18, scale = 2)
	private BigDecimal amount;

	@Generated
	@JdbcTypeCode(SqlTypes.CHAR)
	@Column(name = "currency", length = 3, insertable = false, updatable = false)
	private String currency;

	@Column(name = "notes")
	private String notes;

	protected OpeningBalance() {
	}

	OpeningBalance(CompanyScope scope, Long customerId, Long supplierId) {
		super(scope);
		this.customerId = customerId;
		this.supplierId = supplierId;
	}

	void change(LocalDate balanceDate, BigDecimal amount, String notes) {
		this.balanceDate = balanceDate;
		this.amount = amount;
		this.notes = notes;
	}

	public Long getCustomerId() {
		return customerId;
	}

	public Long getSupplierId() {
		return supplierId;
	}

	public LocalDate getBalanceDate() {
		return balanceDate;
	}

	public BigDecimal getAmount() {
		return amount;
	}

	public String getCurrency() {
		return currency;
	}

	public String getNotes() {
		return notes;
	}

}
