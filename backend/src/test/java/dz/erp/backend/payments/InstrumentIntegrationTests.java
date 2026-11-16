package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Cheques and traites (BLUEPRINT Group 6): the debt goes down at validation (cheque still in hand), the money moves
 * only when CLEARED; deposit one or several at once; a bounce brings the debt back by itself and reverses the money
 * if it had been cleared; the "due in the next N days" list; cancellation of a payment (reversal in the open cash
 * session, allocations stop counting).
 */
class InstrumentIntegrationTests extends PaymentsTestBase {

	private Shop s;

	private long e;

	@BeforeAll
	void shop() {
		s = shop("Pay Cheques");
		e = productE(s);
		openCashSession(s, "0");
	}

	@Test
	void chequeDepositClearThenBounceBringsTheDebtBack() {
		Api owner = s.owner();
		long bank = bankAccount(s, "BNA1");
		long c1 = customer(s, "C1");
		long i1 = invoice(s, c1, e, "5", -10, 20).at("/id").asLong();        // 5000.00

		// the cheque needs its number and bank to be validated
		Res incomplete = owner.post(PAYMENTS, paymentIn(c1, "CHEQUE", "5000", "instrumentNumber", "0012345",
				"allocations", List.of(toInvoice(i1, "5000"))));
		assertThat(incomplete.status()).isEqualTo(201);
		assertThat(incomplete.at("/instrument/status").asString()).isEqualTo("IN_HAND");
		Res refused = owner.post(PAYMENTS + "/" + incomplete.id() + "/validate");
		assertThat(refused.code()).isEqualTo("VALIDATION_ERROR");
		assertThat(refused.at("/details/fields/instrumentBank").isMissingNode()).isFalse();
		// a received cheque has no account before its deposit
		assertThat(owner.post(PAYMENTS, paymentIn(c1, "CHEQUE", "1", "treasuryAccountId", bank)).code())
			.isEqualTo("VALIDATION_ERROR");
		Res complete = owner.putCurrent(PAYMENTS + "/" + incomplete.id(), paymentIn(c1, "CHEQUE", "5000", "instrumentNumber",
				"0012345", "instrumentBank", "CPA", "drawerName", "Client Un", "allocations",
				List.of(toInvoice(i1, "5000"))));
		assertThat(complete.status()).as("%s", complete.body()).isEqualTo(200);
		JsonNode cheque = owner.post(PAYMENTS + "/" + incomplete.id() + "/validate").body();
		long id = cheque.at("/id").asLong();
		// validated: the debt is down at once, no money moved yet
		assertThat(cheque.at("/status").asString()).isEqualTo("VALIDATED");
		assertThat(cheque.at("/instrument/status").asString()).isEqualTo("IN_HAND");
		assertThat(cheque.at("/movements").size()).isZero();
		assertThat(paidStatus(owner, i1)).isEqualTo("PAID");
		assertThat(exposureBalance(owner, c1)).isEqualByComparingTo("0");
		assertThat(owner.get("/api/payments/instruments?instrumentStatus=IN_HAND").body().toString())
			.contains("\"instrumentNumber\":\"0012345\"");

		// clear before deposit: refused; deposit on a cash box: refused
		assertThat(owner.post(PAYMENTS + "/" + id + "/clear").code()).isEqualTo("INVALID_INSTRUMENT_STATUS");
		assertThat(owner.post("/api/payments/instruments/deposit", body("paymentIds", List.of(id), "treasuryAccountId",
				cashBox(s))).code()).isEqualTo("VALIDATION_ERROR");
		// deposit on the bank → DEPOSITED, still no money; twice → refused
		JsonNode deposited = owner.post("/api/payments/instruments/deposit", body("paymentIds", List.of(id),
				"treasuryAccountId", bank)).body();
		assertThat(deposited.at("/0/instrument/status").asString()).isEqualTo("DEPOSITED");
		assertThat(deposited.at("/0/instrument/depositedAt").isMissingNode()).isFalse();
		assertThat(deposited.at("/0/treasuryAccount/id").asLong()).isEqualTo(bank);
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("0");
		assertThat(owner.post("/api/payments/instruments/deposit", body("paymentIds", List.of(id), "treasuryAccountId",
				bank)).code()).isEqualTo("INVALID_INSTRUMENT_STATUS");
		assertThat(idsOf(owner.get("/api/payments/instruments?instrumentStatus=DEPOSITED").body())).contains(id);

		// cleared: PAYMENT_IN + 5000.00 on the bank
		JsonNode cleared = owner.post(PAYMENTS + "/" + id + "/clear").body();
		assertThat(cleared.at("/instrument/status").asString()).isEqualTo("CLEARED");
		assertThat(cleared.at("/movements").size()).isEqualTo(1);
		assertThat(cleared.at("/movements/0/kind").asString()).isEqualTo("PAYMENT_IN");
		assertThat(dec(cleared.at("/movements/0/amount"))).isEqualByComparingTo("5000.00");
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("5000.00");

		// bounced (impayé): reason required; reversal -5000.00 on the bank; the debt is back; the payment counts no more
		assertThat(owner.post(PAYMENTS + "/" + id + "/bounce", body("reason", " ")).code()).isEqualTo("VALIDATION_ERROR");
		JsonNode bounced = owner.post(PAYMENTS + "/" + id + "/bounce", body("reason", "Provision insuffisante")).body();
		assertThat(bounced.at("/instrument/status").asString()).isEqualTo("BOUNCED");
		assertThat(bounced.at("/instrument/bounceReason").asString()).isEqualTo("Provision insuffisante");
		assertThat(bounced.at("/counts").asBoolean()).isFalse();
		assertThat(bounced.at("/status").asString()).as("still VALIDATED (history)").isEqualTo("VALIDATED");
		assertThat(bounced.at("/movements").size()).isEqualTo(2);
		assertThat(dec(bounced.at("/movements/1/amount"))).isEqualByComparingTo("-5000.00");
		assertThat(bounced.at("/movements/1/reversalOfMovementId").asLong())
			.isEqualTo(cleared.at("/movements/0/id").asLong());
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("0");
		assertThat(paidStatus(owner, i1)).isEqualTo("UNPAID");
		assertThat(remaining(owner, i1)).isEqualByComparingTo("5000.00");
		assertThat(exposureBalance(owner, c1)).isEqualByComparingTo("5000.00");
		// a bounced cheque: no second bounce, no cancel, no new allocation
		assertThat(owner.post(PAYMENTS + "/" + id + "/bounce", body("reason", "x")).code())
			.isEqualTo("INVALID_INSTRUMENT_STATUS");
		assertThat(owner.post(PAYMENTS + "/" + id + "/cancel", body("reason", "x")).code()).isEqualTo("NOT_CANCELLABLE");
		assertThat(owner.post(PAYMENTS + "/" + id + "/allocate", body("autoAllocate", true)).code())
			.isEqualTo("PAYMENT_NOT_COUNTING");
		// and the movements are insert-only: the database refuses to change them, even as the owner role
		org.assertj.core.api.Assertions.assertThatThrownBy(() -> db.sql(
				"UPDATE treasury_movement SET amount = 1 WHERE payment_id = ?").param(id).update())
			.hasMessageContaining("insert-only");
	}

