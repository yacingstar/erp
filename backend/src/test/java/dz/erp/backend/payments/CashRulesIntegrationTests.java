package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.PdfDoc;
import dz.erp.backend.platform.access.SystemRole;

/**
 * Prompt 21, PART 1: a cash box holds real cash (its balance = the cash counted), never goes below 0, typed
 * movements and transfers can be cancelled while their session is open, a counter sale paid at once is not
 * credit-checked, and a payment keeps a snapshot of its partner. Product A: 100.00 HT, TVA 19 % → 119.00 a piece
 * (no stamp duty bracket in these shops).
 */
class CashRulesIntegrationTests extends PaymentsTestBase {

	private static final String SESSIONS = "/api/treasury/cash-sessions";

	private static final String MOVEMENTS = "/api/treasury/movements";

	@Test
	void cashAdjustmentsKeepTheBalanceEqualToTheCountedCash() {
		Shop s = shop("Cash Ecarts");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "100");
		stockIn(s, a, "100", "60");
		long caisse = cashBox(s);
		assertThat(dec(owner.get("/api/treasury/cash-accounts").at("/0/balance"))).as("proposed opening")
			.isEqualByComparingTo("0");

		// open with 1000 typed while the box balance is 0 → "Écart de caisse (ouverture)" +1000, balance = 1000
		JsonNode opened = owner.post(SESSIONS, body("accountId", caisse, "openingAmount", 1000)).body();
		long session = opened.at("/id").asLong();
		assertThat(dec(opened.at("/openingAmount"))).isEqualByComparingTo("1000");
		assertThat(dec(opened.at("/openingAdjustment"))).isEqualByComparingTo("1000.00");
		assertThat(dec(opened.at("/expectedAmount"))).as("the adjustment is not counted twice")
			.isEqualByComparingTo("1000.00");
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("1000.00");

