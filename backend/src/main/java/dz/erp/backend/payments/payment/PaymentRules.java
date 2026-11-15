package dz.erp.backend.payments.payment;

import java.util.LinkedHashMap;
import java.util.Map;

import dz.erp.backend.payments.treasury.TreasuryAccount;
import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;

/**
 * The rules of the V8 payment table, checked by the application to answer clean errors (the database CHECKs are the
 * last guard):
 * <pre>
 * CASH              account = a cash box (CASH), required to validate; the movement goes into its open session
 * TRANSFER / CARD   account = BANK or CCP, required to validate; the movement is written at validation
 * CHEQUE / TRAITE   number + bank required to validate (TRAITE: due date too); status IN_HAND; no movement until
 *                   CLEARED. Received (IN): no account before the deposit. Paid (OUT): optional BANK / CCP account
 * </pre>
 */
final class PaymentRules {

	private PaymentRules() {
	}

	/** The account fits the method (see the class comment); {@code field} = the request field. */
	static void checkAccount(String direction, String method, TreasuryAccount account, String field) {
		switch (method) {
			case Payment.CASH -> {
				if (!account.isCash()) {
					throw Errors.validation(field, "doit être une caisse (CASH) pour un paiement en espèces");
				}
			}
			case Payment.TRANSFER, Payment.CARD -> {
				if (!account.isBankLike()) {
					throw Errors.validation(field, "doit être un compte BANK ou CCP");
				}
			}
			default -> {                                   // CHEQUE, TRAITE
				if (Payment.IN.equals(direction)) {
					throw Errors.validation(field, "le compte d'un chèque / d'une traite reçu est choisi au dépôt");
				}
				if (!account.isBankLike()) {
					throw Errors.validation(field, "doit être un compte BANK ou CCP");
				}
			}
		}
		if (!"DZD".equals(account.getCurrency())) {
			throw new ApiException(HttpStatus.CONFLICT, "CURRENCY_MISMATCH",
					"Le compte n'est pas dans la devise du règlement.", Map.of("accountCurrency", account.getCurrency()));
		}
	}

	/** At validation: what the method needs (V8 CHECKs + BLUEPRINT instrument rules). */
	static void requireComplete(Payment p) {
		Map<String, Object> missing = new LinkedHashMap<>();
		if (p.movesMoneyAtValidation() && p.getTreasuryAccountId() == null) {
			missing.put("treasuryAccountId", "obligatoire pour valider");
		}
		if (p.isInstrument()) {
			if (p.getInstrumentNumber() == null) {
				missing.put("instrumentNumber", "obligatoire pour un chèque / une traite");
			}
			if (p.getInstrumentBank() == null) {
				missing.put("instrumentBank", "obligatoire pour un chèque / une traite");
			}
			if (Payment.TRAITE.equals(p.getMethod()) && p.getInstrumentDueDate() == null) {
				missing.put("instrumentDueDate", "obligatoire pour une traite");
			}
		}
		if (!missing.isEmpty()) {
			throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "Données invalides.",
					Map.of("fields", missing));
		}
	}

}