	@Test
	void depositSeveralAtOnceAllOrNothing() {
		Api owner = s.owner();
		long bank = bankAccount(s, "BNA2");
		long c2 = customer(s, "C2");
		long q1 = validatedPayment(owner, paymentIn(c2, "CHEQUE", "1000", "instrumentNumber", "Q1", "instrumentBank",
				"BEA")).at("/id").asLong();
		long q2 = validatedPayment(owner, paymentIn(c2, "CHEQUE", "2000", "instrumentNumber", "Q2", "instrumentBank",
				"BEA")).at("/id").asLong();
		long q3 = validatedPayment(owner, paymentIn(c2, "CHEQUE", "3000", "instrumentNumber", "Q3", "instrumentBank",
				"BEA")).at("/id").asLong();
		assertThat(owner.post("/api/payments/instruments/deposit", body("paymentIds", List.of(q3), "treasuryAccountId",
				bank)).status()).isEqualTo(200);
		// Q1 + Q2 + Q3 (already deposited): refused, Q1 and Q2 stay in hand
		Res mixed = owner.post("/api/payments/instruments/deposit", body("paymentIds", List.of(q1, q2, q3),
				"treasuryAccountId", bank));
		assertThat(mixed.code()).isEqualTo("INVALID_INSTRUMENT_STATUS");
		assertThat(mixed.at("/details/paymentId").asLong()).isEqualTo(q3);
		assertThat(owner.get(PAYMENTS + "/" + q1).at("/instrument/status").asString()).isEqualTo("IN_HAND");
		JsonNode both = owner.post("/api/payments/instruments/deposit", body("paymentIds", List.of(q2, q1),
				"treasuryAccountId", bank)).body();
		assertThat(both.size()).isEqualTo(2);
		assertThat(both.at("/0/instrument/status").asString()).isEqualTo("DEPOSITED");
		assertThat(both.at("/1/instrument/status").asString()).isEqualTo("DEPOSITED");
		// a cash payment is not an instrument
		long cash = validatedPayment(owner, paymentIn(c2, "CASH", "10", "treasuryAccountId", cashBox(s))).at("/id")
			.asLong();
		assertThat(owner.post("/api/payments/instruments/deposit", body("paymentIds", List.of(cash), "treasuryAccountId",
				bank)).code()).isEqualTo("INVALID_INSTRUMENT_STATUS");
		assertThat(owner.post(PAYMENTS + "/" + cash + "/bounce", body("reason", "x")).code()).isEqualTo("NOT_AN_INSTRUMENT");
	}

