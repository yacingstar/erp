package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.platform.access.SystemRole;

/**
 * Refunds (prompt 24, BLUEPRINT Group 6 "Refunds"): a payment OUT to a customer / IN from a supplier, allocated to a
 * credit note on an invoice paid too much, or to the advance of an earlier payment. The statement, the aging and the
 * credit exposure always give the SAME balance. Product E: 1 000,00 HT, 0 % TVA (TTC = HT).
 * <pre>
 * I1 3 000 paid by P1 3 000 (cash) → credit note CN1 500 on I1: the customer has a credit of 500    balance   -500
 * P2 800 cash, unallocated (advance)                                                                balance -1 300
 * R1 refund 300 OUT (cash) → CN1                                                                     balance -1 000
 * R2 refund 800 OUT (cash) → advance of P2                                                           balance   -200
 * I2 2 000 unpaid + CN2 300: nothing to pay back (the credit note only lowers what is owed)          balance +1 500
 * R1 cancelled: the 300 no longer counts as paid back, CN1 is a credit of 500 again              balance +1 200
 * </pre>
 */
class RefundIntegrationTests extends PaymentsTestBase {

	@Test
	void customerRefundOfACreditNoteAndOfAnAdvanceKeepStatementAgingAndExposureEqual() {
		Shop s = shop("Remboursements clients");
		Api owner = s.owner();
		long e = productE(s);
		long c = customer(s, "R1");
		long cash = cashBox(s);
		openCashSession(s, "0");

		long i1 = invoice(s, c, e, "3", -20, -10).at("/id").asLong();
		validatedPayment(owner, paymentIn(c, "CASH", "3000", "treasuryAccountId", cash, "allocations",
				List.of(toInvoice(i1, "3000"))));
		long cn1 = validatedSale(owner, salesDoc("CREDIT_NOTE", s, c, List.of(sale(e, "1", "500")),
				"sourceDocumentId", i1)).at("/id").asLong();
		assertThat(exposureBalance(owner, c)).isEqualByComparingTo("-500.00");
		long p2 = validatedPayment(owner, paymentIn(c, "CASH", "800", "treasuryAccountId", cash)).at("/id").asLong();
		checkBalance(owner, c, "-1300.00", "1300.00");

		// what a refund can pay back: CN1 (500) and the advance of P2 (800)
		JsonNode items = owner.get("/api/payments/refund-items?partnerType=CUSTOMER&partnerId=" + c).body();
		assertThat(remainingOf(items, "CREDIT_NOTE", cn1)).isEqualByComparingTo("500.00");
		assertThat(remainingOf(items, "ADVANCE", p2)).isEqualByComparingTo("800.00");
		assertThat(dec(items.at("/totalRemaining"))).isEqualByComparingTo("1300.00");

		// R1: 300 paid back on CN1 (cash out of the box: PAYMENT_OUT -300, number DC-)
		JsonNode r1 = validatedPayment(owner, refundToCustomer(c, "300", cash, creditNote(cn1, "300")));
		assertThat(r1.at("/number").asString()).startsWith("DC-");
		assertThat(r1.at("/refund").asBoolean()).isTrue();
		assertThat(r1.at("/allocations/0/targetType").asString()).isEqualTo("CREDIT_NOTE");
		assertThat(r1.at("/allocations/0/creditNoteId").asLong()).isEqualTo(cn1);
		assertThat(dec(r1.at("/movements/0/amount"))).isEqualByComparingTo("-300.00");
		checkBalance(owner, c, "-1000.00", "1000.00");
		JsonNode statement = owner.get("/api/payments/statements/customers/" + c).body();
		JsonNode refundLine = line(statement, "REFUND", r1.at("/id").asLong());
		assertThat(dec(refundLine.at("/debit"))).as("money paid back: a debit of the customer")
			.isEqualByComparingTo("300.00");

		// R2: 800 paid back on the advance of P2
		long r2 = validatedPayment(owner, refundToCustomer(c, "800", cash, advance(p2, "800"))).at("/id").asLong();
		checkBalance(owner, c, "-200.00", "200.00");
		JsonNode p2Detail = owner.get(PAYMENTS + "/" + p2).body();
		assertThat(dec(p2Detail.at("/refunded"))).isEqualByComparingTo("800.00");
		assertThat(dec(p2Detail.at("/unallocated"))).isEqualByComparingTo("0.00");
		assertThat(dec(owner.get("/api/payments/open-items?partnerType=CUSTOMER&partnerId=" + c).at("/advances")))
			.as("the advance is gone").isEqualByComparingTo("0.00");

		// ---------- refused ----------
		Res tooMuch = owner.post(PAYMENTS, refundToCustomer(c, "300", cash, creditNote(cn1, "300")));
		assertThat(tooMuch.code()).isEqualTo("ALLOCATION_EXCEEDS_REMAINING");
		assertThat(dec(tooMuch.at("/details/remaining"))).isEqualByComparingTo("200.00");
		assertThat(owner.post(PAYMENTS, refundToCustomer(c, "100", cash, toInvoice(i1, "100"))).code())
			.as("a refund never pays an invoice").isEqualTo("VALIDATION_ERROR");
		assertThat(owner.post(PAYMENTS, paymentIn(c, "CASH", "100", "treasuryAccountId", cash, "allocations",
				List.of(creditNote(cn1, "100")))).code()).as("a payment IN can't target a credit note")
			.isEqualTo("VALIDATION_ERROR");
		Res unallocated = owner.post(PAYMENTS, refundToCustomer(c, "50", cash));
		assertThat(unallocated.status()).isEqualTo(201);
		assertThat(owner.post(PAYMENTS + "/" + unallocated.id() + "/validate").code()).isEqualTo("REFUND_NOT_ALLOCATED");
		assertThat(owner.post(PAYMENTS + "/" + p2 + "/cancel", body("reason", "Erreur")).code())
			.isEqualTo("PAYMENT_HAS_REFUNDS");
		assertThat(owner.post(PAYMENTS + "/" + r2 + "/allocate", body("autoAllocate", true)).code())
			.isEqualTo("REFUND_ALLOCATIONS_FIXED");
		Api commercial = login(createUser(s.tenant(), s.companyId(), SystemRole.SALESPERSON), PASSWORD);
		assertThat(commercial.post(PAYMENTS, refundToCustomer(c, "10", cash, creditNote(cn1, "10"))).status())
			.as("money OUT needs payments.pay").isEqualTo(403);

		// a credit note on an UNPAID invoice: nothing to pay back, it only lowers what is owed
		long i2 = invoice(s, c, e, "2", -5, 25).at("/id").asLong();
		long cn2 = validatedSale(owner, salesDoc("CREDIT_NOTE", s, c, List.of(sale(e, "1", "300")),
				"sourceDocumentId", i2)).at("/id").asLong();
		JsonNode after = owner.get("/api/payments/refund-items?partnerType=CUSTOMER&partnerId=" + c).body();
		assertThat(ids(after)).doesNotContain(cn2);
		assertThat(remainingOf(after, "CREDIT_NOTE", cn1)).isEqualByComparingTo("200.00");
		// 2 000 - 300 owed on I2, credits 200 (CN1): -200 + 1 700 = 1 500
		checkBalance(owner, c, "1500.00", "200.00");

		// cancelling R1 gives the 300 back to CN1 (a CANCELLATION line on the statement)
		assertThat(owner.post(PAYMENTS + "/" + r1.at("/id").asLong() + "/cancel", body("reason", "Erreur")).status())
			.isEqualTo(200);
		checkBalance(owner, c, "1200.00", "500.00");
		JsonNode cancelled = line(owner.get("/api/payments/statements/customers/" + c).body(), "CANCELLATION",
				r1.at("/id").asLong());
		assertThat(dec(cancelled.at("/credit"))).isEqualByComparingTo("300.00");
		// the cash box: +3 000 + 800 - 300 - 800 + 300 (cancel)
		assertThat(accountBalance(owner, cash)).isEqualByComparingTo("3000.00");
	}

