package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Treasury accounts, cash sessions and the counter sale's payment (report 20, PART 1, 3, 4): one cash box day from
 * opening to closing with counter sales, an expense, another movement and a transfer to the bank; the counter sale
 * refused AS A WHOLE without an open session (no invoice, no stock move, no number used); card / cheque / "à terme"
 * counter sales; account rules (depot of a cash box, unique code, kind fixed, archive refused with an open session or
 * a balance). Product A: 100.00 HT, TVA 19 % → 119.00 a piece; this shop has no stamp duty bracket (duty 0).
 */
class CashSessionIntegrationTests extends PaymentsTestBase {

	@Test
	void aCashBoxDayCounterSalesExpenseTransferAndClosingWithADifference() {
		Shop s = shop("Pay Caisse");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "100");
		stockIn(s, a, "100", "60");
		long caisse = cashBox(s);

		// ---------- accounts ----------
		assertThat(owner.post("/api/treasury/accounts", body("code", "C2", "name", "Caisse 2", "kind", "CASH")).code())
			.as("a cash box needs its depot").isEqualTo("VALIDATION_ERROR");
		assertThat(owner.post("/api/treasury/accounts", body("code", "CAISSE", "name", "x", "kind", "BANK")).code())
			.isEqualTo("DUPLICATE_CODE");
		long bna = bankAccount(s, "BNA");
		assertThat(owner.put("/api/treasury/accounts/" + bna, body("code", "BNA", "name", "Banque", "kind", "CCP")).code())
			.as("the kind never changes").isEqualTo("VALIDATION_ERROR");
		JsonNode cashAccounts = owner.get("/api/treasury/accounts?kind=CASH").body();
		assertThat(cashAccounts.size()).isEqualTo(1);
		assertThat(cashAccounts.at("/0/code").asString()).isEqualTo("CAISSE");
		assertThat(cashAccounts.at("/0/depotCode").asString()).isEqualTo("PRIN");
		assertThat(dec(cashAccounts.at("/0/balance"))).isEqualByComparingTo("0");

