package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The allocation rules (BLUEPRINT Group 6), always for a payment the caller has LOCKED:
 * <ol>
 *   <li>a target is a VALIDATED invoice of the same partner (sales for a customer, purchases for a supplier) or the
 *       partner's opening balance, else 400 INVALID_REFERENCE;</li>
 *   <li>a REFUND (OUT to a customer, IN from a supplier, prompt 24) targets a validated CREDIT NOTE of the partner or
 *       the ADVANCE of one of its payments ({@link RefundTargets}), never an invoice;</li>
 *   <li>each amount <= what remains (to pay / to refund) of the target, checked under a lock on the target row, else
 *       409 ALLOCATION_EXCEEDS_REMAINING;</li>
 *   <li>all the payment's allocations <= its FREE part (amount - its allocations - counting refunds of its advance),
 *       else 409 ALLOCATION_EXCEEDS_PAYMENT (the V10 trigger guarantees allocations <= amount);</li>
 *   <li>auto-allocate: the free part goes to the oldest due targets first; what is left is an advance (a refund must
 *       be fully allocated to be validated: REFUND_NOT_ALLOCATED, checked by {@link PaymentActions}).</li>
 * </ol>
 * A DRAFT's allocations are checked when the draft is saved and again at validation ({@link #recheck}); they only
 * count once the payment is validated.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class PaymentAllocator {

	private final PaymentTargets targets;

	private final RefundTargets refundTargets;

	private final PaymentAllocations allocations;

	PaymentAllocator(PaymentTargets targets, RefundTargets refundTargets, PaymentAllocations allocations) {
		this.targets = targets;
		this.refundTargets = refundTargets;
		this.allocations = allocations;
	}

	/**
	 * Adds allocations to the payment: the explicit {@code requests}, or (auto) its free part to the oldest due items.
	 *
	 * @param field name of the list in the request (error details: "allocations[2].invoiceId")
	 */
	void allocate(Payment p, List<PaymentDto.AllocationRequest> requests, boolean auto, String field) {
		if (auto && !requests.isEmpty()) {
			throw Errors.validation("autoAllocate", "sans liste d'affectations");
		}
		BigDecimal free = free(p);
		if (auto) {
			autoAllocate(p, free);
			return;
		}
		if (requests.isEmpty()) {
			return;
		}
		Set<Long> invoiceIds = new HashSet<>();
		Set<Long> creditNoteIds = new HashSet<>();
		Set<Long> paymentIds = new HashSet<>();
		Long openingId = null;
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < requests.size(); i++) {
			PaymentDto.AllocationRequest r = requests.get(i);
			if (r.targetCount() != 1) {
				throw Errors.validation(field + "[" + i + "]", p.isRefund() ? "un avoir OU un règlement (avance)"
						: "une facture OU le solde initial");
			}
			if (p.isRefund() != (r.creditNoteId() != null || r.refundedPaymentId() != null)) {
				throw Errors.validation(field + "[" + i + "]", p.isRefund()
						? "un remboursement s'affecte à un avoir ou à une avance (refundedPaymentId)"
						: "un avoir ou une avance ne s'affecte qu'à un remboursement");
			}
			if (!seen.add(key(r))) {
				throw Errors.validation(field + "[" + i + "]", "affectation en double");
			}
			if (r.invoiceId() != null) {
				invoiceIds.add(r.invoiceId());
			}
			else if (r.creditNoteId() != null) {
				creditNoteIds.add(r.creditNoteId());
			}
			else if (r.refundedPaymentId() != null) {
				paymentIds.add(r.refundedPaymentId());
			}
			else if (openingId == null) {
				openingId = r.openingBalanceId();
			}
		}
		Map<String, PaymentTargets.Target> locked = byKey(p.isRefund()
				? refundTargets.lock(p.isCustomer(), p.partnerId(), creditNoteIds, paymentIds)
				: targets.lock(p.isCustomer(), invoiceIds, openingId));
		BigDecimal requested = BigDecimal.ZERO;
		List<PaymentTargets.Target> resolved = new ArrayList<>();
		for (int i = 0; i < requests.size(); i++) {
			PaymentDto.AllocationRequest r = requests.get(i);
			PaymentTargets.Target t = locked.get(key(r));
			if (t == null || t.partnerId() != p.partnerId()) {
				throw Errors.invalidReference(field + "[" + i + "]." + r.targetField(), r.targetId());
			}
			requireWithinRemaining(t, r.amount());
			requested = requested.add(r.amount());
			resolved.add(t);
		}
		if (requested.compareTo(free) > 0) {
			throw exceedsPayment(p, requested, free);
		}
		for (int i = 0; i < requests.size(); i++) {
			PaymentTargets.Target t = resolved.get(i);
			allocations.add(p.getId(), t.column(), t.id(), requests.get(i).amount());
		}
	}

	/**
	 * At validation of a draft: every allocation still points to a valid target of the partner and still fits in what
	 * remains (the draft did not count until now: other payments may have paid the invoice / used the credit
	 * meanwhile).
	 */
	void recheck(Payment p) {
		List<PaymentAllocations.Row> rows = allocations.ofPayment(p.getId());
		if (rows.isEmpty()) {
			return;
		}
		Set<Long> invoiceIds = new HashSet<>();
		Set<Long> paymentIds = new HashSet<>();
		Long openingId = null;
		for (PaymentAllocations.Row row : rows) {
			if (row.openingBalanceId() != null) {
				openingId = row.openingBalanceId();
			}
			else if (row.refundedPaymentId() != null) {
				paymentIds.add(row.refundedPaymentId());
			}
			else {
				invoiceIds.add(documentId(p, row));            // an invoice, or a credit note for a refund
			}
		}
		Map<String, PaymentTargets.Target> locked = byKey(p.isRefund()
				? refundTargets.lock(p.isCustomer(), p.partnerId(), invoiceIds, paymentIds)
				: targets.lock(p.isCustomer(), invoiceIds, openingId));
		for (PaymentAllocations.Row row : rows) {
			PaymentTargets.Target t = locked.get(key(p, row));
			if (t == null || t.partnerId() != p.partnerId()) {
				throw new ApiException(HttpStatus.CONFLICT, "ALLOCATION_TARGET_INVALID",
						"Une affectation ne correspond plus à une facture validée de ce partenaire.",
						Map.of("allocationId", row.id()));
			}
			requireWithinRemaining(t, row.amount());
		}
	}

	/** The free part of a payment: amount - its allocations - counting refunds of its advance. */
	BigDecimal free(Payment p) {
		BigDecimal allocated = allocations.ofPayment(p.getId()).stream().map(PaymentAllocations.Row::amount)
			.reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal refunded = p.isRefund() ? BigDecimal.ZERO
				: allocations.refundsOfPayments(List.of(p.getId())).getOrDefault(p.getId(), BigDecimal.ZERO);
		return p.getAmount().subtract(allocated).subtract(refunded);
	}

	private void autoAllocate(Payment p, BigDecimal free) {
		if (free.signum() <= 0) {
			return;
		}
		List<PaymentTargets.Target> locked;
		if (p.isRefund()) {
			List<PaymentTargets.Target> open = refundTargets.open(p.isCustomer(), p.partnerId());
			Set<Long> notes = new HashSet<>();
			Set<Long> paymentIds = new HashSet<>();
			open.forEach(t -> (RefundTargets.ADVANCE.equals(t.type()) ? paymentIds : notes).add(t.id()));
			locked = new ArrayList<>(refundTargets.lock(p.isCustomer(), p.partnerId(), notes, paymentIds));
		}
		else {
			List<PaymentTargets.Target> open = targets.open(p.isCustomer(), p.partnerId());
			Set<Long> invoiceIds = new HashSet<>();
			Long openingId = null;
			for (PaymentTargets.Target t : open) {
				if (t.isOpening()) {
					openingId = t.id();
				}
				else {
					invoiceIds.add(t.id());
				}
			}
			locked = new ArrayList<>(targets.lock(p.isCustomer(), invoiceIds, openingId));
		}
		locked.sort(PaymentTargets.OLDEST_DUE_FIRST);
		BigDecimal left = free;
		for (PaymentTargets.Target t : locked) {
			if (left.signum() <= 0) {
				break;
			}
			BigDecimal remaining = t.remaining();
			if (t.partnerId() != p.partnerId() || remaining.signum() <= 0) {
				continue;
			}
			BigDecimal part = remaining.min(left);
			allocations.add(p.getId(), t.column(), t.id(), part);
			left = left.subtract(part);
		}
	}

	private static void requireWithinRemaining(PaymentTargets.Target t, BigDecimal amount) {
		BigDecimal remaining = t.remaining();
		if (amount.compareTo(remaining) > 0) {
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("targetType", t.type());
			details.put(switch (t.type()) {
				case PaymentTargets.OPENING_BALANCE -> "openingBalanceId";
				case RefundTargets.CREDIT_NOTE -> "creditNoteId";
				case RefundTargets.ADVANCE -> "refundedPaymentId";
				default -> "invoiceId";
			}, t.id());
			if (t.number() != null) {
				details.put("number", t.number());
			}
			details.put("remaining", remaining);
			details.put("requested", amount);
			throw new ApiException(HttpStatus.CONFLICT, "ALLOCATION_EXCEEDS_REMAINING",
					"Le montant affecté dépasse le reste" + (t.number() == null ? "." : " de " + t.number() + "."),
					details);
		}
	}

	static ApiException exceedsPayment(Payment p, BigDecimal requested, BigDecimal free) {
		return new ApiException(HttpStatus.CONFLICT, "ALLOCATION_EXCEEDS_PAYMENT",
				"Les affectations dépassent le montant du règlement.",
				Map.of("amount", p.getAmount(), "unallocated", free, "requested", requested));
	}

	/** The sales / purchase document id of a row: an invoice (normal payment) or a credit note (refund). */
	private static Long documentId(Payment p, PaymentAllocations.Row row) {
		return p.isCustomer() ? row.salesDocumentId() : row.purchaseDocumentId();
	}

	private static String key(PaymentDto.AllocationRequest r) {
		if (r.invoiceId() != null) {
			return PaymentTargets.INVOICE + ":" + r.invoiceId();
		}
		if (r.creditNoteId() != null) {
			return RefundTargets.CREDIT_NOTE + ":" + r.creditNoteId();
		}
		if (r.refundedPaymentId() != null) {
			return RefundTargets.ADVANCE + ":" + r.refundedPaymentId();
		}
		return PaymentTargets.OPENING_BALANCE + ":" + r.openingBalanceId();
	}

	private static String key(Payment p, PaymentAllocations.Row row) {
		if (row.openingBalanceId() != null) {
			return PaymentTargets.OPENING_BALANCE + ":" + row.openingBalanceId();
		}
		if (row.refundedPaymentId() != null) {
			return RefundTargets.ADVANCE + ":" + row.refundedPaymentId();
		}
		return (p.isRefund() ? RefundTargets.CREDIT_NOTE : PaymentTargets.INVOICE) + ":" + documentId(p, row);
	}

	private static Map<String, PaymentTargets.Target> byKey(List<PaymentTargets.Target> list) {
		Map<String, PaymentTargets.Target> out = new LinkedHashMap<>();
		list.forEach(t -> out.put(t.type() + ":" + t.id(), t));
		return out;
	}

}