		// a counter sale 119.00 in cash, an expense 50.00 → expected 1069.00
		assertThat(owner.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "1"))))
			.status()).isEqualTo(201);
		owner.post(MOVEMENTS, body("accountId", caisse, "kind", "EXPENSE", "amount", 50, "label", "Carburant"));
		JsonNode report = owner.get(SESSIONS + "/" + session).body();
		assertThat(dec(report.at("/session/expectedAmount"))).isEqualByComparingTo("1069.00");
		assertThat(dec(report.at("/movementsTotal"))).as("without the adjustment").isEqualByComparingTo("69.00");
		List<String> kinds = new java.util.ArrayList<>();
		report.at("/byKind").forEach(k -> kinds.add(k.at("/kind").asString()));
		assertThat(kinds).containsExactly("EXPENSE", "PAYMENT_IN");
		JsonNode first = report.at("/movements/0");
		assertThat(first.at("/adjustment").asString()).isEqualTo("OPENING");
		assertThat(first.at("/kind").asString()).isEqualTo("OTHER_IN");
		assertThat(first.at("/label").asString()).isEqualTo("Écart de caisse (ouverture)");

		// close counted 1060.00 → difference -9.00, "Écart de caisse (clôture)" -9.00: balance = counted
		JsonNode closed = owner.post(SESSIONS + "/" + session + "/close", body("countedAmount", 1060)).body();
		assertThat(dec(closed.at("/expectedAmount"))).isEqualByComparingTo("1069.00");
		assertThat(dec(closed.at("/difference"))).isEqualByComparingTo("-9.00");
		assertThat(dec(closed.at("/closingAdjustment"))).isEqualByComparingTo("-9.00");
		assertThat(accountBalance(owner, caisse)).as("balance = counted cash").isEqualByComparingTo("1060.00");
		JsonNode history = owner.get("/api/treasury/accounts/" + caisse + "/movements").body();
		assertThat(history.at("/items/0/kind").asString()).isEqualTo("OTHER_OUT");
		assertThat(history.at("/items/0/adjustment").asString()).isEqualTo("CLOSING");
		assertThat(history.at("/items/0/label").asString()).isEqualTo("Écart de caisse (clôture)");

		// the next opening proposes 1060.00; no amount = the balance: no adjustment
		assertThat(dec(owner.get("/api/treasury/cash-accounts").at("/0/balance"))).isEqualByComparingTo("1060.00");
		JsonNode second = owner.post(SESSIONS, body("accountId", caisse)).body();
		assertThat(dec(second.at("/openingAmount"))).isEqualByComparingTo("1060.00");
		assertThat(second.at("/openingAdjustment").isMissingNode()).isTrue();
		// close without difference: no closing adjustment
		JsonNode closed2 = owner.post(SESSIONS + "/" + second.at("/id").asLong() + "/close",
				body("countedAmount", 1060)).body();
		assertThat(dec(closed2.at("/difference"))).isEqualByComparingTo("0");
		assertThat(closed2.at("/closingAdjustment").isMissingNode()).isTrue();

		// fewer coins found at the next opening: OTHER_OUT -60.00, balance 1000
		JsonNode third = owner.post(SESSIONS, body("accountId", caisse, "openingAmount", 1000)).body();
		assertThat(dec(third.at("/openingAdjustment"))).isEqualByComparingTo("-60.00");
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("1000.00");
		// an adjustment can't be cancelled
		long adjustment = owner.get("/api/treasury/accounts/" + caisse + "/movements").at("/items/0/id").asLong();
		assertThat(owner.post(MOVEMENTS + "/" + adjustment + "/cancel", body("reason", "x")).code())
			.isEqualTo("NOT_CANCELLABLE");
		// closed at 0 → the box is empty and can be archived once the session is closed
		owner.post(SESSIONS + "/" + third.at("/id").asLong() + "/close", body("countedAmount", 0));
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("0");
		assertThat(owner.post("/api/treasury/accounts/" + caisse + "/archive").at("/active").asBoolean()).isFalse();
	}

	@Test
	void aCashBoxNeverGoesBelowZero() {
		Shop s = shop("Cash Insuffisant");
		Api owner = s.owner();
		long caisse = cashBox(s);
		long bank = bankAccount(s, "BNA");
		long c1 = customer(s, "C1");
		owner.post(SESSIONS, body("accountId", caisse, "openingAmount", 100));

		Res expense = owner.post(MOVEMENTS, body("accountId", caisse, "kind", "EXPENSE", "amount", 150, "label", "Loyer"));
		assertThat(expense.status()).isEqualTo(409);
		assertThat(expense.code()).isEqualTo("INSUFFICIENT_CASH");
		assertThat(dec(expense.at("/details/balance"))).isEqualByComparingTo("100.00");
		assertThat(dec(expense.at("/details/requested"))).isEqualByComparingTo("150");
		assertThat(owner.post(MOVEMENTS, body("accountId", caisse, "kind", "OTHER_OUT", "amount", 101, "label", "x"))
			.code()).isEqualTo("INSUFFICIENT_CASH");
		assertThat(owner.post("/api/treasury/transfers", body("fromAccountId", caisse, "toAccountId", bank, "amount",
				100.01)).code()).as("transfer out").isEqualTo("INSUFFICIENT_CASH");
		assertThat(accountBalance(owner, bank)).as("no leg written").isEqualByComparingTo("0");
		long out = owner.post(PAYMENTS, paymentOut(s.supplierId(), "CASH", "120", "treasuryAccountId", caisse)).id();
		Res paid = owner.post(PAYMENTS + "/" + out + "/validate");
		assertThat(paid.code()).as("payment OUT").isEqualTo("INSUFFICIENT_CASH");
		assertThat(owner.get(PAYMENTS + "/" + out).at("/status").asString()).as("still a draft, no number")
			.isEqualTo("DRAFT");
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("100.00");

		// exactly the balance is allowed: the box is at 0, not below
		assertThat(owner.post(MOVEMENTS, body("accountId", caisse, "kind", "EXPENSE", "amount", 100, "label", "Loyer"))
			.status()).isEqualTo(201);
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("0");
		// giving back money received is an outflow too: a cash receipt cancelled with an empty box is refused
		long received = validatedPayment(owner, paymentIn(c1, "CASH", "30", "treasuryAccountId", caisse)).at("/id")
			.asLong();
		owner.post("/api/treasury/transfers", body("fromAccountId", caisse, "toAccountId", bank, "amount", 30));
		assertThat(owner.post(PAYMENTS + "/" + received + "/cancel", body("reason", "Erreur")).code())
			.isEqualTo("INSUFFICIENT_CASH");
		// a bank account is not checked (an overdraft is the bank's business)
		assertThat(owner.post(MOVEMENTS, body("accountId", bank, "kind", "EXPENSE", "amount", 500, "label", "Agios"))
			.status()).isEqualTo(201);
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("-470.00");
	}

	@Test
	void cancelAnExpenseAMovementOrATransferWhileTheSessionIsOpen() {
		Shop s = shop("Cash Annulation");
		Api owner = s.owner();
		long caisse = cashBox(s);
		long bank = bankAccount(s, "BNA");
		long c1 = customer(s, "C1");
		long session = owner.post(SESSIONS, body("accountId", caisse, "openingAmount", 500)).id();

		long expense = owner.post(MOVEMENTS, body("accountId", caisse, "kind", "EXPENSE", "amount", 80, "label",
				"Carburant")).id();
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("420.00");
		assertThat(owner.post(MOVEMENTS + "/" + expense + "/cancel", body("reason", "")).code())
			.as("reason required").isEqualTo("VALIDATION_ERROR");
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		assertThat(cashier.post(MOVEMENTS + "/" + expense + "/cancel", body("reason", "x")).status())
			.as("treasury.edit only").isEqualTo(403);

		JsonNode cancelled = owner.post(MOVEMENTS + "/" + expense + "/cancel", body("reason", "Saisie en double")).body();
		assertThat(cancelled.at("/reversals").size()).isEqualTo(1);
		JsonNode reversal = cancelled.at("/reversals/0");
		assertThat(reversal.at("/kind").asString()).isEqualTo("EXPENSE");
		assertThat(dec(reversal.at("/amount"))).isEqualByComparingTo("80.00");
		assertThat(reversal.at("/reversalOfMovementId").asLong()).isEqualTo(expense);
		assertThat(reversal.at("/cashSessionId").asLong()).isEqualTo(session);
		assertThat(reversal.at("/label").asString()).isEqualTo("Annulation : Saisie en double");
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("500.00");
		JsonNode history = owner.get("/api/treasury/accounts/" + caisse + "/movements").body();
		assertThat(history.at("/items/1/id").asLong()).isEqualTo(expense);
		assertThat(history.at("/items/1/reversed").asBoolean()).isTrue();
		assertThat(owner.post(MOVEMENTS + "/" + expense + "/cancel", body("reason", "x")).code()).as("only once")
			.isEqualTo("NOT_CANCELLABLE");
		assertThat(owner.post(MOVEMENTS + "/" + reversal.at("/id").asLong() + "/cancel", body("reason", "x")).code())
			.as("a reversal is never cancelled").isEqualTo("NOT_CANCELLABLE");

		// a transfer caisse → banque: cancelling either leg reverses BOTH
		JsonNode transfer = owner.post("/api/treasury/transfers", body("fromAccountId", caisse, "toAccountId", bank,
				"amount", 200, "label", "Versement")).body();
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("200.00");
		JsonNode both = owner.post(MOVEMENTS + "/" + transfer.at("/in/id").asLong() + "/cancel",
				body("reason", "Mauvais compte")).body();
		assertThat(both.at("/reversals").size()).isEqualTo(2);
		assertThat(both.at("/reversals/0/kind").asString()).isEqualTo("TRANSFER_OUT");
		assertThat(dec(both.at("/reversals/0/amount"))).isEqualByComparingTo("200.00");
		assertThat(both.at("/reversals/1/kind").asString()).isEqualTo("TRANSFER_IN");
		assertThat(dec(both.at("/reversals/1/amount"))).isEqualByComparingTo("-200.00");
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("500.00");
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("0");
		assertThat(owner.post(MOVEMENTS + "/" + transfer.at("/out/id").asLong() + "/cancel", body("reason", "x"))
			.code()).isEqualTo("NOT_CANCELLABLE");

		// a payment's movement is cancelled through its payment
		long received = validatedPayment(owner, paymentIn(c1, "CASH", "40", "treasuryAccountId", caisse)).at("/id")
			.asLong();
		long paymentMovement = owner.get(PAYMENTS + "/" + received).at("/movements/0/id").asLong();
		assertThat(owner.post(MOVEMENTS + "/" + paymentMovement + "/cancel", body("reason", "x")).code())
			.isEqualTo("NOT_CANCELLABLE");

		// an OTHER_IN of 100 cancelled after the cash left: refused (the box would go below 0)
		long otherIn = owner.post(MOVEMENTS, body("accountId", caisse, "kind", "OTHER_IN", "amount", 100, "label",
				"Appoint")).id();
		owner.post("/api/treasury/transfers", body("fromAccountId", caisse, "toAccountId", bank, "amount", 600));
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("40.00");
		assertThat(owner.post(MOVEMENTS + "/" + otherIn + "/cancel", body("reason", "x")).code())
			.isEqualTo("INSUFFICIENT_CASH");

		// session closed: its movements can't be cancelled any more, even with a new session open
		long expense2 = owner.post(MOVEMENTS, body("accountId", caisse, "kind", "EXPENSE", "amount", 10, "label",
				"Sachets")).id();
		owner.post(SESSIONS + "/" + session + "/close", body("countedAmount", 30));
		assertThat(owner.post(MOVEMENTS + "/" + expense2 + "/cancel", body("reason", "x")).code())
			.isEqualTo("CASH_SESSION_CLOSED");
		owner.post(SESSIONS, body("accountId", caisse));
		assertThat(owner.post(MOVEMENTS + "/" + expense2 + "/cancel", body("reason", "x")).code())
			.isEqualTo("CASH_SESSION_CLOSED");
		// a bank-only movement has no session: cancelled any time
		long fees = owner.post(MOVEMENTS, body("accountId", bank, "kind", "EXPENSE", "amount", 5, "label", "Frais"))
			.id();
		assertThat(owner.post(MOVEMENTS + "/" + fees + "/cancel", body("reason", "Remboursés")).status())
			.isEqualTo(200);
		assertThat(owner.post(MOVEMENTS + "/999999999/cancel", body("reason", "x")).status()).isEqualTo(404);
	}

	@Test
	void aCounterSalePaidAtOnceIsNotCreditCheckedOnlyATermSaleIs() {
		Shop s = shop("Cash Credit");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "100");
		stockIn(s, a, "100", "60");
		long c = customer(s, "LIM", "creditLimit", 100);
		openCashSession(s, "0");

		// 2 x 119.00 = 238.00 > limit 100: paid in cash → no new debt, no confirmation asked
		Res cash = owner.post("/api/sales/counter", body("depotId", s.depotId(), "customerId", c, "lines",
				List.of(sale(a, "2"))));
		assertThat(cash.status()).as("%s", cash.body()).isEqualTo(201);
		assertThat(cash.at("/settlement/status").asString()).isEqualTo("PAID");
		Res cheque = owner.post("/api/sales/counter", body("depotId", s.depotId(), "customerId", c, "paymentMethod",
				"CHEQUE", "instrumentNumber", "CH1", "instrumentBank", "BNA", "lines", List.of(sale(a, "2"))));
		assertThat(cheque.status()).as("%s", cheque.body()).isEqualTo(201);
		// "à terme": a new debt → the limit applies (the owner has credit_override: confirmation first)
		Res term = owner.post("/api/sales/counter", body("depotId", s.depotId(), "customerId", c, "paymentMethod",
				"TERM", "lines", List.of(sale(a, "2"))));
		assertThat(term.code()).isEqualTo("CREDIT_LIMIT_CONFIRMATION_REQUIRED");
		assertThat(owner.post("/api/sales/counter", body("depotId", s.depotId(), "customerId", c, "paymentMethod",
				"TERM", "acceptCreditLimitOverride", true, "lines", List.of(sale(a, "2")))).status()).isEqualTo(201);
	}

	@Test
	void aValidatedPaymentKeepsItsPartnerSnapshot() {
		Shop s = shop("Cash Snapshot");
		Api owner = s.owner();
		long c1 = customer(s, "SNAP");
		long bank = bankAccount(s, "BNA");
		long draft = owner.post(PAYMENTS, paymentIn(c1, "TRANSFER", "250", "treasuryAccountId", bank)).id();
		assertThat(db.sql("SELECT partner_name FROM payment WHERE id = ?").param(draft).query(String.class).optional()
			.orElse(null)).as("a draft has no snapshot").isNull();
		JsonNode validated = owner.post(PAYMENTS + "/" + draft + "/validate").body();
		assertThat(validated.at("/status").asString()).isEqualTo("VALIDATED");
		assertThat(db.sql("SELECT partner_name || '|' || partner_address || '|' || partner_wilaya || '|' || partner_nif"
				+ " FROM payment WHERE id = ?").param(draft).query(String.class).single())
			.isEqualTo("Client SNAP|Rue SNAP|Alger|NIF-SNAP");

		// the customer is renamed and gets another NIF: the receipt still prints the data of the validation
		db.sql("UPDATE customer SET name = 'Nouveau Nom', nif = 'NIF-NOUVEAU' WHERE id = ?").param(c1).update();
		PdfDoc fr = PdfDoc.of(owner.raw(PAYMENTS + "/" + draft + "/pdf?lang=fr")).assertPdf();
		assertThat(fr.text()).contains("Client SNAP", "NIF-SNAP").doesNotContain("Nouveau Nom", "NIF-NOUVEAU");
		// a new draft prints the current data
		long draft2 = owner.post(PAYMENTS, paymentIn(c1, "TRANSFER", "10", "treasuryAccountId", bank)).id();
		assertThat(PdfDoc.of(owner.raw(PAYMENTS + "/" + draft2 + "/pdf?lang=fr")).assertPdf().text())
			.contains("Nouveau Nom");
		assertThat(BigDecimal.ONE).isPositive();
	}

}
