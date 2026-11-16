package dz.erp.backend.sales.document;

import java.math.BigDecimal;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;
import dz.erp.backend.sales.CustomerPaymentParts;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A customer's credit position, computed (never stored, BLUEPRINT Group 6), with the SAME numbers the credit-limit
 * check uses ({@link SalesCreditCheck}), so the screen and the check can never disagree:
 * <pre>
 * balance        = opening balance + validated invoices - validated credit notes - validated, not bounced payments IN
 *                  + validated, not bounced refunds OUT to the customer (prompt 24)
 * openDeliveries = validated deliveries not on a validated invoice yet (their TTC)
 * available      = credit limit - balance - openDeliveries          (null when the customer has no limit / COMPTOIR)
 * </pre>
 * GET /api/sales/customers/{id}/exposure answers it for the sales screens (side panel of the editor, counter screen).
 */
@Service
@Transactional(readOnly = true)
public class SalesExposure {

	/** The parts of the balance of one customer. */
	record Position(BigDecimal openingBalance, BigDecimal invoices, BigDecimal creditNotes, BigDecimal paymentsIn,
			BigDecimal refunds, BigDecimal balance, BigDecimal openDeliveries) {
	}

	private final CustomerDirectory customers;

	private final SalesReceivables receivables;

	private final CustomerPaymentParts payments;

	SalesExposure(CustomerDirectory customers, SalesReceivables receivables, CustomerPaymentParts payments) {
		this.customers = customers;
		this.receivables = receivables;
		this.payments = payments;
	}

	/** The position of a customer of the current company (the caller holds the per-customer lock if it needs one). */
	Position position(long customerId) {
		SalesReceivables.Parts sales = receivables.customerParts(customerId, null);
		CustomerPaymentParts.Parts paid = payments.of(customerId);
		BigDecimal balance = paid.openingBalance().add(sales.invoicedNet()).subtract(paid.paymentsIn())
			.add(paid.refundsOut());
		return new Position(paid.openingBalance(), sales.invoices(), sales.creditNotes(), paid.paymentsIn(),
				paid.refundsOut(), balance, sales.openDeliveries());
	}

	/** The answer of GET /customers/{id}/exposure; 404 NOT_FOUND for a customer of another company. */
	public SalesDto.Exposure exposure(long customerId) {
		CustomerInfo c = customers.customer(customerId).orElseThrow(Errors::notFound);
		Position p = position(customerId);
		boolean limited = !c.isCounterCustomer() && c.creditLimit() != null;
		BigDecimal available = limited ? c.creditLimit().subtract(p.balance()).subtract(p.openDeliveries()) : null;
		return new SalesDto.Exposure(c.id(), c.code(), c.name(), c.isCounterCustomer(), c.active(), c.priceLevelId(),
				customers.priceLevelName(c.priceLevelId()).orElse(null), c.paymentTermsDays(), c.taxRegime(),
				c.tvaExempt(), p.openingBalance(), p.invoices(), p.creditNotes(), p.paymentsIn(), p.refunds(),
				p.balance(), p.openDeliveries(), limited ? c.creditLimit() : null, available);
	}

}
