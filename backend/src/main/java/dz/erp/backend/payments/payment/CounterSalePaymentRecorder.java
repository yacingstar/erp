package dz.erp.backend.payments.payment;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import dz.erp.backend.payments.treasury.TreasuryAccount;
import dz.erp.backend.payments.treasury.TreasuryAccounts;
import dz.erp.backend.payments.treasury.TreasuryLedger;
import dz.erp.backend.sales.CounterSalePayments;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The payment of a counter sale (implements the sales module's {@link CounterSalePayments}), in the counter-sale
 * transaction ({@code MANDATORY}): a payment IN of the invoice TTC, allocated to the invoice, validated at once
 * (number RC-...), with its treasury movement:
 * <ul>
 *   <li>CASH: the depot's cash box that has an OPEN session (the one opened by the current user first, if several);
 *       none → 409 NO_OPEN_CASH_SESSION and the whole sale is rolled back;</li>
 *   <li>CARD / TRANSFER: the account given in the request, else the company's only active BANK / CCP account (else
 *       400 VALIDATION_ERROR on treasuryAccountId);</li>
 *   <li>CHEQUE: number and bank required (VALIDATION_ERROR otherwise); IN_HAND, no movement until it is cleared.</li>
 * </ul>
 */
@Component
@Transactional(propagation = Propagation.MANDATORY)
class CounterSalePaymentRecorder implements CounterSalePayments {

	private final PaymentDrafts drafts;

	private final PaymentActions actions;

	private final TreasuryAccounts accounts;

	private final JdbcClient jdbc;

	CounterSalePaymentRecorder(PaymentDrafts drafts, PaymentActions actions, TreasuryAccounts accounts,
			JdbcClient jdbc) {
		this.drafts = drafts;
		this.actions = actions;
		this.accounts = accounts;
		this.jdbc = jdbc;
	}

	@Override
	public Recorded record(long invoiceId, long customerId, long depotId, LocalDate date, BigDecimal amount,
			Paid paid) {
		Long accountId = switch (paid.method()) {
			case Payment.CASH -> cashBox(depotId).getId();
			case Payment.CARD, Payment.TRANSFER -> bankAccount(paid.treasuryAccountId()).getId();
			case Payment.CHEQUE -> null;
			default -> throw Errors.validation("paymentMethod", "CASH, CHEQUE, TRANSFER, CARD ou TERM");
		};
		PaymentDto.Request request = new PaymentDto.Request(Payment.IN, customerId, null, date, paid.method(), amount,
				accountId, paid.instrumentNumber(), paid.instrumentBank(), paid.instrumentDueDate(),
				paid.drawerName(), "Vente comptoir",
				List.of(PaymentDto.AllocationRequest.of(invoiceId, null, amount)), false, null);
		Payment payment = drafts.createDraft(request, false);
		actions.validateLocked(payment);
		return new Recorded(payment.getId(), payment.getNumber());
	}

	/** The depot's cash box with an open session (locked FOR SHARE by the ledger when the movement is written). */
	private TreasuryAccount cashBox(long depotId) {
		List<TreasuryAccount> boxes = accounts.depotCashBoxes(depotId);
		if (boxes.isEmpty()) {
			throw new ApiException(HttpStatus.CONFLICT, "NO_OPEN_CASH_SESSION",
					"Ce dépôt n'a pas de caisse : créez-la puis ouvrez une session.", Map.of("depotId", depotId));
		}
		List<Long> ids = boxes.stream().map(TreasuryAccount::getId).toList();
		Long chosen = jdbc.sql("""
				SELECT treasury_account_id FROM cash_session
				 WHERE company_id = :company AND treasury_account_id IN (:ids) AND status = 'OPEN'
				 ORDER BY (opened_by = :user) DESC NULLS LAST, treasury_account_id
				 LIMIT 1""")
			.param("company", CompanyScope.current().companyId())
			.param("ids", ids)
			.param("user", PaymentActions.currentUserId())
			.query(Long.class)
			.optional()
			.orElseThrow(() -> TreasuryLedger.noOpenSession(boxes.getFirst()));
		return boxes.stream().filter(b -> b.getId().equals(chosen)).findFirst().orElseThrow();
	}

	private TreasuryAccount bankAccount(Long requested) {
		if (requested != null) {
			TreasuryAccount account = accounts.requireUsable(requested, "treasuryAccountId");
			if (!account.isBankLike()) {
				throw Errors.validation("treasuryAccountId", "doit être un compte BANK ou CCP");
			}
			return account;
		}
		List<TreasuryAccount> banks = accounts.activeBankAccounts();
		if (banks.size() != 1) {
			throw Errors.validation("treasuryAccountId", banks.isEmpty() ? "aucun compte BANK / CCP actif"
					: "obligatoire : plusieurs comptes BANK / CCP actifs");
		}
		return banks.getFirst();
	}

}
