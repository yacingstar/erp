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
 *   <li>each amount <= what remains to pay of the target, checked under a lock on the target row (a second payment
 *       or a credit note of the same invoice waits), else 409 ALLOCATION_EXCEEDS_REMAINING;</li>
 *   <li>all the payment's allocations <= its amount, else 409 ALLOCATION_EXCEEDS_PAYMENT (also guaranteed by the V10
 *       trigger);</li>
 *   <li>auto-allocate: the free part of the payment goes to the oldest due targets first; what is left is an
 *       advance (unallocated).</li>
 * </ol>
 * A DRAFT's allocations are checked when the draft is saved and again at validation ({@link #recheck}); they only
 * count once the payment is validated.
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class PaymentAllocator {

	private final PaymentTargets targets;

	private final PaymentAllocations allocations;

	PaymentAllocator(PaymentTargets targets, PaymentAllocations allocations) {
		this.targets = targets;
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
		BigDecimal free = p.getAmount().subtract(allocatedTotal(p));
		if (auto) {
			autoAllocate(p, free);
			return;
		}
		if (requests.isEmpty()) {
			return;
		}
		Set<Long> invoiceIds = new HashSet<>();
		Long openingId = null;
		Set<String> seen = new HashSet<>();
		for (int i = 0; i < requests.size(); i++) {
			PaymentDto.AllocationRequest r = requests.get(i);
			if ((r.invoiceId() == null) == (r.openingBalanceId() == null)) {
				throw Errors.validation(field + "[" + i + "]", "une facture OU le solde initial");
			}
			if (!seen.add(key(r))) {
				throw Errors.validation(field + "[" + i + "]", "affectation en double");
			}
			if (r.invoiceId() != null) {
				invoiceIds.add(r.invoiceId());
			}
			else if (openingId == null) {
				openingId = r.openingBalanceId();
			}
		}
		Map<String, PaymentTargets.Target> locked = byKey(targets.lock(p.isIn(), invoiceIds, openingId));
		BigDecimal requested = BigDecimal.ZERO;
		List<PaymentTargets.Target> resolved = new ArrayList<>();
		for (int i = 0; i < requests.size(); i++) {
			PaymentDto.AllocationRequest r = requests.get(i);
			PaymentTargets.Target t = locked.get(key(r));
			if (t == null || t.partnerId() != p.partnerId()) {
				String sub = r.invoiceId() != null ? ".invoiceId" : ".openingBalanceId";
				throw Errors.invalidReference(field + "[" + i + "]" + sub,
						r.invoiceId() != null ? r.invoiceId() : r.openingBalanceId());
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
	 * remains to pay (the draft did not count until now: other payments may have paid the invoice meanwhile).
	 */
	void recheck(Payment p) {
		List<PaymentAllocations.Row> rows = allocations.ofPayment(p.getId());
		if (rows.isEmpty()) {
			return;
		}
		Set<Long> invoiceIds = new HashSet<>();
		Long openingId = null;
		for (PaymentAllocations.Row row : rows) {
			if (row.openingBalanceId() != null) {
				openingId = row.openingBalanceId();
			}
			else {
				invoiceIds.add(p.isIn() ? row.salesDocumentId() : row.purchaseDocumentId());
			}
		}
		Map<String, PaymentTargets.Target> locked = byKey(targets.lock(p.isIn(), invoiceIds, openingId));
		for (PaymentAllocations.Row row : rows) {
			String key = row.openingBalanceId() != null ? PaymentTargets.OPENING_BALANCE + ":" + row.openingBalanceId()
					: PaymentTargets.INVOICE + ":" + (p.isIn() ? row.salesDocumentId() : row.purchaseDocumentId());
			PaymentTargets.Target t = locked.get(key);
			if (t == null || t.partnerId() != p.partnerId()) {
				throw new ApiException(HttpStatus.CONFLICT, "ALLOCATION_TARGET_INVALID",
						"Une affectation ne correspond plus à une facture validée de ce partenaire.",
						Map.of("allocationId", row.id()));
			}
			requireWithinRemaining(t, row.amount());
		}
	}

	private void autoAllocate(Payment p, BigDecimal free) {
		if (free.signum() <= 0) {
			return;
		}
		List<PaymentTargets.Target> open = targets.open(p.isIn(), p.partnerId());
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
		List<PaymentTargets.Target> locked = new ArrayList<>(targets.lock(p.isIn(), invoiceIds, openingId));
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

	private BigDecimal allocatedTotal(Payment p) {
		return allocations.ofPayment(p.getId()).stream().map(PaymentAllocations.Row::amount)
			.reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	private static void requireWithinRemaining(PaymentTargets.Target t, BigDecimal amount) {
		BigDecimal remaining = t.remaining();
		if (amount.compareTo(remaining) > 0) {
			Map<String, Object> details = new LinkedHashMap<>();
			details.put("targetType", t.type());
			details.put(t.isOpening() ? "openingBalanceId" : "invoiceId", t.id());
			if (t.number() != null) {
				details.put("number", t.number());
			}
			details.put("remaining", remaining);
			details.put("requested", amount);
			throw new ApiException(HttpStatus.CONFLICT, "ALLOCATION_EXCEEDS_REMAINING",
					"Le montant affecté dépasse le reste à payer" + (t.number() == null ? "." : " de " + t.number() + "."),
					details);
		}
	}

	static ApiException exceedsPayment(Payment p, BigDecimal requested, BigDecimal free) {
		return new ApiException(HttpStatus.CONFLICT, "ALLOCATION_EXCEEDS_PAYMENT",
				"Les affectations dépassent le montant du règlement.",
				Map.of("amount", p.getAmount(), "unallocated", free, "requested", requested));
	}

	private static String key(PaymentDto.AllocationRequest r) {
		return r.invoiceId() != null ? PaymentTargets.INVOICE + ":" + r.invoiceId()
				: PaymentTargets.OPENING_BALANCE + ":" + r.openingBalanceId();
	}

	private static Map<String, PaymentTargets.Target> byKey(List<PaymentTargets.Target> list) {
		Map<String, PaymentTargets.Target> out = new LinkedHashMap<>();
		list.forEach(t -> out.put(t.type() + ":" + t.id(), t));
		return out;
	}

}
