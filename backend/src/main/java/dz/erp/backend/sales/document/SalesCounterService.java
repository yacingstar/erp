package dz.erp.backend.sales.document;

import java.util.List;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;
import dz.erp.backend.sales.CounterSalePayments;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Counter sale (vente comptoir, BLUEPRINT Group 3): a direct INVOICE ({@code is_counter_sale}) created AND validated
 * in ONE transaction, with the permission sales.counter only (a cashier has neither sales.create nor
 * sales.validate). Customer COMPTOIR by default (or a chosen one), payment CASH by default (so the stamp duty
 * applies), depot from the request (the user must have access to it). Same price / discount / below-cost / stock
 * rules as any direct invoice; the credit check is skipped for COMPTOIR (never limited) and for a sale paid at once:
 * it applies only to a chosen customer with a credit limit buying "à terme" (TERM, prompt 21).
 * <p>
 * <p>
 * Payment (prompt 20): unless the method is TERM, the invoice is paid at once. After the validation, still in the SAME
 * transaction, {@link CounterSalePayments} (implemented by the payments module) creates a validated payment IN of the
 * invoice TTC, allocated to the invoice, and its treasury movement (CASH: in the open cash session of the depot's cash
 * box). Any refusal there (409 NO_OPEN_CASH_SESSION, a missing cheque number...) rolls the whole sale back: no
 * invoice, no stock move, no number used.
 */
@Service
@Transactional
public class SalesCounterService {

	/** "À terme": the customer pays later, no payment is recorded. */
	private static final String TERM = "TERM";

	private final SalesDraftService drafts;

	private final SalesValidationService validation;

	private final SalesReadService read;

	private final CustomerDirectory customers;

	private final CounterSalePayments payments;

	SalesCounterService(SalesDraftService drafts, SalesValidationService validation, SalesReadService read,
			CustomerDirectory customers, CounterSalePayments payments) {
		this.payments = payments;
		this.drafts = drafts;
		this.validation = validation;
		this.read = read;
		this.customers = customers;
	}

	public SalesDto.Detail sell(SalesDto.CounterRequest r) {
		CustomerInfo customer = r.customerId() == null ? customers.counterCustomer()
				: customers.requireActiveCustomer(r.customerId(), "customerId");
		SalesDto.Request invoice = new SalesDto.Request(SalesDocument.INVOICE, customer.id(), r.depotId(), null, null,
				r.globalDiscountPct(), r.paymentMethod() == null ? SalesDocument.CASH : r.paymentMethod(), null,
				List.of(), null, r.notes(), r.lines(), null);
		SalesDocument doc = drafts.createDraft(invoice, true);
		validation.validateLocked(doc, Boolean.TRUE.equals(r.acceptBelowCost()),
				Boolean.TRUE.equals(r.acceptCreditLimitOverride()));
		if (!TERM.equals(doc.getPaymentMethod())) {
			payments.record(doc.getId(), doc.getCustomerId(), doc.getDepotId(), doc.getDocDate(), doc.getTotalTtc(),
					new CounterSalePayments.Paid(doc.getPaymentMethod(), r.treasuryAccountId(), r.instrumentNumber(),
							r.instrumentBank(), r.instrumentDueDate(), r.drawerName()));
		}
		return read.detail(doc);
	}

}