	@Test
	void supplierRefundOfACreditNote() {
		Shop s = shop("Remboursements fournisseurs");
		Api owner = s.owner();
		long e = productE(s);
		long bank = bankAccount(s, "BNA");
		long invoice = supplierInvoice(s, e, "2", "1000", "BILL-R1", -10, 0).at("/id").asLong();
		validatedPayment(owner, paymentOut(s.supplierId(), "TRANSFER", "2000", "treasuryAccountId", bank, "allocations",
				List.of(toInvoice(invoice, "2000"))));
		long cn = validated(owner, doc("CREDIT_NOTE", s, List.of(line(e, "1", "400")), "sourceDocumentId", invoice,
				"supplierInvoiceNumber", "AV-R1", "supplierInvoiceDate", day(0))).at("/id").asLong();
		String statementUrl = "/api/payments/statements/suppliers/" + s.supplierId();
		assertThat(dec(owner.get(statementUrl).at("/closingBalance"))).as("the supplier owes us 400")
			.isEqualByComparingTo("-400.00");
		JsonNode items = owner.get("/api/payments/refund-items?partnerType=SUPPLIER&partnerId=" + s.supplierId()).body();
		assertThat(remainingOf(items, "CREDIT_NOTE", cn)).isEqualByComparingTo("400.00");

		// the supplier pays the 400 back (IN, transfer to the bank), allocated to its credit note
		JsonNode refund = validatedPayment(owner, body("direction", "IN", "supplierId", s.supplierId(), "method",
				"TRANSFER", "amount", new BigDecimal("400"), "treasuryAccountId", bank, "allocations",
				List.of(creditNote(cn, "400"))));
		assertThat(refund.at("/number").asString()).startsWith("RC-");
		assertThat(refund.at("/refund").asBoolean()).isTrue();
		JsonNode statement = owner.get(statementUrl).body();
		assertThat(dec(statement.at("/closingBalance"))).isEqualByComparingTo("0.00");
		assertThat(dec(line(statement, "REFUND", refund.at("/id").asLong()).at("/credit")))
			.as("a supplier account: what it pays back raises what we owe it, a credit").isEqualByComparingTo("400.00");
		JsonNode aging = owner.get("/api/payments/aging/suppliers?asOf=" + day(0)).body();
		for (JsonNode row : aging.get("rows")) {
			assertThat(row.get("partnerId").asLong()).as("nothing open with the supplier").isNotEqualTo(s.supplierId());
		}
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("-1600.00");
		assertThat(ids(owner.get("/api/payments/refund-items?partnerType=SUPPLIER&partnerId=" + s.supplierId()).body()))
			.isEmpty();
	}

