package dz.erp.backend.purchases;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;

/** Orders, receptions, invoices: the document paths of BLUEPRINT Group 4. */
class PurchaseFlowIntegrationTests extends DocumentTestBase {

	private static List<String> numbers(JsonNode list) {
		List<String> numbers = new ArrayList<>();
		list.forEach(n -> numbers.add(n.get("number").asString()));
		return numbers;
	}

	@Test
	void orderPartialReceptionsInvoiceGroupingAndGuards() {
		Shop s = shop("Flow Order");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		long b = product(s, "B", s.tva9());
		long carton = owner.post("/api/masterdata/products/" + b + "/packagings", body("name", "Carton de 6",
				"qtyPerPackage", 6)).id();

		// ---------- order: A 10 pieces, B 5 cartons (= 30 pieces) ----------
		Map<String, Object> cartonLine = line(b, "5", "300");
		cartonLine.put("packagingId", carton);
		JsonNode order = validated(owner, doc("ORDER", s, List.of(line(a, "10", "100"), cartonLine)));
		long orderId = order.at("/id").asLong();
		assertThat(order.at("/number").asString()).matches("BC-\\d{4}-00001");
		assertThat(order.at("/movesStock").asBoolean()).isFalse();
		assertThat(order.at("/receptionStatus").asString()).isEqualTo("NOT_RECEIVED");
		assertThat(dec(order.at("/lines/1/qtyBase"))).isEqualByComparingTo("30");
		long orderLineA = order.at("/lines/0/id").asLong();
		long orderLineB = order.at("/lines/1/id").asLong();
		assertThat(stock(s.depotId(), a)).as("an order never moves stock").isEqualByComparingTo("0");

		// ---------- reception 1: A 4, B 2 cartons ----------
		JsonNode r1 = validated(owner, doc("RECEIPT", s, List.of(body("sourceLineId", orderLineA, "quantity", 4),
				body("sourceLineId", orderLineB, "quantity", 2)), "sourceDocumentId", orderId));
		assertThat(r1.at("/sourceDocumentNumber").asString()).isEqualTo(order.at("/number").asString());
		assertThat(dec(r1.at("/lines/1/qtyBase"))).as("2 cartons x 6").isEqualByComparingTo("12");
		assertThat(dec(r1.at("/lines/1/unitPriceHt"))).as("price of the order line").isEqualByComparingTo("300");
		assertThat(dec(r1.at("/lines/1/unitCost"))).as("600 / 12 pieces").isEqualByComparingTo("50");
		assertThat(stock(s.depotId(), b)).isEqualByComparingTo("12");

		JsonNode orderNow = owner.get("/api/purchases/documents/" + orderId).body();
		assertThat(orderNow.at("/receptionStatus").asString()).isEqualTo("PARTIALLY_RECEIVED");
		assertThat(dec(orderNow.at("/lines/0/receivedQtyBase"))).isEqualByComparingTo("4");
		assertThat(dec(orderNow.at("/lines/0/remainingQtyBase"))).isEqualByComparingTo("6");
		assertThat(dec(orderNow.at("/lines/1/remainingQtyBase"))).isEqualByComparingTo("18");
		assertThat(owner.get("/api/purchases/documents?docType=ORDER").at("/items/0/receptionStatus").asString())
			.isEqualTo("PARTIALLY_RECEIVED");

		// can't receive more than the remaining (6 of A)
		Res tooMuch = createDoc(owner, doc("RECEIPT", s, List.of(body("sourceLineId", orderLineA, "quantity", 7)),
				"sourceDocumentId", orderId));
		assertThat(tooMuch.status()).isEqualTo(409);
		assertThat(tooMuch.code()).isEqualTo("QUANTITY_EXCEEDS_REMAINING");
		assertThat(dec(tooMuch.at("/details/remainingQtyBase"))).isEqualByComparingTo("6");
		// a line of another order / document can't be used
		assertThat(createDoc(owner, doc("RECEIPT", s, List.of(body("sourceLineId", r1.at("/lines/0/id").asLong(),
				"quantity", 1)), "sourceDocumentId", orderId)).code()).isEqualTo("INVALID_REFERENCE");

		// two drafts for the same remaining: the second VALIDATION is refused
		long draftX = createDoc(owner, doc("RECEIPT", s, List.of(body("sourceLineId", orderLineA, "quantity", 6),
				body("sourceLineId", orderLineB, "quantity", 3)), "sourceDocumentId", orderId)).id();
		long draftY = createDoc(owner, doc("RECEIPT", s, List.of(body("sourceLineId", orderLineA, "quantity", 6)),
				"sourceDocumentId", orderId)).id();
		JsonNode r2 = validate(owner, draftX).body();
		assertThat(validate(owner, draftY).code()).isEqualTo("QUANTITY_EXCEEDS_REMAINING");
		assertThat(owner.get("/api/purchases/documents/" + orderId).at("/receptionStatus").asString())
			.isEqualTo("FULLY_RECEIVED");
		assertThat(owner.delete("/api/purchases/documents/" + draftY).status()).as("a draft can be deleted").isEqualTo(204);
		assertThat(owner.get("/api/purchases/documents/" + draftY).status()).isEqualTo(404);
		assertThat(owner.delete("/api/purchases/documents/" + orderId).code()).isEqualTo("NOT_DRAFT");

		// ---------- receptions not invoiced ----------
		long r1Id = r1.at("/id").asLong();
		long r2Id = r2.at("/id").asLong();
		assertThat(numbers(owner.get("/api/purchases/receipts/not-invoiced?supplierId=" + s.supplierId()).body()))
			.containsExactly(r1.at("/number").asString(), r2.at("/number").asString());

		// ---------- one invoice for both receptions ----------
		Res bad = createDoc(owner, doc("INVOICE", s, List.of(line(a, "1", "1")), "receiptIds", List.of(r1Id)));
		assertThat(bad.code()).as("lines come from the receptions").isEqualTo("VALIDATION_ERROR");
		Res invoiceDraft = createDoc(owner, doc("INVOICE", s, List.of(), "receiptIds", List.of(r1Id, r2Id)));
		assertThat(invoiceDraft.status()).as("%s", invoiceDraft.body()).isEqualTo(201);
		assertThat(invoiceDraft.at("/movesStock").asBoolean()).isFalse();
		assertThat(invoiceDraft.at("/lines").size()).as("2 + 2 lines copied").isEqualTo(4);
		// A: 4 x 100 + 6 x 100 = 1000 (19 %), B: 2 x 300 + 3 x 300 = 1500 (9 %) → HT 2500, TVA 190 + 135 → 2825
		assertThat(dec(invoiceDraft.at("/totals/totalTtc"))).isEqualByComparingTo("2825.00");
		assertThat(validate(owner, invoiceDraft.id()).code()).as("supplier invoice number required").isEqualTo("VALIDATION_ERROR");

		// the same receptions can't go on a second invoice, even while the first is a draft
		Res second = createDoc(owner, doc("INVOICE", s, List.of(), "receiptIds", List.of(r1Id)));
		assertThat(second.status()).isEqualTo(409);
		assertThat(second.code()).isEqualTo("RECEIPT_ALREADY_INVOICED");
		assertThat(owner.get("/api/purchases/receipts/not-invoiced?supplierId=" + s.supplierId()).body().size()).isZero();

		Res updated = owner.putCurrent("/api/purchases/documents/" + invoiceDraft.id(), doc("INVOICE", s, List.of(),
				"receiptIds", List.of(r1Id, r2Id), "supplierInvoiceNumber", "FV-2026-118", "supplierInvoiceDate",
				"2026-11-12", "stampDuty", 0));
		assertThat(updated.status()).isEqualTo(200);
		JsonNode invoice = validate(owner, invoiceDraft.id()).body();
		assertThat(invoice.at("/status").asString()).isEqualTo("VALIDATED");
		assertThat(invoice.at("/number").asString()).matches("FF-\\d{4}-00001");
		assertThat(invoice.at("/receipts").size()).isEqualTo(2);
		assertThat(stock(s.depotId(), a)).as("an invoice from receptions moves nothing").isEqualByComparingTo("10");
		assertThat(owner.get("/api/purchases/documents/" + r1Id).at("/invoicedBy/number").asString())
			.isEqualTo(invoice.at("/number").asString());

		// ---------- guards ----------
		assertThat(owner.post("/api/purchases/documents/" + r1Id + "/cancel", body("reason", "x")).code())
			.isEqualTo("RECEIPT_INVOICED");
		assertThat(owner.post("/api/purchases/documents/" + orderId + "/cancel", body("reason", "x")).code())
			.isEqualTo("ORDER_HAS_RECEIPTS");
		assertThat(owner.post("/api/purchases/documents/" + invoiceDraft.id() + "/cancel", body("reason", "x")).code())
			.isEqualTo("NOT_CANCELLABLE");
		assertThat(validate(owner, invoiceDraft.id()).code()).isEqualTo("NOT_DRAFT");
	}