		// ---------- no open session: the counter sale is refused AS A WHOLE ----------
		Res refused = owner.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "2"))));
		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.code()).isEqualTo("NO_OPEN_CASH_SESSION");
		assertThat(refused.at("/details/treasuryAccountId").asLong()).isEqualTo(caisse);
		assertThat(owner.get(SALES + "?docType=INVOICE").at("/totalItems").asInt()).as("no invoice").isZero();
		assertThat(stock(s.depotId(), a)).as("no stock move").isEqualByComparingTo("100");
		assertThat(owner.get(PAYMENTS).at("/totalItems").asInt()).as("no payment").isZero();
		assertThat(owner.get("/api/treasury/cash-sessions/current?accountId=" + caisse).code())
			.isEqualTo("NO_OPEN_CASH_SESSION");

		// ---------- open with 1000.00 in the box ----------
		Res opened = owner.post("/api/treasury/cash-sessions", body("accountId", caisse, "openingAmount", 1000,
				"notes", "Fond de caisse du matin"));
		assertThat(opened.status()).as("%s", opened.body()).isEqualTo(201);
		long session = opened.id();
		assertThat(opened.at("/status").asString()).isEqualTo("OPEN");
		assertThat(owner.post("/api/treasury/cash-sessions", body("accountId", caisse, "openingAmount", 0)).code())
			.isEqualTo("CASH_SESSION_ALREADY_OPEN");
		assertThat(owner.post("/api/treasury/cash-sessions", body("accountId", bna, "openingAmount", 0)).code())
			.as("only a cash box has sessions").isEqualTo("VALIDATION_ERROR");
		assertThat(owner.get("/api/treasury/cash-sessions/current?accountId=" + caisse).id()).isEqualTo(session);

		// ---------- two counter sales in cash: 2 x 119.00 = 238.00 and 119.00 ----------
		JsonNode s1 = owner.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "2"))))
			.body();
		assertThat(s1.at("/number").asString()).as("the refused sale burnt no number").matches("FA-\\d{4}-00001");
		assertThat(dec(s1.at("/totals/totalTtc"))).isEqualByComparingTo("238.00");
		assertThat(s1.at("/settlement/status").asString()).as("paid at once").isEqualTo("PAID");
		assertThat(dec(s1.at("/settlement/paid"))).isEqualByComparingTo("238.00");
		JsonNode s2 = owner.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "1"))))
			.body();
		assertThat(dec(s2.at("/totals/totalTtc"))).isEqualByComparingTo("119.00");
		JsonNode payments = owner.get(PAYMENTS + "?direction=IN&sort=number").body();
		assertThat(payments.at("/totalItems").asInt()).isEqualTo(2);
		assertThat(payments.at("/items/0/method").asString()).isEqualTo("CASH");
		assertThat(payments.at("/items/0/status").asString()).isEqualTo("VALIDATED");
		assertThat(payments.at("/items/0/number").asString()).matches("RC-\\d{4}-00001");
		JsonNode p1 = owner.get(PAYMENTS + "/" + payments.at("/items/0/id").asLong()).body();
		assertThat(p1.at("/allocations/0/invoiceId").asLong()).isEqualTo(s1.at("/id").asLong());
		assertThat(p1.at("/movements/0/cashSessionId").asLong()).isEqualTo(session);
		assertThat(p1.at("/treasuryAccount/code").asString()).isEqualTo("CAISSE");

		// ---------- an expense and another movement ----------
		assertThat(owner.post("/api/treasury/movements", body("accountId", caisse, "kind", "EXPENSE", "amount", 50))
			.code()).as("an expense needs its label").isEqualTo("VALIDATION_ERROR");
		JsonNode expense = owner.post("/api/treasury/movements", body("accountId", caisse, "kind", "EXPENSE", "amount",
				50, "label", "Carburant")).body();
		assertThat(dec(expense.at("/amount"))).isEqualByComparingTo("-50.00");
		assertThat(expense.at("/cashSessionId").asLong()).isEqualTo(session);
		owner.post("/api/treasury/movements", body("accountId", caisse, "kind", "OTHER_IN", "amount", 20, "label",
				"Appoint"));

		// ---------- the session report: 1000 + 238 + 119 - 50 + 20 = 1327.00 expected so far ----------
		JsonNode report = owner.get("/api/treasury/cash-sessions/" + session).body();
		assertThat(dec(report.at("/session/expectedAmount"))).isEqualByComparingTo("1327.00");
		assertThat(dec(report.at("/movementsTotal"))).isEqualByComparingTo("327.00");
		assertThat(report.at("/cashSales/count").asLong()).isEqualTo(2);
		assertThat(dec(report.at("/cashSales/total"))).isEqualByComparingTo("357.00");
		assertThat(kind(report, "EXPENSE").at("/count").asInt()).isEqualTo(1);
		assertThat(dec(kind(report, "EXPENSE").at("/total"))).isEqualByComparingTo("-50.00");
		assertThat(kind(report, "PAYMENT_IN").at("/count").asInt()).isEqualTo(2);
		assertThat(dec(kind(report, "PAYMENT_IN").at("/total"))).isEqualByComparingTo("357.00");
		assertThat(dec(kind(report, "OTHER_IN").at("/total"))).isEqualByComparingTo("20.00");

		// ---------- transfer caisse → banque 300.00: two linked legs ----------
		assertThat(owner.post("/api/treasury/transfers", body("fromAccountId", caisse, "toAccountId", caisse, "amount",
				10)).code()).isEqualTo("VALIDATION_ERROR");
		JsonNode transfer = owner.post("/api/treasury/transfers", body("fromAccountId", caisse, "toAccountId", bna,
				"amount", 300, "label", "Versement banque")).body();
		assertThat(transfer.at("/out/kind").asString()).isEqualTo("TRANSFER_OUT");
		assertThat(dec(transfer.at("/out/amount"))).isEqualByComparingTo("-300.00");
		assertThat(transfer.at("/out/cashSessionId").asLong()).isEqualTo(session);
		assertThat(transfer.at("/in/kind").asString()).isEqualTo("TRANSFER_IN");
		assertThat(dec(transfer.at("/in/amount"))).isEqualByComparingTo("300.00");
		assertThat(transfer.at("/in/transferCounterpartId").asLong()).isEqualTo(transfer.at("/out/id").asLong());
		assertThat(accountBalance(owner, bna)).isEqualByComparingTo("300.00");
		// box = real cash (prompt 21): opening adjustment 1000 + 238 + 119 - 50 + 20 - 300 = 1027.00
		assertThat(accountBalance(owner, caisse)).isEqualByComparingTo("1027.00");

		// ---------- close: counted 1020.00, expected 1000 + 27 = 1027.00 → difference -7.00 (by the database) ----------
		JsonNode closed = owner.post("/api/treasury/cash-sessions/" + session + "/close", body("countedAmount", 1020,
				"notes", "7 DA manquants")).body();
		assertThat(closed.at("/status").asString()).isEqualTo("CLOSED");
		assertThat(dec(closed.at("/expectedAmount"))).isEqualByComparingTo("1027.00");
		assertThat(dec(closed.at("/countedAmount"))).isEqualByComparingTo("1020.00");
		assertThat(dec(closed.at("/difference"))).isEqualByComparingTo("-7.00");
		assertThat(closed.at("/notes").asString()).contains("Fond de caisse du matin", "7 DA manquants");
		assertThat(db.sql("SELECT difference FROM cash_session WHERE id = ?").param(session)
			.query(java.math.BigDecimal.class).single()).isEqualByComparingTo("-7.00");
		assertThat(owner.post("/api/treasury/cash-sessions/" + session + "/close", body("countedAmount", 1)).code())
			.isEqualTo("CASH_SESSION_CLOSED");
		assertThat(accountBalance(owner, caisse)).as("the closing adjustment -7.00: balance = counted")
			.isEqualByComparingTo("1020.00");

		// ---------- closed: no cash sale, no expense, no transfer into the box ----------
		assertThat(owner.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "1")))).code())
			.isEqualTo("NO_OPEN_CASH_SESSION");
		assertThat(owner.get(SALES + "?docType=INVOICE").at("/totalItems").asInt()).isEqualTo(2);
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("97");
		assertThat(owner.post("/api/treasury/movements", body("accountId", caisse, "kind", "EXPENSE", "amount", 1,
				"label", "x")).code()).isEqualTo("NO_OPEN_CASH_SESSION");
		assertThat(owner.post("/api/treasury/transfers", body("fromAccountId", bna, "toAccountId", caisse, "amount",
				1)).code()).isEqualTo("NO_OPEN_CASH_SESSION");
		assertThat(accountBalance(owner, bna)).as("nothing left the bank").isEqualByComparingTo("300.00");

		// ---------- archive rules ----------
		assertThat(owner.post("/api/treasury/accounts/" + caisse + "/archive").code())
			.isEqualTo("ACCOUNT_BALANCE_NOT_ZERO");
		long second = owner.post("/api/treasury/cash-sessions", body("accountId", caisse, "openingAmount", 1020)).id();
		assertThat(owner.post("/api/treasury/accounts/" + caisse + "/archive").code()).isEqualTo("CASH_SESSION_OPEN");
		long ccp = owner.post("/api/treasury/accounts", body("code", "CCP1", "name", "CCP", "kind", "CCP")).id();
		assertThat(owner.post("/api/treasury/accounts/" + ccp + "/archive").at("/active").asBoolean()).isFalse();
		assertThat(owner.post("/api/treasury/transfers", body("fromAccountId", bna, "toAccountId", ccp, "amount", 1))
			.code()).as("an archived account can't be used").isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post("/api/treasury/accounts/" + ccp + "/unarchive").at("/active").asBoolean()).isTrue();

		// ---------- movement history (newest first) ----------
		JsonNode history = owner.get("/api/treasury/accounts/" + caisse + "/movements").body();
		// 5 movements + the opening (+1000) and closing (-7) cash adjustments; the 2nd session opened at the balance
		assertThat(history.at("/totalItems").asInt()).isEqualTo(7);
		assertThat(history.at("/items/0/adjustment").asString()).isEqualTo("CLOSING");
		assertThat(history.at("/items/1/kind").asString()).isEqualTo("TRANSFER_OUT");
		assertThat(owner.get("/api/treasury/cash-sessions?accountId=" + caisse).at("/totalItems").asInt()).isEqualTo(2);
		assertThat(second).isPositive();
	}

	@Test
	void counterSalePaidByCardChequeOrLater() {
		Shop s = shop("Pay Comptoir");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "100");
		stockIn(s, a, "100", "60");
		long bna = bankAccount(s, "BNA");

		// CARD: the only bank account receives it (no cash session needed)
		JsonNode card = owner.post("/api/sales/counter", body("depotId", s.depotId(), "paymentMethod", "CARD", "lines",
				List.of(sale(a, "1")))).body();
		assertThat(card.at("/settlement/status").asString()).isEqualTo("PAID");
		assertThat(accountBalance(owner, bna)).isEqualByComparingTo("119.00");
		// two bank accounts: the request must say which one; else refused and nothing saved
		long bna2 = bankAccount(s, "BNA2");
		Res which = owner.post("/api/sales/counter", body("depotId", s.depotId(), "paymentMethod", "TRANSFER", "lines",
				List.of(sale(a, "1"))));
		assertThat(which.code()).isEqualTo("VALIDATION_ERROR");
		assertThat(which.at("/details/fields/treasuryAccountId").isMissingNode()).isFalse();
		assertThat(owner.get(SALES + "?docType=INVOICE").at("/totalItems").asInt()).isEqualTo(1);
		assertThat(owner.post("/api/sales/counter", body("depotId", s.depotId(), "paymentMethod", "TRANSFER",
				"treasuryAccountId", bna2, "lines", List.of(sale(a, "2")))).status()).isEqualTo(201);
		assertThat(accountBalance(owner, bna2)).isEqualByComparingTo("238.00");

		// CHEQUE: number and bank required (else the whole sale is refused); in hand, no movement yet
		assertThat(owner.post("/api/sales/counter", body("depotId", s.depotId(), "paymentMethod", "CHEQUE", "lines",
				List.of(sale(a, "1")))).code()).isEqualTo("VALIDATION_ERROR");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("97");
		JsonNode cheque = owner.post("/api/sales/counter", body("depotId", s.depotId(), "paymentMethod", "CHEQUE",
				"instrumentNumber", "7788", "instrumentBank", "BADR", "lines", List.of(sale(a, "1")))).body();
		assertThat(cheque.at("/settlement/status").asString()).isEqualTo("PAID");
		JsonNode chequePayment = owner.get("/api/payments/instruments?instrumentStatus=IN_HAND").body();
		assertThat(chequePayment.at("/items/0/instrumentNumber").asString()).isEqualTo("7788");
		assertThat(dec(chequePayment.at("/items/0/amount"))).isEqualByComparingTo("119.00");

		// TERM ("à terme"): no payment, the invoice stays to be paid
		JsonNode later = owner.post("/api/sales/counter", body("depotId", s.depotId(), "paymentMethod", "TERM", "lines",
				List.of(sale(a, "1")))).body();
		assertThat(later.at("/settlement/status").asString()).isEqualTo("UNPAID");
		assertThat(dec(later.at("/settlement/remainingTtc"))).isEqualByComparingTo("119.00");
		assertThat(owner.get(PAYMENTS).at("/totalItems").asInt()).as("card + transfer + cheque").isEqualTo(3);
	}

	private static JsonNode kind(JsonNode report, String kind) {
		for (JsonNode k : report.at("/byKind")) {
			if (kind.equals(k.at("/kind").asString())) {
				return k;
			}
		}
		throw new AssertionError("no " + kind + " in " + report.at("/byKind"));
	}

}
