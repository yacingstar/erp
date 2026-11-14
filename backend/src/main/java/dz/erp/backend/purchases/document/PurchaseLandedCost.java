package dz.erp.backend.purchases.document;

import java.math.BigDecimal;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** An extra cost of a reception (transport, unloading, customs...), spread over the lines by VALUE or QUANTITY. */
@Entity
@Table(name = "purchase_landed_cost")
public class PurchaseLandedCost extends CompanyScopedEntity {

	static final String VALUE = "VALUE";

	static final String QUANTITY = "QUANTITY";

	@Column(name = "document_id", nullable = false, updatable = false)
	private long documentId;

	@Column(name = "description", nullable = false)
	private String description;

	@Column(name = "amount_ht", nullable = false, precision = 18, scale = 2)
	private BigDecimal amountHt;

	/** The transporter, if known. */
	@Column(name = "supplier_id")
	private Long supplierId;

	@Column(name = "allocation_method", nullable = false)
	private String allocationMethod;

	protected PurchaseLandedCost() {
	}

	PurchaseLandedCost(CompanyScope scope, long documentId) {
		super(scope);
		this.documentId = documentId;
	}

	void change(String description, BigDecimal amountHt, Long supplierId, String allocationMethod) {
		this.description = description;
		this.amountHt = amountHt;
		this.supplierId = supplierId;
		this.allocationMethod = allocationMethod;
	}

	long getDocumentId() {
		return documentId;
	}

	String getDescription() {
		return description;
	}

	BigDecimal getAmountHt() {
		return amountHt;
	}

	Long getSupplierId() {
		return supplierId;
	}

	String getAllocationMethod() {
		return allocationMethod;
	}

}