	@Test
	void aDirectInvoiceMovesStockAndTheSupplierBillIsUnique() {
		Shop s = shop("Flow Direct Invoice");
		Api owner = s.owner();
		long c = product(s, "C", s.tva19());
		// 10 x 50 = 500 HT, TVA 95, stamp 25 typed from the bill → 620
		JsonNode invoice = validated(owner, doc("INVOICE", s, List.of(line(c, "10", "50")), "supplierInvoiceNumber",
				"BILL-1", "supplierInvoiceDate", "2026-11-03", "stampDuty", 25, "paymentMethod", "CASH"));
		assertThat(invoice.at("/movesStock").asBoolean()).isTrue();
		assertThat(dec(invoice.at("/totals/stampDuty"))).isEqualByComparingTo("25");
		assertThat(dec(invoice.at("/totals/totalTtc"))).isEqualByComparingTo("620.00");
		assertThat(stock(s.depotId(), c)).isEqualByComparingTo("10");
		assertThat(cmup(c)).isEqualByComparingTo("50");
		assertThat(db.sql("SELECT move_type FROM stock_move WHERE product_id = ?").param(c).query(String.class).single())
			.isEqualTo("PURCHASE_IN");

		Res duplicate = createDoc(owner, doc("INVOICE", s, List.of(line(c, "1", "50")), "supplierInvoiceNumber", "BILL-1"));
		assertThat(duplicate.status()).isEqualTo(409);
		assertThat(duplicate.code()).isEqualTo("DUPLICATE_SUPPLIER_INVOICE");
		long other = supplier(s, "F2");
		Map<String, Object> otherSupplier = doc("INVOICE", s, List.of(line(c, "1", "50")), "supplierInvoiceNumber", "BILL-1");
		otherSupplier.put("supplierId", other);
		assertThat(createDoc(owner, otherSupplier).status()).as("same number, other supplier").isEqualTo(201);
		assertThat(owner.get("/api/purchases/documents?q=bill-1&docType=INVOICE").at("/totalItems").asInt()).isEqualTo(2);

		// stamp duty only on an invoice; never cancellable
		assertThat(createDoc(owner, doc("RECEIPT", s, List.of(line(c, "1", "1")), "stampDuty", 5)).code())
			.isEqualTo("VALIDATION_ERROR");
		assertThat(owner.post("/api/purchases/documents/" + invoice.at("/id").asLong() + "/cancel", body("reason", "x"))
			.code()).isEqualTo("NOT_CANCELLABLE");
	}

