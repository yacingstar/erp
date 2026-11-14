package dz.erp.backend.sales.document;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.CompanyScopedEntity;
import dz.erp.backend.shared.security.CompanyScope;

/** "This invoice bills this delivery note". A delivery is on at most one invoice (UNIQUE delivery_id). */
@Entity
@Table(name = "sales_invoice_delivery")
public class SalesInvoiceDelivery extends CompanyScopedEntity {

	@Column(name = "invoice_id", nullable = false, updatable = false)
	private long invoiceId;

	@Column(name = "delivery_id", nullable = false, updatable = false)
	private long deliveryId;

	protected SalesInvoiceDelivery() {
	}

	SalesInvoiceDelivery(CompanyScope scope, long invoiceId, long deliveryId) {
		super(scope);
		this.invoiceId = invoiceId;
		this.deliveryId = deliveryId;
	}

	long getInvoiceId() {
		return invoiceId;
	}

	long getDeliveryId() {
		return deliveryId;
	}

}
