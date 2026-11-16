package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Payments and their allocations (BLUEPRINT Group 6), through the real API as erp_app: partial payments over two
 * invoices, auto-allocate oldest due first (opening balance included), an advance allocated later, over-allocation
 * refused by the application AND by the V10 trigger, a draft re-checked at validation, and the paid status UNPAID /
 * PARTIAL / PAID of sales and supplier invoices (details and lists). Product E: 0 % TVA, 1000.00 a piece (TTC = HT).
 */
class PaymentAllocationIntegrationTests extends PaymentsTestBase {

	/** The application's own JdbcClient: connects as erp_app (RLS on), inside {@code inTransaction}. */
	@Autowired
	private JdbcClient appJdbc;

	private Shop s;

	private long e;

	@BeforeAll
	void shop() {
		s = shop("Pay Alloc");
		e = productE(s);
		openCashSession(s, "0");
	}

	@Test
	void partialPaymentsOverTwoInvoicesAndOverAllocation() {
		Api owner = s.owner();
		long c1 = customer(s, "C1");
		// I1 3 x 1000 = 3000.00 (due 10 days ago), I2 2 x 1000 = 2000.00 (due in 10 days)
		long i1 = invoice(s, c1, e, "3", -40, -10).at("/id").asLong();
		long i2 = invoice(s, c1, e, "2", -20, 10).at("/id").asLong();
		assertThat(paidStatus(owner, i1)).isEqualTo("UNPAID");
		assertThat(remaining(owner, i2)).isEqualByComparingTo("2000.00");
		assertThat(exposureBalance(owner, c1)).isEqualByComparingTo("5000.00");

		// P1 cash 4000.00 = I1 3000.00 (all) + I2 1000.00 (part)
		JsonNode p1 = validatedPayment(owner, paymentIn(c1, "CASH", "4000", "treasuryAccountId", cashBox(s),
				"allocations", List.of(toInvoice(i1, "3000"), toInvoice(i2, "1000"))));
		assertThat(p1.at("/number").asString()).matches("RC-\\d{4}-\\d{5}");
		assertThat(p1.at("/status").asString()).isEqualTo("VALIDATED");
		assertThat(dec(p1.at("/allocated"))).isEqualByComparingTo("4000.00");
		assertThat(dec(p1.at("/unallocated"))).isEqualByComparingTo("0");
		assertThat(p1.at("/movements").size()).as("one cash movement").isEqualTo(1);
		assertThat(dec(p1.at("/movements/0/amount"))).isEqualByComparingTo("4000.00");
		assertThat(p1.at("/movements/0/cashSessionId").isMissingNode()).as("in the open session").isFalse();
		// I1 3000 - 3000 = 0 → PAID; I2 2000 - 1000 = 1000 → PARTIAL; balance 5000 - 4000 = 1000
		assertThat(paidStatus(owner, i1)).isEqualTo("PAID");
		assertThat(remaining(owner, i1)).isEqualByComparingTo("0");
		assertThat(paidStatus(owner, i2)).isEqualTo("PARTIAL");
		assertThat(dec(settlement(owner, i2).at("/paid"))).isEqualByComparingTo("1000.00");
		assertThat(remaining(owner, i2)).isEqualByComparingTo("1000.00");
		assertThat(exposureBalance(owner, c1)).isEqualByComparingTo("1000.00");
		// the sales list shows the status of validated invoices
		JsonNode list = owner.get(SALES + "?docType=INVOICE&customerId=" + c1 + "&sort=docDate").body();
		assertThat(list.at("/items/0/paymentStatus").asString()).isEqualTo("PAID");
		assertThat(list.at("/items/1/paymentStatus").asString()).isEqualTo("PARTIAL");
		assertThat(dec(list.at("/items/1/remainingTtc"))).isEqualByComparingTo("1000.00");

		// over-allocation refused by the APPLICATION
		// a) above the invoice remaining: 1500 > 1000 left on I2
		Res tooMuch = owner.post(PAYMENTS, paymentIn(c1, "CASH", "2000", "treasuryAccountId", cashBox(s),
				"allocations", List.of(toInvoice(i2, "1500"))));
		assertThat(tooMuch.status()).isEqualTo(409);
		assertThat(tooMuch.code()).isEqualTo("ALLOCATION_EXCEEDS_REMAINING");
		assertThat(dec(tooMuch.at("/details/remaining"))).isEqualByComparingTo("1000.00");
		assertThat(dec(tooMuch.at("/details/requested"))).isEqualByComparingTo("1500");
		// b) above the payment amount: 600 <= 1000 left, but the payment is 500
		Res aboveAmount = owner.post(PAYMENTS, paymentIn(c1, "CASH", "500", "treasuryAccountId", cashBox(s),
				"allocations", List.of(toInvoice(i2, "600"))));
		assertThat(aboveAmount.code()).isEqualTo("ALLOCATION_EXCEEDS_PAYMENT");
		// c) a fully paid invoice, another customer's invoice, a credit note / a draft id: refused
		assertThat(owner.post(PAYMENTS, paymentIn(c1, "CASH", "10", "allocations", List.of(toInvoice(i1, "10"))))
			.code()).isEqualTo("ALLOCATION_EXCEEDS_REMAINING");
		long c9 = customer(s, "C9");
		long other = invoice(s, c9, e, "1", -1, 10).at("/id").asLong();
		Res wrongPartner = owner.post(PAYMENTS, paymentIn(c1, "CASH", "10", "allocations", List.of(toInvoice(other, "10"))));
		assertThat(wrongPartner.code()).isEqualTo("INVALID_REFERENCE");
		assertThat(wrongPartner.at("/details/field").asString()).isEqualTo("allocations[0].invoiceId");
		assertThat(owner.post(PAYMENTS, paymentIn(c1, "CASH", "10", "allocations",
				List.of(toInvoice(i2, "5"), toInvoice(i2, "5")))).code()).as("same invoice twice").isEqualTo("VALIDATION_ERROR");
		assertThat(owner.get(PAYMENTS + "?customerId=" + c1).at("/totalItems").asInt()).as("nothing saved").isEqualTo(1);

		// over-allocation refused by the DATABASE (V10 trigger), as erp_app: P1 (4000) is fully allocated, 1 more
		long p1Id = p1.at("/id").asLong();
		assertThatThrownBy(() -> inTransaction(ownerUser(s), () -> appJdbc.sql("""
				INSERT INTO payment_allocation (tenant_id, company_id, payment_id, sales_document_id, amount)
				VALUES (?, ?, ?, ?, 1)""").params(s.tenant().tenantId(), s.companyId(), p1Id, other).update()))
			.hasMessageContaining("ALLOCATION_EXCEEDS_PAYMENT");
		assertThatThrownBy(() -> inTransaction(ownerUser(s), () -> appJdbc.sql(
				"UPDATE payment_allocation SET amount = amount + 1 WHERE payment_id = ? AND sales_document_id = ?")
			.params(p1Id, i2).update()))
			.hasMessageContaining("ALLOCATION_EXCEEDS_PAYMENT");
		assertThat(remaining(owner, i2)).as("unchanged").isEqualByComparingTo("1000.00");
	}

