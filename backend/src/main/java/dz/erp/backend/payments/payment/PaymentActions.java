package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.platform.DocumentNumbering;
import dz.erp.backend.platform.DocumentType;
import dz.erp.backend.payments.treasury.TreasuryAccount;
import dz.erp.backend.payments.treasury.TreasuryAccounts;
import dz.erp.backend.payments.treasury.TreasuryLedger;
import dz.erp.backend.shared.logging.BusinessLog;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validation, cancellation and (un)allocation of payments. Each public method is ONE transaction, with the payment
 * row locked (FOR UPDATE): number, allocations, treasury movement and status are committed together, or (at the
 * first error) nothing at all — not even the number (gapless numbering).
 * <p>
 * Validation order: still a draft → partner → method complete (account, cheque fields) → account usable and fitting →
 * allocations still within what remains to pay (targets locked) → number RC- (IN) / DC- (OUT) → treasury movement
 * for CASH / TRANSFER / CARD (a cash box: in its open session, else NO_OPEN_CASH_SESSION) → partner snapshot (V17:
 * name, address, fiscal ids, printed on the receipt) → VALIDATED.
 */
@Service
@Transactional
public class PaymentActions {

	private final PaymentRepository payments;

	private final PaymentAllocations allocations;

	private final PaymentAllocator allocator;

	private final PaymentReads reads;

	private final TreasuryAccounts accounts;

	private final TreasuryLedger ledger;

	private final DocumentNumbering numbering;

	private final AuditTrail audit;

	PaymentActions(PaymentRepository payments, PaymentAllocations allocations, PaymentAllocator allocator,
			PaymentReads reads, TreasuryAccounts accounts, TreasuryLedger ledger, DocumentNumbering numbering, AuditTrail audit) {
		this.audit = audit;
		this.payments = payments;
		this.allocations = allocations;
		this.allocator = allocator;
		this.reads = reads;
		this.accounts = accounts;
		this.ledger = ledger;
		this.numbering = numbering;
	}

	public PaymentDto.Detail validate(long id) {
		Payment p = lock(id);
		PaymentAccess.requireDirection(p.getDirection());
		validateLocked(p);
		return reads.detail(p);
	}

	/** Validates a draft the caller has locked (or just created: the counter sale), in the caller's transaction. */
	void validateLocked(Payment p) {
		if (!p.isDraft()) {
			throw Errors.notDraft(p.getStatus());
		}
		PaymentDto.Partner partner = reads.partner(p);
		PaymentRules.requireComplete(p);
		TreasuryAccount account = null;
		if (p.getTreasuryAccountId() != null) {
			account = accounts.requireUsable(p.getTreasuryAccountId(), "treasuryAccountId");
			PaymentRules.checkAccount(p.getDirection(), p.getMethod(), account, "treasuryAccountId");
		}
		allocator.recheck(p);
		if (p.isRefund() && allocator.free(p).signum() != 0) {
			// a refund pays back something precise: its whole amount goes to credit notes / advances (prompt 24)
			throw Errors.conflict("REFUND_NOT_ALLOCATED",
					"Un remboursement doit être entièrement affecté à des avoirs ou à des avances.",
					Map.of("amount", p.getAmount(), "unallocated", allocator.free(p)));
		}
		DocumentType type = p.isIn() ? DocumentType.PAYMENT_IN : DocumentType.PAYMENT_OUT;
		String number = numbering.nextNumber(type, account == null ? null : account.getDepotId(), p.getPaymentDate());
		if (p.movesMoneyAtValidation()) {
			BigDecimal signed = p.isIn() ? p.getAmount() : p.getAmount().negate();
			ledger.post(account, p.isIn() ? TreasuryLedger.PAYMENT_IN : TreasuryLedger.PAYMENT_OUT, signed, p.getId(),
					number + " · " + partner.name(), null);
		}
		p.snapshot(reads.snapshot(p));
		p.validate(number, currentUserId());
		payments.flush();
		BusinessLog.log("payment_validated", "id", p.getId(), "number", number, "direction", p.getDirection());
	}

