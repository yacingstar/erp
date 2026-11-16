package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The payment_allocation rows (JdbcClient, inside the caller's transaction) and the sums every rule uses.
 * <p>
 * "Counting" payment (BLUEPRINT Group 6): {@code status = 'VALIDATED' AND instrument_status IS DISTINCT FROM
 * 'BOUNCED'}. A cancelled payment is not VALIDATED any more, a bounced cheque / traite stops counting: their allocation
 * rows stay (history) but no sum below includes them, so the invoice / opening balance is owed again by computation.
 * <p>
 * The database guarantees that the allocations of a payment never exceed its amount (V10 trigger,
 * {@code ALLOCATION_EXCEEDS_PAYMENT}); the services check it first to answer a clean error, and the trigger's error
 * is turned into the same 409 here if it ever fires (two requests at the same moment).
 */
@Component
@Transactional
public class PaymentAllocations {

	/** The SQL condition of a counting payment, on alias {@code p}. */
	public static final String COUNTING = "p.status = 'VALIDATED' AND p.instrument_status IS DISTINCT FROM 'BOUNCED'";

	/**
	 * One allocation row. Target: exactly one of salesDocumentId, purchaseDocumentId, openingBalanceId,
	 * refundedPaymentId (V22). A refund points to a CREDIT_NOTE (sales / purchase document id) or to the payment whose
	 * advance it pays back.
	 */
	public record Row(long id, long paymentId, Long salesDocumentId, Long purchaseDocumentId, Long openingBalanceId,
			Long refundedPaymentId, BigDecimal amount) {
	}

	private final JdbcClient jdbc;

	PaymentAllocations(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public List<Row> ofPayment(long paymentId) {
		return jdbc.sql("""
				SELECT id, payment_id, sales_document_id, purchase_document_id, opening_balance_id, refunded_payment_id,
				       amount
				  FROM payment_allocation WHERE company_id = ? AND payment_id = ? ORDER BY id""")
			.params(CompanyScope.current().companyId(), paymentId)
			.query((rs, i) -> new Row(rs.getLong("id"), rs.getLong("payment_id"),
					rs.getObject("sales_document_id", Long.class), rs.getObject("purchase_document_id", Long.class),
					rs.getObject("opening_balance_id", Long.class), rs.getObject("refunded_payment_id", Long.class),
					rs.getBigDecimal("amount")))
			.list();
	}

	/** Sales invoice id → allocations of counting payments IN. */
	@Transactional(readOnly = true)
	public Map<Long, BigDecimal> paidSalesInvoices(Collection<Long> ids) {
		return sums("sales_document_id", ids);
	}

	/** Supplier invoice id → allocations of counting payments OUT. */
	@Transactional(readOnly = true)
	public Map<Long, BigDecimal> paidPurchaseInvoices(Collection<Long> ids) {
		return sums("purchase_document_id", ids);
	}

	/** Sales CREDIT NOTE id → refunds (counting payments OUT to the customer) allocated to it. */
	@Transactional(readOnly = true)
	public Map<Long, BigDecimal> refundedSalesCreditNotes(Collection<Long> ids) {
		return sums("sales_document_id", ids);
	}

	/** Supplier CREDIT NOTE id → refunds (counting payments IN from the supplier) allocated to it. */
	@Transactional(readOnly = true)
	public Map<Long, BigDecimal> refundedPurchaseCreditNotes(Collection<Long> ids) {
		return sums("purchase_document_id", ids);
	}

	/** Payment id → counting refunds that pay back (part of) its advance. */
	@Transactional(readOnly = true)
	public Map<Long, BigDecimal> refundsOfPayments(Collection<Long> ids) {
		return sums("refunded_payment_id", ids);
	}

	/** True when a counting refund points to this payment (it can't be cancelled: cancel the refund first). */
	@Transactional(readOnly = true)
	public boolean hasCountingRefunds(long paymentId) {
		return !refundsOfPayments(List.of(paymentId)).isEmpty();
	}

	/** Opening balance id → allocations of counting payments. */
	@Transactional(readOnly = true)
	public Map<Long, BigDecimal> paidOpeningBalances(Collection<Long> ids) {
		return sums("opening_balance_id", ids);
	}

	/** Any allocation row (even of a cancelled / bounced payment) points to this opening balance. */
	@Transactional(readOnly = true)
	public boolean openingBalanceReferenced(long openingBalanceId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM payment_allocation WHERE company_id = ? AND opening_balance_id = ?)")
			.params(CompanyScope.current().companyId(), openingBalanceId)
			.query(Boolean.class)
			.single();
	}

	/**
	 * Adds {@code amount} to the payment's allocation on this target (a new row, or the existing row increased: one
	 * row per payment + target, unique index).
	 */
	void add(long paymentId, String column, long targetId, BigDecimal amount) {
		CompanyScope scope = CompanyScope.current();
		Long userId = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		try {
			int updated = jdbc.sql("""
					UPDATE payment_allocation SET amount = amount + ?, updated_at = now(), updated_by = ?
					 WHERE company_id = ? AND payment_id = ? AND %s = ?""".formatted(column))
				.params(amount, userId, scope.companyId(), paymentId, targetId)
				.update();
			if (updated == 0) {
				jdbc.sql("""
						INSERT INTO payment_allocation (tenant_id, company_id, payment_id, %s, amount, created_by, updated_by)
						VALUES (?, ?, ?, ?, ?, ?, ?)""".formatted(column))
					.params(scope.tenantId().value(), scope.companyId(), paymentId, targetId, amount, userId, userId)
					.update();
			}
		}
		catch (DataAccessException ex) {
			throw translate(ex);
		}
	}

	/** Deletes these allocation rows of the payment; returns how many were deleted. */
	int delete(long paymentId, Collection<Long> allocationIds) {
		if (allocationIds.isEmpty()) {
			return 0;
		}
		return jdbc.sql("DELETE FROM payment_allocation WHERE company_id = :company AND payment_id = :payment AND id IN (:ids)")
			.param("company", CompanyScope.current().companyId())
			.param("payment", paymentId)
			.param("ids", List.copyOf(allocationIds))
			.update();
	}

	void deleteAll(long paymentId) {
		jdbc.sql("DELETE FROM payment_allocation WHERE company_id = ? AND payment_id = ?")
			.params(CompanyScope.current().companyId(), paymentId)
			.update();
	}

	private Map<Long, BigDecimal> sums(String column, Collection<Long> ids) {
		Map<Long, BigDecimal> out = new HashMap<>();
		if (ids.isEmpty()) {
			return out;
		}
		jdbc.sql("""
				SELECT a.%s AS target, SUM(a.amount) AS paid
				  FROM payment_allocation a
				  JOIN payment p ON p.company_id = a.company_id AND p.id = a.payment_id
				 WHERE a.company_id = :company AND a.%s IN (:ids) AND %s
				 GROUP BY a.%s""".formatted(column, column, COUNTING, column))
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(ids))
			.query((rs, i) -> out.put(rs.getLong("target"), rs.getBigDecimal("paid")))
			.list();
		return out;
	}

	/** The V10 trigger refused (allocations above the payment amount): same 409 as the service check. */
	static RuntimeException translate(DataAccessException ex) {
		String message = String.valueOf(ex.getMostSpecificCause().getMessage());
		if (message.contains("ALLOCATION_EXCEEDS_PAYMENT")) {
			return new ApiException(HttpStatus.CONFLICT, "ALLOCATION_EXCEEDS_PAYMENT",
					"Les affectations dépassent le montant du règlement.", Map.of());
		}
		return ex;
	}

}