	@Test
	void autoAllocateOldestDueFirstIncludingTheOpeningBalance() {
		Api owner = s.owner();
		long bank = bankAccount(s, "AUTO");
		long c2 = customer(s, "C2");
		long opening = openingBalance(s, "customerId", c2, "500", day(-100));
		// I3 1000 due 5 days ago, I4 2000 due 30 days ago (older)
		long i3 = invoice(s, c2, e, "1", -10, -5).at("/id").asLong();
		long i4 = invoice(s, c2, e, "2", -35, -30).at("/id").asLong();
		JsonNode open = owner.get("/api/payments/open-items?partnerType=CUSTOMER&partnerId=" + c2).body();
		assertThat(open.at("/items").size()).isEqualTo(3);
		assertThat(open.at("/items/0/type").asString()).as("oldest due first").isEqualTo("OPENING_BALANCE");
		assertThat(open.at("/items/1/id").asLong()).isEqualTo(i4);
		assertThat(open.at("/items/2/id").asLong()).isEqualTo(i3);
		assertThat(dec(open.at("/totalRemaining"))).isEqualByComparingTo("3500.00");

		// transfer 2700.00, auto: opening 500 + I4 2000 + I3 200 → I3 PARTIAL 800 left
		JsonNode p = validatedPayment(owner, paymentIn(c2, "TRANSFER", "2700", "treasuryAccountId", bank,
				"autoAllocate", true));
		assertThat(p.at("/allocations").size()).isEqualTo(3);
		assertThat(p.at("/allocations/0/targetType").asString()).isEqualTo("OPENING_BALANCE");
		assertThat(dec(p.at("/allocations/0/amount"))).isEqualByComparingTo("500.00");
		assertThat(p.at("/allocations/1/invoiceId").asLong()).isEqualTo(i4);
		assertThat(dec(p.at("/allocations/1/amount"))).isEqualByComparingTo("2000.00");
		assertThat(p.at("/allocations/2/invoiceId").asLong()).isEqualTo(i3);
		assertThat(dec(p.at("/allocations/2/amount"))).isEqualByComparingTo("200.00");
		assertThat(paidStatus(owner, i4)).isEqualTo("PAID");
		assertThat(paidStatus(owner, i3)).isEqualTo("PARTIAL");
		assertThat(remaining(owner, i3)).isEqualByComparingTo("800.00");
		assertThat(dec(owner.get("/api/payments/opening-balances/" + opening).at("/remaining"))).isEqualByComparingTo("0");
		// the transfer reached the bank at validation; balance 500 + 3000 - 2700 = 800
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("2700.00");
		assertThat(exposureBalance(owner, c2)).isEqualByComparingTo("800.00");
		JsonNode after = owner.get("/api/payments/open-items?partnerType=CUSTOMER&partnerId=" + c2).body();
		assertThat(after.at("/items").size()).isEqualTo(1);
		assertThat(dec(after.at("/totalRemaining"))).isEqualByComparingTo("800.00");
		assertThat(dec(after.at("/advances"))).isEqualByComparingTo("0");
		// autoAllocate together with an explicit list: refused
		assertThat(owner.post(PAYMENTS, paymentIn(c2, "TRANSFER", "10", "autoAllocate", true, "allocations",
				List.of(toInvoice(i3, "10")))).code()).isEqualTo("VALIDATION_ERROR");
	}

