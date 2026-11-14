package dz.erp.backend.purchases.document;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** "This supplier invoice bills this reception". A reception is in at most one invoice (UNIQUE receipt_id). */
@Entity
@Table(name = "purchase_invoice_receipt")
public class PurchaseInvoiceReceipt extends CompanyScopedEntity {

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private long invoiceId;

	@Column(name = "receipt_id", nullable = false, updatable = false)
	private long receiptId;

	protected PurchaseInvoiceReceipt() {
	}

	PurchaseInvoiceReceipt(CompanyScope scope, long invoiceId, long receiptId) {
		super(scope);
		this.invoiceId = invoiceId;
		this.receiptId = receiptId;
	}

	long getInvoiceId() {
		return invoiceId;
	}

	long getReceiptId() {
		return receiptId;
	}

}
