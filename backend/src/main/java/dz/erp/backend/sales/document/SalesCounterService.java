package dz.erp.backend.sales.document;

import java.util.List;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Counter sale (vente comptoir, BLUEPRINT Group 3): a direct INVOICE ({@code is_counter_sale}) created AND validated
 * in ONE transaction, with the permission sales.counter only (a cashier has neither sales.create nor
 * sales.validate). Customer COMPTOIR by default (or a chosen one), payment CASH by default (so the stamp duty
 * applies), depot from the request (the user must have access to it). Same price / discount / below-cost / stock
 * rules as any direct invoice; the credit check is skipped for COMPTOIR (never limited) but applies to a chosen
 * customer with a credit limit.
 * <p>
 * Not yet: the payment and the cash movement in the open cash session (phase F, BLUEPRINT pending hardening).
 */
@Service
@Transactional
public class SalesCounterService {

	private final SalesDraftService drafts;

	private final SalesValidationService validation;

	private final SalesReadService read;

	private final CustomerDirectory customers;

	SalesCounterService(SalesDraftService drafts, SalesValidationService validation, SalesReadService read,
			CustomerDirectory customers) {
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
				List.of(), null, r.notes(), r.lines());
		SalesDocument doc = drafts.createDraft(invoice, true);
		validation.validateLocked(doc, Boolean.TRUE.equals(r.acceptBelowCost()),
				Boolean.TRUE.equals(r.acceptCreditLimitOverride()));
		return read.detail(doc);
	}

}
