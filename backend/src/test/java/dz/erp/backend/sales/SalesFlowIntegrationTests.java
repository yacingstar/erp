package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.shared.time.AlgeriaTime;

/** Proforma → delivery → invoice (grouping) → credit notes; direct invoice; cancel; stock errors (BLUEPRINT Group 3). */
class SalesFlowIntegrationTests extends SalesTestBase {

	@Test
	void proformaDeliveriesGroupedInvoiceAndCreditNotes() {
		Shop s = shop("Sales Flow");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		long b = product(s, "B", s.tva9());
		long carton = packaging(s, b, "Carton de 6", "6");
		price(s, a, "150");
		price(s, b, "80", carton, "450");
		stockIn(s, a, "50", "100");
		stockIn(s, b, "60", "50");
		long c1 = customer(s, "C1", "paymentTermsDays", 30);

		// ---------- proforma: A 10 at the level price 150, B 2 cartons at the carton price 450 ----------
		Map<String, Object> cartons = sale(b, "2");
		cartons.put("packagingId", carton);
		Res draft = createSale(owner, salesDoc("PROFORMA", s, c1, List.of(sale(a, "10"), cartons)));
		assertThat(draft.status()).as("%s", draft.body()).isEqualTo(201);
		assertThat(draft.at("/number").isMissingNode()).as("a draft has no number").isTrue();
		assertThat(LocalDate.parse(draft.at("/dueDate").asString()))
			.as("due date = date + 30 days of the customer").isEqualTo(AlgeriaTime.today().plusDays(30));
		assertThat(dec(draft.at("/lines/0/unitPriceHt"))).as("level price").isEqualByComparingTo("150");
		assertThat(dec(draft.at("/lines/1/unitPriceHt"))).as("carton price").isEqualByComparingTo("450");
		assertThat(dec(draft.at("/lines/1/qtyBase"))).isEqualByComparingTo("12");
		// 1500.00 + 900.00 = 2400.00; TVA 1500 x 19 % = 285.00, 900 x 9 % = 81.00 → 366.00; TTC 2766.00
		assertThat(dec(draft.at("/totals/totalHt"))).isEqualByComparingTo("2400.00");
		assertThat(dec(draft.at("/totals/totalTva"))).isEqualByComparingTo("366.00");
		assertThat(dec(draft.at("/totals/totalTtc"))).isEqualByComparingTo("2766.00");
		JsonNode proforma = validateSale(owner, draft.id()).body();
		assertThat(proforma.at("/number").asString()).matches("PF-\\d{4}-00001");
		assertThat(proforma.at("/customer/name").asString()).as("snapshot").isEqualTo("Client C1");
		assertThat(stock(s.depotId(), a)).as("a proforma never moves stock").isEqualByComparingTo("50");

		// ---------- convert → delivery 1 ----------
		Res converted = owner.post(SALES + "/" + draft.id() + "/convert", body("targetType", "DELIVERY"));
		assertThat(converted.status()).as("%s", converted.body()).isEqualTo(201);
		assertThat(converted.at("/docType").asString()).isEqualTo("DELIVERY");
		assertThat(converted.at("/sourceDocumentNumber").asString()).isEqualTo(proforma.at("/number").asString());
		assertThat(converted.at("/lines/0/sourceLineId").asLong()).isEqualTo(proforma.at("/lines/0/id").asLong());
		assertThat(converted.at("/lines").size()).isEqualTo(2);
		JsonNode bl1 = validateSale(owner, converted.id()).body();
		assertThat(bl1.at("/number").asString()).matches("BL-\\d{4}-00001");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("40");
		assertThat(stock(s.depotId(), b)).isEqualByComparingTo("48");
		assertThat(dec(bl1.at("/lines/0/unitCost"))).as("SALE_OUT at the CMUP, kept on the line").isEqualByComparingTo("100");
		assertThat(dec(bl1.at("/lines/1/unitCost"))).isEqualByComparingTo("50");
		assertThat(owner.get(SALES + "/" + draft.id()).at("/derived/0/number").asString())
			.isEqualTo(bl1.at("/number").asString());
		JsonNode card = owner.get("/api/stock/products/" + a + "/card").body();
		assertThat(card.at("/moves/items/1/moveType").asString()).isEqualTo("SALE_OUT");
		assertThat(card.at("/moves/items/1/source/number").asString()).isEqualTo(bl1.at("/number").asString());

		// ---------- delivery 2: A 5 → 750.00 + 142.50 ----------
		JsonNode bl2 = validatedSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(a, "5"))));
		assertThat(dec(bl2.at("/totals/totalTtc"))).isEqualByComparingTo("892.50");
		JsonNode open = owner.get("/api/sales/deliveries/not-invoiced?customerId=" + c1).body();
		assertThat(open.size()).isEqualTo(2);

		// ---------- one invoice for both deliveries ----------
		Res invoiceDraft = createSale(owner, salesDoc("INVOICE", s, c1, List.of(), "deliveryIds",
				List.of(bl1.at("/id").asLong(), bl2.at("/id").asLong()), "paymentMethod", "TERM"));
		assertThat(invoiceDraft.status()).as("%s", invoiceDraft.body()).isEqualTo(201);
		assertThat(invoiceDraft.at("/movesStock").asBoolean()).isFalse();
		assertThat(invoiceDraft.at("/lines").size()).isEqualTo(3);
		assertThat(invoiceDraft.at("/deliveries").size()).isEqualTo(2);
		// 1500 + 900 + 750 = 3150.00; TVA 285 + 142.50 + 81 = 508.50; TTC 3658.50 (TERM: no stamp duty)
		assertThat(dec(invoiceDraft.at("/totals/totalHt"))).isEqualByComparingTo("3150.00");
		assertThat(dec(invoiceDraft.at("/totals/totalTva"))).isEqualByComparingTo("508.50");
		assertThat(dec(invoiceDraft.at("/totals/totalTtc"))).isEqualByComparingTo("3658.50");
		assertThat(owner.get("/api/sales/deliveries/not-invoiced?customerId=" + c1).body().size())
			.as("on a draft invoice: not offered any more").isZero();
		// a delivery is invoiced only once
		Res twice = createSale(owner, salesDoc("INVOICE", s, c1, List.of(), "deliveryIds",
				List.of(bl1.at("/id").asLong()), "paymentMethod", "TERM"));
		assertThat(twice.status()).isEqualTo(409);
		assertThat(twice.code()).isEqualTo("DELIVERY_ALREADY_INVOICED");
		JsonNode invoice = validateSale(owner, invoiceDraft.id()).body();
		assertThat(invoice.at("/number").asString()).matches("FA-\\d{4}-00001");
		assertThat(stock(s.depotId(), a)).as("stock left with the deliveries, not again").isEqualByComparingTo("35");
		assertThat(owner.get(SALES + "/" + bl1.at("/id").asLong()).at("/invoicedBy/number").asString())
			.isEqualTo(invoice.at("/number").asString());
		// an invoiced delivery can't be cancelled, an invoice never
		assertThat(owner.post(SALES + "/" + bl1.at("/id").asLong() + "/cancel", body("reason", "erreur")).code())
			.isEqualTo("DELIVERY_INVOICED");
		assertThat(owner.post(SALES + "/" + invoice.at("/id").asLong() + "/cancel", body("reason", "erreur")).code())
			.isEqualTo("NOT_CANCELLABLE");

		// ---------- credit note: 3 A come back (at the cost they left with, 100) ----------
		long invoiceId = invoice.at("/id").asLong();
		long invoiceLineA = invoice.at("/lines/0/id").asLong();
		JsonNode cn = validatedSale(owner, salesDoc("CREDIT_NOTE", s, c1,
				List.of(body("sourceLineId", invoiceLineA, "quantity", 3)), "sourceDocumentId", invoiceId,
				"returnsGoods", true));
		assertThat(cn.at("/number").asString()).matches("AV-\\d{4}-00001");
		assertThat(cn.at("/movesStock").asBoolean()).isTrue();
		// 3 x 150 = 450.00 + 85.50
		assertThat(dec(cn.at("/totals/totalTtc"))).isEqualByComparingTo("535.50");
		assertThat(dec(cn.at("/lines/0/unitCost"))).isEqualByComparingTo("100");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("38");
		assertThat(cmup(a)).isEqualByComparingTo("100");
		assertThat(db.sql("SELECT move_type FROM stock_move WHERE sales_line_id = ?").param(cn.at("/lines/0/id").asLong())
			.query(String.class).single()).isEqualTo("SALE_RETURN_IN");
		assertThat(dec(owner.get(SALES + "/" + invoiceId).at("/lines/0/returnedQtyBase"))).isEqualByComparingTo("3");
		// 10 invoiced - 3 returned = 7 left
		Res tooMany = createSale(owner, salesDoc("CREDIT_NOTE", s, c1,
				List.of(body("sourceLineId", invoiceLineA, "quantity", 8)), "sourceDocumentId", invoiceId,
				"returnsGoods", true));
		assertThat(tooMany.code()).isEqualTo("RETURN_EXCEEDS_INVOICED");
		assertThat(dec(tooMany.at("/details/remainingQtyBase"))).isEqualByComparingTo("7");

		// ---------- financial credit note: a price correction of 50.00 HT on one A ----------
		JsonNode financial = validatedSale(owner, salesDoc("CREDIT_NOTE", s, c1, List.of(sale(a, "1", "50")),
				"sourceDocumentId", invoiceId));
		assertThat(financial.at("/movesStock").asBoolean()).isFalse();
		assertThat(dec(financial.at("/totals/totalTtc"))).isEqualByComparingTo("59.50");
		assertThat(stock(s.depotId(), a)).as("no stock for a financial credit note").isEqualByComparingTo("38");
		assertThat(owner.get(SALES + "/" + invoiceId).at("/derived").size()).isEqualTo(2);

		// lists
		assertThat(owner.get(SALES + "?docType=CREDIT_NOTE").at("/totalItems").asInt()).isEqualTo(2);
		assertThat(owner.get(SALES + "?q=C1").at("/totalItems").asInt()).isEqualTo(6);
		assertThat(owner.get(SALES + "?q=" + invoice.at("/number").asString()).at("/items/0/id").asLong())
			.isEqualTo(invoiceId);
	}

	@Test
	void directInvoiceCancelDeliveryAndInsufficientStock() {
		Shop s = shop("Sales Direct");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "50", "100");
		long c1 = customer(s, "C1");

		// direct invoice: moves stock, payment method required to validate
		Res direct = createSale(owner, salesDoc("INVOICE", s, c1, List.of(sale(a, "4"))));
		assertThat(direct.at("/movesStock").asBoolean()).isTrue();
		Res noMethod = validateSale(owner, direct.id());
		assertThat(noMethod.status()).isEqualTo(400);
		assertThat(noMethod.at("/details/fields/paymentMethod").isMissingNode()).isFalse();
		Res withMethod = owner.putCurrent(SALES + "/" + direct.id(), salesDoc("INVOICE", s, c1, List.of(sale(a, "4")),
				"paymentMethod", "CHEQUE"));
		assertThat(withMethod.status()).isEqualTo(200);
		JsonNode invoice = validateSale(owner, direct.id()).body();
		assertThat(invoice.at("/number").asString()).matches("FA-\\d{4}-00001");
		assertThat(dec(invoice.at("/totals/stampDuty"))).as("not CASH: no stamp duty").isEqualByComparingTo("0");
		assertThat(dec(invoice.at("/totals/totalTtc"))).isEqualByComparingTo("714.00");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("46");

		// delivery cancelled: the goods come back, the CMUP does not change; a reason is required
		JsonNode bl = validatedSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(a, "5"))));
		long blId = bl.at("/id").asLong();
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("41");
		assertThat(owner.post(SALES + "/" + blId + "/cancel", body("reason", " ")).status()).isEqualTo(400);
		JsonNode cancelled = owner.post(SALES + "/" + blId + "/cancel", body("reason", "Client absent")).body();
		assertThat(cancelled.at("/status").asString()).isEqualTo("CANCELLED");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("46");
		assertThat(cmup(a)).isEqualByComparingTo("100");
		assertThat(owner.post(SALES + "/" + blId + "/cancel", body("reason", "encore")).code()).isEqualTo("NOT_VALIDATED");

		// INSUFFICIENT_STOCK on a line: nothing written, the number is not burnt
		Res big = createSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1"), sale(a, "1000"))));
		Res refused = validateSale(owner, big.id());
		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.code()).isEqualTo("INSUFFICIENT_STOCK");
		assertThat(refused.at("/details/productId").asLong()).isEqualTo(a);
		assertThat(owner.get(SALES + "/" + big.id()).at("/status").asString()).isEqualTo("DRAFT");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("46");
		JsonNode next = validatedSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1"))));
		assertThat(next.at("/number").asString()).as("BL-…-00001 was used, then cancelled; 00002 not burnt")
			.matches("BL-\\d{4}-00002");

		// drafts: delete, validated documents can't be changed or deleted
		assertThat(owner.delete(SALES + "/" + big.id()).status()).isEqualTo(204);
		assertThat(owner.get(SALES + "/" + big.id()).status()).isEqualTo(404);
		assertThat(owner.delete(SALES + "/" + next.at("/id").asLong()).code()).isEqualTo("NOT_DRAFT");
		assertThat(validateSale(owner, next.at("/id").asLong()).code()).isEqualTo("NOT_DRAFT");
	}

	@Test
	void tvaExemptIfuCustomerAndIfuCompany() {
		Shop s = shop("Sales TVA");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		long normal = customer(s, "N");
		long exempt = customer(s, "EXO", "tvaExempt", true);
		long ifu = customer(s, "IFU", "taxRegime", "IFU");

		// 2 x 150 = 300.00 HT
		JsonNode n = createSale(owner, salesDoc("PROFORMA", s, normal, List.of(sale(a, "2")))).body();
		assertThat(dec(n.at("/totals/totalTva"))).isEqualByComparingTo("57.00");
		assertThat(dec(n.at("/totals/totalTtc"))).isEqualByComparingTo("357.00");
		for (long customer : List.of(exempt, ifu)) {
			JsonNode doc = validatedSale(owner, salesDoc("PROFORMA", s, customer, List.of(sale(a, "2"))));
			assertThat(dec(doc.at("/totals/totalTva"))).isEqualByComparingTo("0");
			assertThat(dec(doc.at("/totals/totalTtc"))).isEqualByComparingTo("300.00");
			assertThat(dec(doc.at("/taxes/0/baseHt"))).isEqualByComparingTo("300.00");
			assertThat(dec(doc.at("/taxes/0/tva"))).isEqualByComparingTo("0");
		}
		assertThat(owner.get(SALES + "/" + n.at("/id").asLong()).at("/customer/tvaExempt").asBoolean()).isFalse();

		// our company under IFU: no TVA for anybody
		companySettings(s, "taxRegime", "IFU");
		JsonNode ifuCompany = validatedSale(owner, salesDoc("PROFORMA", s, normal, List.of(sale(a, "2"))));
		assertThat(dec(ifuCompany.at("/totals/totalTva"))).isEqualByComparingTo("0");
		assertThat(dec(ifuCompany.at("/totals/totalTtc"))).isEqualByComparingTo("300.00");
		// a document validated earlier keeps its TVA (its taxes are shown as computed then)
		companySettings(s, "taxRegime", "NORMAL");
		assertThat(dec(owner.get(SALES + "/" + ifuCompany.at("/id").asLong()).at("/taxes/0/tva")))
			.isEqualByComparingTo("0");
	}

}
