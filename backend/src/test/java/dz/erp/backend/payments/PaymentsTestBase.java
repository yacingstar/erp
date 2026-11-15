package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import tools.jackson.databind.JsonNode;

import dz.erp.backend.sales.SalesTestBase;
import dz.erp.backend.shared.time.AlgeriaTime;

/**
 * Helpers of the payment tests: a product "E" at 0 % TVA (so TTC = HT and the numbers stay round), validated direct
 * invoices "à terme" (no stamp duty) with chosen dates, payment bodies, and short reads (settlement, exposure,
 * treasury balance).
 */
abstract class PaymentsTestBase extends SalesTestBase {

	protected static final String PAYMENTS = "/api/payments/payments";

	protected static LocalDate today() {
		return AlgeriaTime.today();
	}

	protected static String day(int offset) {
		return today().plusDays(offset).toString();
	}

	/** Product E, 0 % TVA, Gros price 1000.00, 1000 pieces in stock at 500. */
	protected long productE(Shop s) {
		long e = product(s, "E", s.tva0());
		price(s, e, "1000");
		stockIn(s, e, "1000", "500");
		return e;
	}

	/**
	 * A validated direct invoice "à terme": qty x 1000.00, TTC = HT (0 % TVA, no stamp duty).
	 *
	 * @param docOffset / dueOffset days from today
	 */
	protected JsonNode invoice(Shop s, long customerId, long product, String qty, int docOffset, int dueOffset) {
		return validatedSale(s.owner(), salesDoc("INVOICE", s, customerId, List.of(sale(product, qty)),
				"paymentMethod", "TERM", "docDate", day(docOffset), "dueDate", day(dueOffset)));
	}

	/** A payment IN body. {@code extra}: more "key", value pairs. */
	protected static Map<String, Object> paymentIn(long customerId, String method, String amount, Object... extra) {
		Map<String, Object> body = body("direction", "IN", "customerId", customerId, "method", method, "amount",
				new BigDecimal(amount));
		body.putAll(body(extra));
		return body;
	}

	protected static Map<String, Object> paymentOut(long supplierId, String method, String amount, Object... extra) {
		Map<String, Object> body = body("direction", "OUT", "supplierId", supplierId, "method", method, "amount",
				new BigDecimal(amount));
		body.putAll(body(extra));
		return body;
	}

	protected static Map<String, Object> toInvoice(long invoiceId, String amount) {
		return body("invoiceId", invoiceId, "amount", new BigDecimal(amount));
	}

	protected static Map<String, Object> toOpening(long openingBalanceId, String amount) {
		return body("openingBalanceId", openingBalanceId, "amount", new BigDecimal(amount));
	}

	/** Creates and validates a payment; fails the test if either step is refused. */
	protected JsonNode validatedPayment(Api api, Map<String, Object> body) {
		Res created = api.post(PAYMENTS, body);
		assertThat(created.status()).as("create payment: %s", created.body()).isEqualTo(201);
		Res validated = api.post(PAYMENTS + "/" + created.id() + "/validate");
		assertThat(validated.status()).as("validate payment: %s", validated.body()).isEqualTo(200);
		return validated.body();
	}

	/** The settlement of a sales invoice (GET detail): creditedTtc, paid, remainingTtc, status. */
	protected JsonNode settlement(Api api, long invoiceId) {
		return api.get(SALES + "/" + invoiceId).at("/settlement");
	}

	protected BigDecimal remaining(Api api, long invoiceId) {
		return dec(settlement(api, invoiceId).at("/remainingTtc"));
	}

	protected String paidStatus(Api api, long invoiceId) {
		return settlement(api, invoiceId).at("/status").asString();
	}

	protected BigDecimal exposureBalance(Api api, long customerId) {
		return dec(api.get("/api/sales/customers/" + customerId + "/exposure").at("/balance"));
	}

	protected BigDecimal accountBalance(Api api, long accountId) {
		return dec(api.get("/api/treasury/accounts/" + accountId).at("/balance"));
	}

	protected long openingBalance(Shop s, String partnerField, long partnerId, String amount, String date) {
		Res res = s.owner().post("/api/payments/opening-balances", body(partnerField, partnerId, "amount",
				new BigDecimal(amount), "balanceDate", date));
		assertThat(res.status()).as("opening balance: %s", res.body()).isEqualTo(201);
		return res.id();
	}

	/** A validated direct supplier invoice: qty x unit price HT of product (0 % TVA), no stamp duty. */
	protected JsonNode supplierInvoice(Shop s, long product, String qty, String price, String number, int docOffset,
			int dueOffset) {
		return validated(s.owner(), doc("INVOICE", s, List.of(line(product, qty, price)), "supplierInvoiceNumber",
				number, "supplierInvoiceDate", day(docOffset), "docDate", day(docOffset), "dueDate", day(dueOffset),
				"stampDuty", 0, "paymentMethod", "TERM"));
	}

}
