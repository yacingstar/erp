package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * The fixes of prompt 18 (report 17, "noticed but not fixed"): company tax regime snapshot, a proforma converted only
 * once, a financial credit note limited to the invoice, expired lots refused at validation, proforma prices honoured,
 * the credit note's default depot. (Credit check only on deliveries and direct invoices: SalesControlsIntegrationTests.)
 */
class SalesFixesIntegrationTests extends SalesTestBase {

	private String regimeInDb(long documentId) {
		return db.sql("SELECT company_tax_regime FROM sales_document WHERE id = ?").param(documentId)
			.query(String.class).optional().orElse(null);
	}

	@Test
	void companyTaxRegimeIsCopiedAtValidation() {
		Shop s = shop("Regime Snapshot");
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		long c = customer(s, "C");
		Res draft = createSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(sale(a, "2"))));
		assertThat(regimeInDb(draft.id())).as("a draft follows the current regime").isNull();
		assertThat(validateSale(s.owner(), draft.id()).status()).isEqualTo(200);
		assertThat(regimeInDb(draft.id())).isEqualTo("NORMAL");

		companySettings(s, "taxRegime", "IFU");
		JsonNode ifu = validatedSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(sale(a, "2"))));
		assertThat(regimeInDb(ifu.at("/id").asLong())).isEqualTo("IFU");
		assertThat(dec(ifu.at("/totals/totalTva"))).isEqualByComparingTo("0");
		// the company goes back to NORMAL: each validated document keeps the regime of its validation
		companySettings(s, "taxRegime", "NORMAL");
		JsonNode ifuAgain = s.owner().get(SALES + "/" + ifu.at("/id").asLong()).body();
		assertThat(dec(ifuAgain.at("/taxes/0/tva"))).isEqualByComparingTo("0");
		JsonNode normal = s.owner().get(SALES + "/" + draft.id()).body();
		assertThat(dec(normal.at("/taxes/0/tva"))).isEqualByComparingTo("57.00");
	}

	@Test
	void aProformaIsConvertedOnlyOnceUnlessItsDocumentsAreCancelled() {
		Shop s = shop("Conversion Unique");
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "50", "100");
		long c = customer(s, "C");
		JsonNode pf = validatedSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(sale(a, "2"))));
		long pfId = pf.at("/id").asLong();

		Res first = s.owner().post(SALES + "/" + pfId + "/convert", body("targetType", "DELIVERY"));
		assertThat(first.status()).as("%s", first.body()).isEqualTo(201);
		// a draft made from it already blocks a second conversion, and a document typed by hand with the proforma
		Res again = s.owner().post(SALES + "/" + pfId + "/convert", body("targetType", "INVOICE"));
		assertThat(again.status()).isEqualTo(409);
		assertThat(again.code()).isEqualTo("PROFORMA_ALREADY_CONVERTED");
		assertThat(again.at("/details/proformaId").asLong()).isEqualTo(pfId);
		assertThat(again.at("/details/documents/0/id").asLong()).isEqualTo(first.id());
		assertThat(again.at("/details/documents/0/status").asString()).isEqualTo("DRAFT");
		Res byHand = createSale(s.owner(), salesDoc("DELIVERY", s, c,
				List.of(body("sourceLineId", pf.at("/lines/0/id").asLong(), "quantity", 1)), "sourceDocumentId", pfId));
		assertThat(byHand.code()).isEqualTo("PROFORMA_ALREADY_CONVERTED");
		// the converted draft itself can still be saved again
		Res resaved = s.owner().putCurrent(SALES + "/" + first.id(), salesDoc("DELIVERY", s, c,
				List.of(body("sourceLineId", pf.at("/lines/0/id").asLong(), "quantity", 1)), "sourceDocumentId", pfId));
		assertThat(resaved.status()).as("%s", resaved.body()).isEqualTo(200);

		// deleting the draft frees the proforma; once validated, the delivery blocks it until it is cancelled
		assertThat(s.owner().delete(SALES + "/" + first.id()).status()).isEqualTo(204);
		Res second = s.owner().post(SALES + "/" + pfId + "/convert", body("targetType", "DELIVERY"));
		assertThat(second.status()).isEqualTo(201);
		assertThat(validateSale(s.owner(), second.id()).status()).isEqualTo(200);
		assertThat(s.owner().post(SALES + "/" + pfId + "/convert", body("targetType", "DELIVERY")).code())
			.isEqualTo("PROFORMA_ALREADY_CONVERTED");
		assertThat(s.owner().post(SALES + "/" + second.id() + "/cancel", body("reason", "annulé")).status())
			.isEqualTo(200);
		Res third = s.owner().post(SALES + "/" + pfId + "/convert", body("targetType", "INVOICE"));
		assertThat(third.status()).as("every document made from it is cancelled").isEqualTo(201);

		// at validation (under the proforma's lock), another VALIDATED document made from it is refused: two drafts
		// made at the same moment (simulated: a second draft linked in the database) can't both be validated
		Res fourth = createSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(sale(a, "1"))));
		long pf2 = fourth.id();
		assertThat(validateSale(s.owner(), pf2).status()).isEqualTo(200);
		long blA = s.owner().post(SALES + "/" + pf2 + "/convert", body("targetType", "DELIVERY")).id();
		long blB = createSale(s.owner(), salesDoc("DELIVERY", s, c, List.of(sale(a, "1")))).id();
		db.sql("UPDATE sales_document SET source_document_id = ? WHERE id = ?").params(pf2, blB).update();
		assertThat(validateSale(s.owner(), blA).status()).isEqualTo(200);
		Res refused = validateSale(s.owner(), blB);
		assertThat(refused.code()).isEqualTo("PROFORMA_ALREADY_CONVERTED");
		assertThat(refused.at("/details/documents/0/id").asLong()).isEqualTo(blA);
	}

	@Test
	void aFinancialCreditNoteCantExceedWhatIsLeftOfTheInvoice() {
		Shop s = shop("Avoir Plafond");
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "50", "100");
		long c = customer(s, "C");
		// invoice 2 x 150 + 19 % = 357.00
		JsonNode invoice = validatedSale(s.owner(), salesDoc("INVOICE", s, c, List.of(sale(a, "2")),
				"paymentMethod", "TERM"));
		long invoiceId = invoice.at("/id").asLong();
		assertThat(dec(invoice.at("/totals/totalTtc"))).isEqualByComparingTo("357.00");

		// 2 x 160 = 380.80 > 357.00: refused when saved
		Res tooBig = createSale(s.owner(), salesDoc("CREDIT_NOTE", s, c, List.of(sale(a, "2", "160")),
				"sourceDocumentId", invoiceId));
		assertThat(tooBig.status()).isEqualTo(409);
		assertThat(tooBig.code()).isEqualTo("CREDIT_EXCEEDS_INVOICE");
		assertThat(dec(tooBig.at("/details/invoiceTtc"))).isEqualByComparingTo("357.00");
		assertThat(dec(tooBig.at("/details/creditedTtc"))).isEqualByComparingTo("0");
		assertThat(dec(tooBig.at("/details/remainingTtc"))).isEqualByComparingTo("357.00");
		assertThat(dec(tooBig.at("/details/documentTtc"))).isEqualByComparingTo("380.80");

		// a goods return of 1 (178.50) and a financial one of 1 x 100 (119.00): 357 - 178.50 - 119.00 = 59.50 left
		validatedSale(s.owner(), salesDoc("CREDIT_NOTE", s, c,
				List.of(body("sourceLineId", invoice.at("/lines/0/id").asLong(), "quantity", 1)), "sourceDocumentId",
				invoiceId, "returnsGoods", true));
		Res f1 = createSale(s.owner(), salesDoc("CREDIT_NOTE", s, c, List.of(sale(a, "1", "100")),
				"sourceDocumentId", invoiceId));
		// a second draft of 1 x 60 (71.40) is fine while F1 is a draft (357 - 178.50 = 178.50 left)...
		Res f2 = createSale(s.owner(), salesDoc("CREDIT_NOTE", s, c, List.of(sale(a, "1", "60")),
				"sourceDocumentId", invoiceId));
		assertThat(f2.status()).as("%s", f2.body()).isEqualTo(201);
		assertThat(validateSale(s.owner(), f1.id()).status()).isEqualTo(200);
		// ... but not at validation, once F1 is validated: 71.40 > 59.50
		Res refused = validateSale(s.owner(), f2.id());
		assertThat(refused.code()).isEqualTo("CREDIT_EXCEEDS_INVOICE");
		assertThat(dec(refused.at("/details/creditedTtc"))).isEqualByComparingTo("297.50");
		assertThat(dec(refused.at("/details/remainingTtc"))).isEqualByComparingTo("59.50");
		assertThat(s.owner().get(SALES + "/" + f2.id()).at("/status").asString()).isEqualTo("DRAFT");
		// exactly what is left: accepted (1 x 50 = 59.50)
		Res exact = s.owner().putCurrent(SALES + "/" + f2.id(), salesDoc("CREDIT_NOTE", s, c, List.of(sale(a, "1", "50")),
				"sourceDocumentId", invoiceId));
		assertThat(exact.status()).as("%s", exact.body()).isEqualTo(200);
		assertThat(validateSale(s.owner(), f2.id()).status()).isEqualTo(200);
	}

	@Test
	void expiredLotsAreRefusedAtValidationEvenWhenTyped() {
		Shop s = shop("Lot Perime");
		long p = product(s, "P", s.tva19(), true, true);
		price(s, p, "10");
		stockInLot(s, p, "4", "4", "OLD", "2025-01-01");
		stockInLot(s, p, "5", "4", "L1", "2099-01-31");
		long c = customer(s, "C");
		JsonNode lots = s.owner().get("/api/stock/products/" + p + "/lots?depotId=" + s.depotId()).body();
		long old = -1;
		for (JsonNode lot : lots) {
			if (lot.at("/lotNumber").asString().equals("OLD")) {
				old = lot.at("/lotId").asLong();
			}
		}
		Map<String, Object> line = sale(p, "2");
		line.put("lotId", old);
		Res bl = createSale(s.owner(), salesDoc("DELIVERY", s, c, List.of(line)));
		assertThat(bl.status()).as("saving the draft is allowed").isEqualTo(201);
		Res refused = validateSale(s.owner(), bl.id());
		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.code()).isEqualTo("EXPIRED_LOT");
		assertThat(refused.at("/details/lotNumber").asString()).isEqualTo("OLD");
		assertThat(refused.at("/details/expiryDate").asString()).isEqualTo("2025-01-01");
		assertThat(refused.at("/details/field").asString()).isEqualTo("lines[0].lotId");
		assertThat(refused.at("/details/productCode").asString()).isEqualTo("P");
		assertThat(stockOfLot(s.depotId(), p, "OLD")).as("nothing moved").isEqualByComparingTo("4");
		// a direct invoice too; without a typed lot FEFO takes L1 (never OLD)
		Res invoice = createSale(s.owner(), salesDoc("INVOICE", s, c, List.of(line), "paymentMethod", "TERM"));
		assertThat(validateSale(s.owner(), invoice.id()).code()).isEqualTo("EXPIRED_LOT");
		JsonNode fefo = validatedSale(s.owner(), salesDoc("DELIVERY", s, c, List.of(sale(p, "2"))));
		assertThat(fefo.at("/lines/0/lotNumber").asString()).isEqualTo("L1");
	}

	@Test
	void linesFromAValidatedProformaKeepItsPricesForEveryUser() {
		Shop s = shop("Prix Proforma");
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "50", "100");
		long c = customer(s, "C");
		// the owner promises 140 with 10 % (level price 150, company maximum discount 0)
		Map<String, Object> promised = sale(a, "2", "140");
		promised.put("discountPct", 10);
		JsonNode pf = validatedSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(promised)));
		long pfId = pf.at("/id").asLong();
		long pfLine = pf.at("/lines/0/id").asLong();

		// a Commercial (no sales.price_override) converts it: the proforma price and discount are kept
		Api commercial = login(createUser(s.tenant(), s.companyId(), dz.erp.backend.platform.access.SystemRole.SALESPERSON),
				PASSWORD);
		Res bl = commercial.post(SALES + "/" + pfId + "/convert", body("targetType", "DELIVERY"));
		assertThat(bl.status()).as("%s", bl.body()).isEqualTo(201);
		assertThat(dec(bl.at("/lines/0/unitPriceHt"))).isEqualByComparingTo("140");
		assertThat(dec(bl.at("/lines/0/discountPct"))).isEqualByComparingTo("10");
		// changing the price, or the discount, of that line = the normal rules again
		Map<String, Object> changed = body("sourceLineId", pfLine, "quantity", 2, "unitPriceHt", 141);
		assertThat(commercial.putCurrent(SALES + "/" + bl.id(), salesDoc("DELIVERY", s, c, List.of(changed),
				"sourceDocumentId", pfId)).code()).isEqualTo("PRICE_CHANGE_NOT_ALLOWED");
		Map<String, Object> lessDiscount = body("sourceLineId", pfLine, "quantity", 2, "discountPct", 5);
		assertThat(commercial.putCurrent(SALES + "/" + bl.id(), salesDoc("DELIVERY", s, c, List.of(lessDiscount),
				"sourceDocumentId", pfId)).code()).isEqualTo("PRICE_CHANGE_NOT_ALLOWED");
		Map<String, Object> kept = body("sourceLineId", pfLine, "quantity", 1);
		assertThat(commercial.putCurrent(SALES + "/" + bl.id(), salesDoc("DELIVERY", s, c, List.of(kept),
				"sourceDocumentId", pfId)).status()).isEqualTo(200);
		// the same price typed on a free line (no proforma) is refused
		assertThat(createSale(commercial, salesDoc("DELIVERY", s, c, List.of(promised))).code())
			.isEqualTo("PRICE_CHANGE_NOT_ALLOWED");

		// validated by a user who may validate but not override prices: accepted (1 x 140 x 0.9 = 126.00 HT)
		String validator = customRoleUser(s, "Validateur", Set.of("sales.view", "sales.create", "sales.validate"));
		Res validated = validateSale(login(validator, s.tenant().password()), bl.id());
		assertThat(validated.status()).as("%s", validated.body()).isEqualTo(200);
		assertThat(dec(validated.at("/totals/totalHt"))).isEqualByComparingTo("126.00");
	}

	@Test
	void aCreditNoteTakesTheInvoiceDepotByDefault() {
		Shop s = shop("Avoir Depot");
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "10", "100");
		long c = customer(s, "C");
		JsonNode invoice = validatedSale(s.owner(), salesDoc("INVOICE", s, c, List.of(sale(a, "2")),
				"paymentMethod", "TERM"));
		Map<String, Object> body = body("docType", "CREDIT_NOTE", "customerId", c, "sourceDocumentId",
				invoice.at("/id").asLong(), "returnsGoods", true, "lines",
				List.of(body("sourceLineId", invoice.at("/lines/0/id").asLong(), "quantity", 1)));
		Res cn = createSale(s.owner(), body);
		assertThat(cn.status()).as("%s", cn.body()).isEqualTo(201);
		assertThat(cn.at("/depotId").asLong()).isEqualTo(s.depotId());
		assertThat(validateSale(s.owner(), cn.id()).status()).isEqualTo(200);
		assertThat(stock(s.depotId(), a)).as("the goods came back to the invoice's depot").isEqualByComparingTo("9");
		// any other document still needs its depot
		Res noDepot = createSale(s.owner(), body("docType", "DELIVERY", "customerId", c, "lines",
				List.of(sale(a, "1"))));
		assertThat(noDepot.code()).isEqualTo("VALIDATION_ERROR");
		assertThat(noDepot.at("/details/fields/depotId").asString()).isEqualTo("obligatoire");
	}

}