	@Test
	void traitesDueInTheNextDays() {
		Api owner = s.owner();
		long bank = bankAccount(s, "BNA3");
		long c3 = customer(s, "C3");
		// a traite needs its due date
		Res noDue = owner.post(PAYMENTS, paymentIn(c3, "TRAITE", "100", "instrumentNumber", "T0", "instrumentBank", "BNA"));
		assertThat(owner.post(PAYMENTS + "/" + noDue.id() + "/validate").at("/details/fields/instrumentDueDate")
			.isMissingNode()).isFalse();
		long t1 = validatedPayment(owner, paymentIn(c3, "TRAITE", "1100", "instrumentNumber", "T1", "instrumentBank",
				"BNA", "instrumentDueDate", day(5))).at("/id").asLong();
		long t2 = validatedPayment(owner, paymentIn(c3, "TRAITE", "1200", "instrumentNumber", "T2", "instrumentBank",
				"BNA", "instrumentDueDate", day(40))).at("/id").asLong();
		long t3 = validatedPayment(owner, paymentIn(c3, "TRAITE", "1300", "instrumentNumber", "T3", "instrumentBank",
				"BNA", "instrumentDueDate", day(-2))).at("/id").asLong();
		// due within 10 days: T3 (2 days late) then T1 (in 5 days), soonest first; T2 (40 days) not yet
		JsonNode due = owner.get("/api/payments/instruments?method=TRAITE&dueWithinDays=10").body();
		List<Long> ids = new java.util.ArrayList<>();
		due.at("/items").forEach(i -> ids.add(i.at("/id").asLong()));
		assertThat(ids).containsSubsequence(t3, t1).doesNotContain(t2);
		assertThat(owner.get("/api/payments/instruments?method=TRAITE&dueWithinDays=60").body().toString())
			.contains("\"instrumentNumber\":\"T2\"");
		// once deposited it is still due; once cleared it leaves the list
		owner.post("/api/payments/instruments/deposit", body("paymentIds", List.of(t1), "treasuryAccountId", bank));
		assertThat(idsOf(owner.get("/api/payments/instruments?dueWithinDays=10").body())).contains(t1);
		assertThat(owner.post(PAYMENTS + "/" + t1 + "/clear").at("/instrument/status").asString()).isEqualTo("CLEARED");
		assertThat(idsOf(owner.get("/api/payments/instruments?dueWithinDays=10").body())).doesNotContain(t1)
			.contains(t3);
		// a traite bounced while in hand: no money had moved, no reversal
		JsonNode bounced = owner.post(PAYMENTS + "/" + t3 + "/bounce", body("reason", "Refus d'acceptation")).body();
		assertThat(bounced.at("/movements").size()).isZero();
		assertThat(idsOf(owner.get("/api/payments/instruments?dueWithinDays=10").body())).doesNotContain(t3);
	}