	/** Exposure, statement and aging must give the same balance; {@code credits} = the aging's credits. */
	private void checkBalance(Api api, long customerId, String balance, String credits) {
		assertThat(exposureBalance(api, customerId)).as("exposure").isEqualByComparingTo(balance);
		assertThat(dec(api.get("/api/payments/statements/customers/" + customerId).at("/closingBalance")))
			.as("statement").isEqualByComparingTo(balance);
		JsonNode row = null;
		for (JsonNode r : api.get("/api/payments/aging/customers?asOf=" + day(0)).at("/rows")) {
			if (r.get("partnerId").asLong() == customerId) {
				row = r;
			}
		}
		assertThat(row).as("aging row").isNotNull();
		assertThat(dec(row.get("balance"))).as("aging balance").isEqualByComparingTo(balance);
		assertThat(dec(row.get("credits"))).as("aging credits").isEqualByComparingTo(credits);
	}

	@SafeVarargs
	private static Map<String, Object> refundToCustomer(long customerId, String amount, long cash,
			Map<String, Object>... allocations) {
		return body("direction", "OUT", "customerId", customerId, "method", "CASH", "amount", new BigDecimal(amount),
				"treasuryAccountId", cash, "allocations", List.of(allocations));
	}

	private static Map<String, Object> creditNote(long creditNoteId, String amount) {
		return body("creditNoteId", creditNoteId, "amount", new BigDecimal(amount));
	}

	private static Map<String, Object> advance(long paymentId, String amount) {
		return body("refundedPaymentId", paymentId, "amount", new BigDecimal(amount));
	}

	private static BigDecimal remainingOf(JsonNode items, String type, long id) {
		for (JsonNode item : items.get("items")) {
			if (type.equals(item.get("type").asString()) && item.get("id").asLong() == id) {
				return dec(item.get("remaining"));
			}
		}
		throw new AssertionError(type + " " + id + " not in " + items);
	}

	private static List<Long> ids(JsonNode items) {
		List<Long> out = new ArrayList<>();
		items.get("items").forEach(i -> out.add(i.get("id").asLong()));
		return out;
	}

	private static JsonNode line(JsonNode statement, String kind, long id) {
		for (JsonNode l : statement.get("lines")) {
			if (kind.equals(l.get("kind").asString()) && l.get("documentId").asLong() == id) {
				return l;
			}
		}
		throw new AssertionError(kind + " " + id + " not in " + statement);
	}

}
