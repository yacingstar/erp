package dz.erp.backend.payments.payment;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dz.erp.backend.payments.treasury.TreasuryAccount;
import dz.erp.backend.payments.treasury.TreasuryAccounts;
import dz.erp.backend.payments.treasury.TreasuryLedger;
import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Life of a cheque / traite after its payment is validated (BLUEPRINT Group 6). The debt went down at validation
 * already; these steps only move the money:
 * <pre>
 * received (IN):  IN_HAND --deposit--> DEPOSITED --clear--> CLEARED (PAYMENT_IN + amount on the bank account)
 * paid (OUT):     IN_HAND (given to the supplier) --clear--> CLEARED (PAYMENT_OUT - amount on our bank account)
 * any of them     --bounce (reason)--> BOUNCED: the payment stops counting (the debt comes back by computation);
 *                 if it was CLEARED, a reversal movement takes the money back out of (into) the bank account
 * </pre>
 * Each request is one transaction with the payment(s) locked; a deposit of several cheques is all or nothing.
 */
@Service
@Transactional
public class PaymentInstruments {

	private final PaymentRepository payments;

	private final PaymentReads reads;

	private final TreasuryAccounts accounts;

	private final TreasuryLedger ledger;

	private final AuditTrail audit;

	PaymentInstruments(PaymentRepository payments, PaymentReads reads, TreasuryAccounts accounts,
			TreasuryLedger ledger, AuditTrail audit) {
		this.audit = audit;
		this.payments = payments;
		this.reads = reads;
		this.accounts = accounts;
		this.ledger = ledger;
	}

	/** Cheques / traites received, IN_HAND → DEPOSITED on a BANK / CCP account (payments.receive). */
	public List<PaymentDto.Detail> deposit(PaymentDto.DepositRequest r) {
		TreasuryAccount bank = accounts.requireUsable(r.treasuryAccountId(), "treasuryAccountId");
		if (!bank.isBankLike()) {
			throw Errors.validation("treasuryAccountId", "doit être un compte BANK ou CCP");
		}
		List<Long> ids = r.paymentIds().stream().distinct().sorted().toList();
		List<Payment> locked = payments.findForUpdateByCompanyIdAndIdInOrderByIdAsc(CompanyScope.current().companyId(),
				ids);
		Set<Long> found = locked.stream().map(Payment::getId).collect(java.util.stream.Collectors.toSet());
		for (Long id : ids) {
			if (!found.contains(id)) {
				throw Errors.invalidReference("paymentIds", id);
			}
		}
		for (Payment p : locked) {
			if (!p.isIn() || !p.isInstrument() || !p.isValidated() || !Payment.IN_HAND.equals(p.getInstrumentStatus())) {
				throw invalidStatus(p, "IN_HAND (chèque / traite reçu, validé)");
			}
			p.deposit(bank.getId(), PaymentActions.currentUserId());
		}
		payments.flush();
		return locked.stream().map(reads::detail).toList();
	}

	/**
	 * The money really moved: received → DEPOSITED → CLEARED, PAYMENT_IN on the deposit account; paid → IN_HAND →
	 * CLEARED, PAYMENT_OUT on our account ({@code treasuryAccountId}, or the one set on the payment).
	 */
	public PaymentDto.Detail clear(long id, Long treasuryAccountId) {
		Payment p = lockInstrument(id);
		PaymentAccess.requireDirection(p.getDirection());
		TreasuryAccount account;
		if (p.isIn()) {
			if (!Payment.DEPOSITED.equals(p.getInstrumentStatus())) {
				throw invalidStatus(p, "DEPOSITED");
			}
			account = accounts.requireUsable(p.getTreasuryAccountId(), "treasuryAccountId");
		}
		else {
			if (!Payment.IN_HAND.equals(p.getInstrumentStatus())) {
				throw invalidStatus(p, "IN_HAND");
			}
			Long accountId = treasuryAccountId != null ? treasuryAccountId : p.getTreasuryAccountId();
			if (accountId == null) {
				throw Errors.validation("treasuryAccountId", "obligatoire : le compte débité");
			}
			account = accounts.requireUsable(accountId, "treasuryAccountId");
			if (!account.isBankLike()) {
				throw Errors.validation("treasuryAccountId", "doit être un compte BANK ou CCP");
			}
		}
		ledger.post(account, p.isIn() ? TreasuryLedger.PAYMENT_IN : TreasuryLedger.PAYMENT_OUT,
				p.isIn() ? p.getAmount() : p.getAmount().negate(), p.getId(),
				"Encaissement " + p.getMethod().toLowerCase(java.util.Locale.ROOT) + " " + p.getInstrumentNumber()
						+ " · " + p.getNumber(),
				null);
		p.clear(account.getId(), PaymentActions.currentUserId());
		payments.flush();
		return reads.detail(p);
	}

	/**
	 * Impayé / rejet (payments.cancel): BOUNCED with the reason; the payment stops counting. A CLEARED one gets a
	 * reversal movement on the bank account.
	 */
	public PaymentDto.Detail bounce(long id, String reason) {
		Payment p = lockInstrument(id);
		if (Payment.BOUNCED.equals(p.getInstrumentStatus())) {
			throw invalidStatus(p, "IN_HAND, DEPOSITED ou CLEARED");
		}
		if (Payment.CLEARED.equals(p.getInstrumentStatus())) {
			ledger.reversePayment(p.getId(), "Impayé " + p.getInstrumentNumber() + " · " + p.getNumber(),
					accounts::byId);
		}
		String before = p.getInstrumentStatus();
		p.bounce(reason);
		payments.flush();
		audit.record("payment", p.getId(), "PAYMENT_BOUNCE", AuditTrail.values("instrumentStatus", before),
				AuditTrail.values("number", p.getNumber(), "direction", p.getDirection(), "method", p.getMethod(),
						"instrumentNumber", p.getInstrumentNumber(), "amount", p.getAmount(), "instrumentStatus",
						p.getInstrumentStatus(), "bounceReason", reason));
		return reads.detail(p);
	}

	private Payment lockInstrument(long id) {
		Payment p = payments.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		if (!p.isInstrument()) {
			throw Errors.conflict("NOT_AN_INSTRUMENT", "Ce règlement n'est ni un chèque ni une traite.",
					Map.of("method", p.getMethod()));
		}
		if (!p.isValidated()) {
			throw Errors.notValidated(p.getStatus());
		}
		return p;
	}

	private static ApiException invalidStatus(Payment p, String expected) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("paymentId", p.getId());
		details.put("status", p.getStatus());
		details.put("instrumentStatus", String.valueOf(p.getInstrumentStatus()));
		details.put("expected", expected);
		return new ApiException(HttpStatus.CONFLICT, "INVALID_INSTRUMENT_STATUS",
				"Ce chèque / cette traite n'est pas à la bonne étape pour cette action.", details);
	}

}