	@Test
	void cancelAPaymentReversesTheMoneyAndFreesTheInvoices() {
		Api owner = s.owner();
		long c4 = customer(s, "C4");
		long i4 = invoice(s, c4, e, "1", -1, 29).at("/id").asLong();
		JsonNode cash = validatedPayment(owner, paymentIn(c4, "CASH", "300", "treasuryAccountId", cashBox(s),
				"allocations", List.of(toInvoice(i4, "300"))));
		long id = cash.at("/id").asLong();
		assertThat(remaining(owner, i4)).isEqualByComparingTo("700.00");
		// reason required; a draft can't be cancelled (delete it)
		assertThat(owner.post(PAYMENTS + "/" + id + "/cancel", body("reason", "")).code()).isEqualTo("VALIDATION_ERROR");
		long draft = owner.post(PAYMENTS, paymentIn(c4, "CASH", "5", "treasuryAccountId", cashBox(s))).id();
		assertThat(owner.post(PAYMENTS + "/" + draft + "/cancel", body("reason", "x")).code()).isEqualTo("NOT_VALIDATED");

		// the cash box session is closed: the money can't go back out → refused, nothing changes
		long session = owner.get("/api/treasury/cash-sessions/current?accountId=" + cashBox(s)).id();
		JsonNode closed = owner.post("/api/treasury/cash-sessions/" + session + "/close",
				body("countedAmount", owner.get("/api/treasury/cash-sessions/" + session).at("/session/expectedAmount")
					.decimalValue())).body();
		assertThat(closed.at("/status").asString()).isEqualTo("CLOSED");
		assertThat(dec(closed.at("/difference"))).isEqualByComparingTo("0");
		assertThat(owner.post(PAYMENTS + "/" + id + "/cancel", body("reason", "Erreur de saisie")).code())
			.isEqualTo("NO_OPEN_CASH_SESSION");
		assertThat(owner.get(PAYMENTS + "/" + id).at("/status").asString()).isEqualTo("VALIDATED");

		// with a session open again: CANCELLED, reversal -300.00 in the NEW session, I4 owed again
		// opened at the box balance (prompt 21: opening at 0 would take the 310.00 out, and the 300.00 couldn't go back)
		long newSession = owner.post("/api/treasury/cash-sessions", body("accountId", cashBox(s))).id();
		JsonNode cancelled = owner.post(PAYMENTS + "/" + id + "/cancel", body("reason", "Erreur de saisie")).body();
		assertThat(cancelled.at("/status").asString()).isEqualTo("CANCELLED");
		assertThat(cancelled.at("/cancelReason").asString()).isEqualTo("Erreur de saisie");
		assertThat(cancelled.at("/counts").asBoolean()).isFalse();
		assertThat(cancelled.at("/movements").size()).isEqualTo(2);
		assertThat(dec(cancelled.at("/movements/1/amount"))).isEqualByComparingTo("-300.00");
		assertThat(cancelled.at("/movements/1/cashSessionId").asLong()).isEqualTo(newSession);
		assertThat(paidStatus(owner, i4)).isEqualTo("UNPAID");
		assertThat(exposureBalance(owner, c4)).isEqualByComparingTo("1000.00");
		assertThat(owner.post(PAYMENTS + "/" + id + "/cancel", body("reason", "x")).code()).isEqualTo("NOT_VALIDATED");

		// a cheque in hand cancelled: no money had moved, nothing to reverse
		long cheque = validatedPayment(owner, paymentIn(c4, "CHEQUE", "100", "instrumentNumber", "X1",
				"instrumentBank", "BNA")).at("/id").asLong();
		JsonNode chequeCancelled = owner.post(PAYMENTS + "/" + cheque + "/cancel", body("reason", "Rendu au client"))
			.body();
		assertThat(chequeCancelled.at("/status").asString()).isEqualTo("CANCELLED");
		assertThat(chequeCancelled.at("/movements").size()).isZero();
	}

	private static List<Long> idsOf(JsonNode page) {
		List<Long> ids = new java.util.ArrayList<>();
		page.at("/items").forEach(i -> ids.add(i.at("/id").asLong()));
		return ids;
	}

}
