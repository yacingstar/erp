package dz.erp.backend.payments;

import java.math.BigDecimal;

import dz.erp.backend.sales.CustomerPaymentParts;
import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Public read API of the payments module (its first code): the payments part of a customer's balance, BLUEPRINT
 * Group 6 - the opening balance, and the VALIDATED payments IN that are not bounced (a cancelled payment is no longer
 * VALIDATED, a bounced cheque / traite stops counting: the debt comes back by computation, nothing is stored).
 * <p>
 * It implements the sales module's {@link CustomerPaymentParts} interface, so sales can check a credit limit without
 * depending on payments (payments already needs sales: allocations target sales invoices). The customer statement
 * (phase F) will combine these numbers with {@code sales.SalesReceivables}, the same way.
 */
@Service
@Transactional(readOnly = true)
public class CustomerPaymentTotals implements CustomerPaymentParts {

	private final JdbcClient jdbc;

	CustomerPaymentTotals(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public Parts of(long customerId) {
		long companyId = CompanyScope.current().companyId();
		return jdbc.sql("""
				SELECT (SELECT COALESCE(SUM(o.amount), 0) FROM opening_balance o
				         WHERE o.company_id = :company AND o.customer_id = :customer) AS opening,
				       (SELECT COALESCE(SUM(p.amount), 0) FROM payment p
				         WHERE p.company_id = :company AND p.customer_id = :customer AND p.direction = 'IN'
				           AND p.status = 'VALIDATED' AND p.instrument_status IS DISTINCT FROM 'BOUNCED') AS paid,
				       (SELECT COALESCE(SUM(p.amount), 0) FROM payment p
				         WHERE p.company_id = :company AND p.customer_id = :customer AND p.direction = 'OUT'
				           AND p.status = 'VALIDATED' AND p.instrument_status IS DISTINCT FROM 'BOUNCED') AS refunded""")
			.param("company", companyId)
			.param("customer", customerId)
			.query((rs, i) -> new Parts(amount(rs.getBigDecimal("opening")), amount(rs.getBigDecimal("paid")),
					amount(rs.getBigDecimal("refunded"))))
			.single();
	}

	private static BigDecimal amount(BigDecimal value) {
		return value == null ? BigDecimal.ZERO : value;
	}

}
