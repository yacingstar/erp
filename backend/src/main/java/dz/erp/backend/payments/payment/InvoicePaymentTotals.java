package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.Map;

import dz.erp.backend.purchases.SupplierInvoicePayments;
import dz.erp.backend.sales.InvoicePayments;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The payments module's answer to "how much of these invoices is paid?", for the two modules that own invoices:
 * sales ({@link InvoicePayments}) and purchases ({@link SupplierInvoicePayments}). Both interfaces belong to those
 * modules and are implemented here, so the dependency arrows stay payments → sales and payments → purchases.
 */
final class InvoicePaymentTotals {

	private InvoicePaymentTotals() {
	}

	@Component
	@Transactional(readOnly = true)
	static class Sales implements InvoicePayments {

		private final PaymentAllocations allocations;

		Sales(PaymentAllocations allocations) {
			this.allocations = allocations;
		}

		@Override
		public Map<Long, BigDecimal> paidAmounts(Collection<Long> invoiceIds) {
			return allocations.paidSalesInvoices(invoiceIds);
		}

	}

	@Component
	@Transactional(readOnly = true)
	static class Purchases implements SupplierInvoicePayments {

		private final PaymentAllocations allocations;

		Purchases(PaymentAllocations allocations) {
			this.allocations = allocations;
		}

		@Override
		public Map<Long, BigDecimal> paidAmounts(Collection<Long> invoiceIds) {
			return allocations.paidPurchaseInvoices(invoiceIds);
		}

	}

}
