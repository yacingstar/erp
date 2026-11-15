package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;

import dz.erp.backend.sales.InvoicePayments;
import dz.erp.backend.sales.SalesReceivables;
import dz.erp.backend.sales.SalesReceivables.InvoiceInfo;
import dz.erp.backend.shared.totals.InvoiceSettlement;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The paid status of VALIDATED sales invoices (lists and details): the credit notes come from sales, the payments from
 * the payments module through {@link InvoicePayments} (payments implements it: the arrow stays payments → sales).
 */
@Component
@Transactional(readOnly = true)
class SalesSettlements {

	private final SalesReceivables receivables;

	private final InvoicePayments payments;

	SalesSettlements(SalesReceivables receivables, InvoicePayments payments) {
		this.receivables = receivables;
		this.payments = payments;
	}

	/** invoice id → its settlement, for the VALIDATED invoices among {@code ids} (others absent). */
	Map<Long, SalesDto.Settlement> of(Collection<Long> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		Map<Long, BigDecimal> paid = payments.paidAmounts(ids);
		Map<Long, SalesDto.Settlement> out = new HashMap<>();
		for (InvoiceInfo i : receivables.invoices(ids)) {
			InvoiceSettlement s = new InvoiceSettlement(i.totalTtc(), i.creditedTtc(), paid.get(i.id()));
			out.put(i.id(), new SalesDto.Settlement(s.creditedTtc(), s.paid(), s.remaining(), s.status()));
		}
		return out;
	}

}