	@Test
	void advanceThenLaterAllocationAndDraftRecheckedAtValidation() {
		Api owner = s.owner();
		long c3 = customer(s, "C3");
		// an advance: 1500.00 cash, no invoice yet → balance -1500 (the customer has a credit)
		JsonNode advance = validatedPayment(owner, paymentIn(c3, "CASH", "1500", "treasuryAccountId", cashBox(s)));
		long advanceId = advance.at("/id").asLong();
		assertThat(dec(advance.at("/unallocated"))).isEqualByComparingTo("1500.00");
		assertThat(exposureBalance(owner, c3)).isEqualByComparingTo("-1500.00");
		assertThat(dec(owner.get("/api/payments/open-items?partnerType=CUSTOMER&partnerId=" + c3).at("/advances")))
			.isEqualByComparingTo("1500.00");

		// later, I5 1000 → allocate the advance automatically: I5 PAID, 500 still unallocated; balance stays -500
		long i5 = invoice(s, c3, e, "1", -3, 27).at("/id").asLong();
		JsonNode allocated = owner.post(PAYMENTS + "/" + advanceId + "/allocate", body("autoAllocate", true)).body();
		assertThat(dec(allocated.at("/allocated"))).isEqualByComparingTo("1000.00");
		assertThat(dec(allocated.at("/unallocated"))).isEqualByComparingTo("500.00");
		assertThat(paidStatus(owner, i5)).isEqualTo("PAID");
		assertThat(exposureBalance(owner, c3)).isEqualByComparingTo("-500.00");
		// unallocate → I5 UNPAID again, the whole 1500 is an advance; then an explicit 600
		long allocationId = allocated.at("/allocations/0/id").asLong();
		JsonNode freed = owner.post(PAYMENTS + "/" + advanceId + "/unallocate", body("allocationIds", List.of(allocationId)))
			.body();
		assertThat(dec(freed.at("/unallocated"))).isEqualByComparingTo("1500.00");
		assertThat(paidStatus(owner, i5)).isEqualTo("UNPAID");
		JsonNode explicit = owner.post(PAYMENTS + "/" + advanceId + "/allocate",
				body("allocations", List.of(toInvoice(i5, "600")))).body();
		assertThat(dec(explicit.at("/unallocated"))).isEqualByComparingTo("900.00");
		assertThat(remaining(owner, i5)).isEqualByComparingTo("400.00");
		assertThat(owner.post(PAYMENTS + "/" + advanceId + "/allocate", body("allocations",
				List.of(toInvoice(i5, "500")))).code()).as("400 left on I5").isEqualTo("ALLOCATION_EXCEEDS_REMAINING");

		// a DRAFT allocated 800 to I6 (1000) ... another payment pays 500 of I6 meanwhile → 800 > 500 at validation
		long i6 = invoice(s, c3, e, "1", -2, 28).at("/id").asLong();
		Res draft = owner.post(PAYMENTS, paymentIn(c3, "CASH", "800", "treasuryAccountId", cashBox(s), "allocations",
				List.of(toInvoice(i6, "800"))));
		assertThat(draft.status()).as("%s", draft.body()).isEqualTo(201);
		assertThat(draft.at("/status").asString()).isEqualTo("DRAFT");
		assertThat(draft.at("/counts").asBoolean()).isFalse();
		assertThat(paidStatus(owner, i6)).as("a draft pays nothing").isEqualTo("UNPAID");
		validatedPayment(owner, paymentIn(c3, "CASH", "500", "treasuryAccountId", cashBox(s), "allocations",
				List.of(toInvoice(i6, "500"))));
		Res late = owner.post(PAYMENTS + "/" + draft.id() + "/validate");
		assertThat(late.code()).isEqualTo("ALLOCATION_EXCEEDS_REMAINING");
		assertThat(dec(late.at("/details/remaining"))).isEqualByComparingTo("500.00");
		JsonNode still = owner.get(PAYMENTS + "/" + draft.id()).body();
		assertThat(still.at("/status").asString()).isEqualTo("DRAFT");
		assertThat(still.at("/number").isMissingNode()).as("no number burnt").isTrue();
		// the draft is changed (PUT = whole draft) to 500, validated; then drafts only can be deleted
		Res fixed = owner.putCurrent(PAYMENTS + "/" + draft.id(), paymentIn(c3, "CASH", "500", "treasuryAccountId", cashBox(s),
				"allocations", List.of(toInvoice(i6, "500"))));
		assertThat(fixed.status()).as("%s", fixed.body()).isEqualTo(200);
		assertThat(owner.post(PAYMENTS + "/" + draft.id() + "/validate").status()).isEqualTo(200);
		assertThat(paidStatus(owner, i6)).isEqualTo("PAID");
		assertThat(owner.delete(PAYMENTS + "/" + draft.id()).code()).isEqualTo("NOT_DRAFT");
		Res toDelete = owner.post(PAYMENTS, paymentIn(c3, "CASH", "1", "treasuryAccountId", cashBox(s)));
		assertThat(owner.delete(PAYMENTS + "/" + toDelete.id()).status()).isEqualTo(204);
		assertThat(owner.get(PAYMENTS + "/" + toDelete.id()).status()).isEqualTo(404);
	}