	/**
	 * Cancels a VALIDATED payment (reason required, payments.cancel): the money that had moved goes back by a reversal
	 * movement (a cash box: in its open session now), its allocations stop counting (the invoices are owed again). A
	 * bounced cheque / traite already counts for nothing: NOT_CANCELLABLE.
	 */
	public PaymentDto.Detail cancel(long id, String reason) {
		Payment p = lock(id);
		if (!p.isValidated()) {
			throw Errors.notValidated(p.getStatus());
		}
		if (Payment.BOUNCED.equals(p.getInstrumentStatus())) {
			throw Errors.conflict("NOT_CANCELLABLE", "Ce chèque / cette traite est déjà impayé(e) : il ne compte plus.",
					Map.of("instrumentStatus", p.getInstrumentStatus()));
		}
		if (!p.isRefund() && allocations.hasCountingRefunds(p.getId())) {
			throw Errors.conflict("PAYMENT_HAS_REFUNDS",
					"Une partie de ce règlement a été remboursée : annulez d'abord le remboursement.",
					Map.of("paymentId", p.getId()));
		}
		ledger.reversePayment(p.getId(), "Annulation " + p.getNumber(), accounts::byId);
		p.cancel(reason, currentUserId());
		payments.flush();
		audit.record("payment", p.getId(), "PAYMENT_CANCEL", AuditTrail.values("status", Payment.VALIDATED),
				AuditTrail.values("number", p.getNumber(), "direction", p.getDirection(), "method", p.getMethod(),
						"amount", p.getAmount(), "customerId", p.getCustomerId(), "supplierId", p.getSupplierId(),
						"status", p.getStatus(), "cancelReason", reason));
		BusinessLog.log("payment_cancelled", "id", p.getId(), "number", p.getNumber(), "direction", p.getDirection());
		return reads.detail(p);
	}

	/** More allocations for a VALIDATED, counting payment (its advance), explicit or "oldest due first". */
	public PaymentDto.Detail allocate(long id, PaymentDto.AllocateRequest r) {
		Payment p = lockCounting(id);
		requireNotRefund(p);
		allocator.allocate(p, r.allocations(), Boolean.TRUE.equals(r.autoAllocate()), "allocations");
		return reads.detail(p);
	}

	/** Removes allocations of a VALIDATED, counting payment: that part becomes an advance again. */
	public PaymentDto.Detail unallocate(long id, PaymentDto.UnallocateRequest r) {
		Payment p = lockCounting(id);
		requireNotRefund(p);
		Set<Long> own = allocations.ofPayment(p.getId()).stream().map(PaymentAllocations.Row::id)
			.collect(Collectors.toSet());
		List<Long> ids = r.allocationIds().stream().distinct().toList();
		for (Long allocationId : ids) {
			if (!own.contains(allocationId)) {
				throw Errors.invalidReference("allocationIds", allocationId);
			}
		}
		allocations.delete(p.getId(), ids);
		return reads.detail(p);
	}

	private Payment lockCounting(long id) {
		Payment p = lock(id);
		PaymentAccess.requireDirection(p.getDirection());
		if (!p.counts()) {
			throw new ApiException(HttpStatus.CONFLICT, "PAYMENT_NOT_COUNTING",
					"Seul un règlement validé (ni annulé, ni impayé) peut être affecté.",
					Map.of("status", p.getStatus(), "instrumentStatus", String.valueOf(p.getInstrumentStatus())));
		}
		return p;
	}

	Payment lock(long id) {
		return payments.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
	}

	static Long currentUserId() {
		return CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
	}


	/** A validated refund is fully allocated (REFUND_NOT_ALLOCATED): its allocations are fixed. */
	private static void requireNotRefund(Payment p) {
		if (p.isRefund()) {
			throw Errors.conflict("REFUND_ALLOCATIONS_FIXED",
					"Les affectations d'un remboursement validé ne changent plus : annulez-le si besoin.",
					Map.of("paymentId", p.getId()));
		}
	}

}