	@Test
	void totalsUseTheSharedCalculatorAndDraftsAreEditable() {
		Shop s = shop("Flow Totals");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		long b = product(s, "B", s.tva9());
		long c = product(s, "C", s.tva0());
		// same numbers as DocumentTotalsTests: 1000 @19, 500 @9, 200 @0, global 10 % → TTC 1741.50
		Res order = createDoc(owner, doc("ORDER", s, List.of(line(a, "1", "1000"), line(b, "1", "500"), line(c, "1", "200")),
				"globalDiscountPct", 10));
		assertThat(dec(order.at("/totals/globalDiscountAmount"))).isEqualByComparingTo("170");
		assertThat(dec(order.at("/totals/totalTva"))).isEqualByComparingTo("211.50");
		assertThat(dec(order.at("/totals/totalTtc"))).isEqualByComparingTo("1741.50");
		assertThat(order.at("/taxes").size()).isEqualTo(3);
		assertThat(dec(order.at("/taxes/2/baseHt"))).isEqualByComparingTo("900");
		assertThat(order.at("/number").isMissingNode()).as("no number for a draft").isTrue();

		// PUT = the whole draft; the TVA rate comes from the product; supplier snapshot taken
		Map<String, Object> discounted = line(a, "3", "33.3333");
		discounted.put("discountPct", 15);
		Res updated = owner.putCurrent("/api/purchases/documents/" + order.id(), doc("ORDER", s, List.of(discounted)));
		assertThat(updated.at("/lines").size()).isEqualTo(1);
		// 3 x 33.3333 x 0.85 = 84.999915 → 85.00; TVA 16.15 → 101.15
		assertThat(dec(updated.at("/lines/0/lineTotalHt"))).isEqualByComparingTo("85.00");
		assertThat(dec(updated.at("/lines/0/taxRatePct"))).isEqualByComparingTo("19");
		assertThat(dec(updated.at("/totals/totalTtc"))).isEqualByComparingTo("101.15");
		assertThat(updated.at("/supplier/name").asString()).isEqualTo("Fournisseur Un");
		assertThat(updated.at("/currency").asString()).isEqualTo("DZD");

		assertThat(owner.putCurrent("/api/purchases/documents/" + order.id(), doc("RECEIPT", s, List.of(line(a, "1", "1"))))
			.code()).as("type can't change").isEqualTo("VALIDATION_ERROR");
		assertThat(createDoc(owner, doc("ORDER", s, List.of(lotLine(a, "1", "1", "L1", null)))).code())
			.as("no lot on an order").isEqualTo("VALIDATION_ERROR");
		assertThat(createDoc(owner, doc("ORDER", s, List.of(line(a, "1", "1")), "supplierId", 999999)).code())
			.isEqualTo("INVALID_REFERENCE");
		assertThat(validate(owner, createDoc(owner, doc("RECEIPT", s, List.of())).id()).code()).isEqualTo("EMPTY_DOCUMENT");
		assertThat(createDoc(owner, doc("CREDIT_NOTE", s, List.of(line(a, "1", "1")))).code())
			.as("a credit note needs its invoice").isEqualTo("VALIDATION_ERROR");
	}

}