	@Test
	void supplierInvoicePaidStatusAndPaymentOut() {
		Api owner = s.owner();
		long bank = bankAccount(s, "OUT");
		// incoming money first, so the bank balance does not matter for the test
		long f = supplier(s, "FPAY");
		java.util.Map<String, Object> bill = doc("INVOICE", s, List.of(line(e, "2", "1000")), "supplierInvoiceNumber",
				"FV-77", "supplierInvoiceDate", day(-5), "dueDate", day(25), "stampDuty", 0, "paymentMethod", "TERM");
		bill.put("supplierId", f);
		long fv = validated(owner, bill).at("/id").asLong();
		JsonNode detail = owner.get("/api/purchases/documents/" + fv).body();
		assertThat(detail.at("/settlement/status").asString()).isEqualTo("UNPAID");
		assertThat(dec(detail.at("/settlement/remainingTtc"))).isEqualByComparingTo("2000.00");

		// transfer OUT 1200.00 to the supplier → PARTIAL 800 left, the bank goes down by 1200
		JsonNode out = validatedPayment(owner, paymentOut(f, "TRANSFER", "1200", "treasuryAccountId", bank,
				"allocations", List.of(toInvoice(fv, "1200"))));
		assertThat(out.at("/number").asString()).matches("DC-\\d{4}-\\d{5}");
		assertThat(dec(out.at("/movements/0/amount"))).isEqualByComparingTo("-1200.00");
		assertThat(accountBalance(owner, bank)).isEqualByComparingTo("-1200.00");
		JsonNode after = owner.get("/api/purchases/documents/" + fv).body();
		assertThat(after.at("/settlement/status").asString()).isEqualTo("PARTIAL");
		assertThat(dec(after.at("/settlement/remainingTtc"))).isEqualByComparingTo("800.00");
		JsonNode list = owner.get("/api/purchases/documents?docType=INVOICE&supplierId=" + f).body();
		assertThat(list.at("/items/0/paymentStatus").asString()).isEqualTo("PARTIAL");
		// a customer invoice can't be paid OUT, nor a supplier invoice IN
		long cx = customer(s, "CX");
		long ix = invoice(s, cx, e, "1", 0, 30).at("/id").asLong();
		assertThat(owner.post(PAYMENTS, paymentOut(f, "TRANSFER", "10", "allocations", List.of(toInvoice(ix, "10"))))
			.code()).isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post(PAYMENTS, paymentIn(cx, "TRANSFER", "10", "allocations", List.of(toInvoice(fv, "10"))))
			.code()).isEqualTo("INVALID_REFERENCE");
		// method / account rules: cash needs a cash box, a transfer a bank account
		assertThat(owner.post(PAYMENTS, paymentOut(f, "CASH", "10", "treasuryAccountId", bank)).code())
			.isEqualTo("VALIDATION_ERROR");
		assertThat(owner.post(PAYMENTS, paymentOut(f, "TRANSFER", "10", "treasuryAccountId", cashBox(s))).code())
			.isEqualTo("VALIDATION_ERROR");
		Res noAccount = owner.post(PAYMENTS, paymentOut(f, "TRANSFER", "10"));
		assertThat(noAccount.status()).as("a draft may be incomplete").isEqualTo(201);
		Res refused = owner.post(PAYMENTS + "/" + noAccount.id() + "/validate");
		assertThat(refused.code()).isEqualTo("VALIDATION_ERROR");
		assertThat(refused.at("/details/fields/treasuryAccountId").isMissingNode()).isFalse();
		assertThat(owner.post(PAYMENTS, paymentIn(cx, "CASH", "10", "supplierId", f)).code())
			.as("IN with a supplier").isEqualTo("VALIDATION_ERROR");
	}

}
