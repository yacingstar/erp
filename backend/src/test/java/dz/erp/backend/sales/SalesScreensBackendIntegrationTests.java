package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.PdfDoc;
import dz.erp.backend.platform.access.SystemRole;

/**
 * The backend items of prompt 19 (for the sales screens): capital social and Arabic designations printed (V15), the
 * proforma's global discount honoured, cancelled documents printed with "ANNULÉ", companyTaxRegime in the detail,
 * the credit-limit confirmation for users with sales.credit_override, and the customer exposure endpoint.
 */
class SalesScreensBackendIntegrationTests extends SalesTestBase {

	private PdfDoc pdf(Api api, String url) {
		return PdfDoc.of(api.raw(url));
	}

	private String arabicOfLine(long documentId) {
		return db.sql("SELECT description_ar FROM sales_document_line WHERE document_id = ? ORDER BY line_no")
			.param(documentId).query(String.class).list().getFirst();
	}

	@Test
	void capitalSocialIsKeptBySettingsAndPrinted() {
		Shop s = shop("Capital Social");
		companySettings(s, "capitalSocial", d("1000000"), "documentLanguage", "FR", "maxDiscountPct", d("5"));
		JsonNode settings = s.owner().get("/api/settings/company").body();
		assertThat(dec(settings.at("/capitalSocial"))).isEqualByComparingTo("1000000.00");
		assertThat(dec(settings.at("/maxDiscountPct"))).isEqualByComparingTo("5");

		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		long c = customer(s, "C");
		JsonNode pf = validatedSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(sale(a, "1"))));
		String url = SALES + "/" + pf.at("/id").asLong() + "/pdf";
		assertThat(pdf(s.owner(), url + "?lang=fr").assertPdf().text()).contains("Capital social : 1 000 000,00 DA");
		assertThat(pdf(s.owner(), url + "?lang=ar").assertPdf().text()).contains("1 000 000,00")
			.doesNotContain("Capital social", " DA");

		// PUT = whole object: left out = no capital (not printed any more)
		companySettings(s, "capitalSocial", null);
		assertThat(s.owner().get("/api/settings/company").at("/capitalSocial").isNull()).isTrue();
		assertThat(pdf(s.owner(), url + "?lang=fr").assertPdf().text()).doesNotContain("Capital social");
		// what a salesperson / buyer may read without the settings permission (GET /api/sales/settings)
		companySettings(s, "maxDiscountPct", d("7.5"), "documentLanguage", "BILINGUAL");
		String seller = customRoleUser(s, "Vendeur", Set.of("sales.view"));
		JsonNode salesSettings = login(seller, s.tenant().password()).get("/api/sales/settings").body();
		assertThat(dec(salesSettings.at("/maxDiscountPct"))).isEqualByComparingTo("7.5");
		assertThat(salesSettings.at("/documentLanguage").asString()).isEqualTo("BILINGUAL");
		assertThat(salesSettings.at("/taxRegime").asString()).isEqualTo("NORMAL");
		assertThat(salesSettings.at("/stampDutyBrackets").isArray()).isTrue();
		String buyer = customRoleUser(s, "Acheteur", Set.of("purchases.view"));
		assertThat(login(buyer, s.tenant().password()).get("/api/sales/settings").status()).isEqualTo(200);
		String nobody = customRoleUser(s, "Magasin", Set.of("stock.view"));
		assertThat(login(nobody, s.tenant().password()).get("/api/sales/settings").status()).isEqualTo(403);
		assertThat(login(seller, s.tenant().password()).get("/api/settings/company").status()).isEqualTo(403);

		Res negative = s.owner().putCurrent("/api/settings/company", body("legalName", "X", "taxRegime", "NORMAL",
				"capitalSocial", d("-1")));
		assertThat(negative.code()).isEqualTo("VALIDATION_ERROR");
	}

	@Test
	void arabicDesignationsAreSnapshotsAndPrinted() {
		Shop s = shop("Designation Arabe");
		long a = product(s, "A", s.tva19());
		long b = product(s, "B", s.tva19());
		db.sql("UPDATE product SET name_ar = 'سكر أبيض' WHERE id = ?").param(a).update();
		price(s, a, "150");
		price(s, b, "100");
		stockIn(s, a, "20", "100");
		stockIn(s, b, "20", "60");
		long c = customer(s, "C");

		// saved draft: the current Arabic name; validated: taken again (the name changed in between)
		Res draft = createSale(s.owner(), salesDoc("INVOICE", s, c, List.of(sale(a, "2"), sale(b, "1")),
				"paymentMethod", "TERM"));
		assertThat(arabicOfLine(draft.id())).isEqualTo("سكر أبيض");
		db.sql("UPDATE product SET name_ar = 'سكر أبيض ممتاز' WHERE id = ?").param(a).update();
		JsonNode invoice = validateSale(s.owner(), draft.id()).body();
		assertThat(invoice.at("/lines/0/descriptionAr").asString()).isEqualTo("سكر أبيض ممتاز");
		assertThat(invoice.at("/lines/1/descriptionAr").isMissingNode()).as("no Arabic name: absent").isTrue();
		// after validation the product's name does not change the document
		db.sql("UPDATE product SET name_ar = 'اسم جديد' WHERE id = ?").param(a).update();
		String url = SALES + "/" + draft.id() + "/pdf";
		// (PDFBox extracts Arabic letters in presentation forms, so the Latin text is checked: in Arabic, A's French
		// name is replaced by its Arabic one; B has none and keeps its French name)
		PdfDoc ar = pdf(s.owner(), url + "?lang=ar").assertPdf();
		assertThat(ar.text()).contains("Produit B").doesNotContain("Produit A");
		assertThat(ar.hasArabic()).isTrue();
		PdfDoc fr = pdf(s.owner(), url + "?lang=fr").assertPdf();
		assertThat(fr.text()).contains("Produit A", "Produit B");
		assertThat(fr.hasArabic()).as("no Arabic at all in a French page").isFalse();
		PdfDoc bi = pdf(s.owner(), url + "?lang=bilingual").assertPdf();
		assertThat(bi.text()).contains("Produit A", "Produit B");
		assertThat(bi.hasArabic()).isTrue();

		// a credit note copies the invoice line's snapshot; a purchase order prints the Arabic name too
		JsonNode credit = validatedSale(s.owner(), salesDoc("CREDIT_NOTE", s, c,
				List.of(body("sourceLineId", invoice.at("/lines/0/id").asLong(), "quantity", 1)),
				"sourceDocumentId", draft.id(), "returnsGoods", true));
		assertThat(credit.at("/lines/0/descriptionAr").asString()).isEqualTo("سكر أبيض ممتاز");
		JsonNode order = validated(s.owner(), doc("ORDER", s, List.of(line(a, "5", "90"))));
		assertThat(order.at("/lines/0/descriptionAr").asString()).isEqualTo("اسم جديد");
		assertThat(pdf(s.owner(), "/api/purchases/documents/" + order.at("/id").asLong() + "/pdf?lang=ar").assertPdf()
			.text()).doesNotContain("Produit A");
	}

	@Test
	void proformaGlobalDiscountIsHonouredForAUserWithoutPriceOverride() {
		Shop s = shop("Remise Globale Proforma");
		companySettings(s, "maxDiscountPct", d("5"));
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "50", "100");
		long c = customer(s, "C");
		// the owner promises 8 % (> max 5 %) on the proforma
		JsonNode pf = validatedSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(sale(a, "2")),
				"globalDiscountPct", d("8")));
		long pfId = pf.at("/id").asLong();
		String seller = customRoleUser(s, "Vendeur", Set.of("sales.view", "sales.create", "sales.validate"));
		Api vendeur = login(seller, s.tenant().password());

		Res bl = vendeur.post(SALES + "/" + pfId + "/convert", body("targetType", "DELIVERY"));
		assertThat(bl.status()).as("%s", bl.body()).isEqualTo(201);
		assertThat(dec(bl.at("/totals/globalDiscountPct"))).isEqualByComparingTo("8");
		// changing it = the normal rule again
		Res changed = vendeur.putCurrent(SALES + "/" + bl.id(), salesDoc("DELIVERY", s, c,
				List.of(body("sourceLineId", pf.at("/lines/0/id").asLong(), "quantity", 2)), "sourceDocumentId", pfId,
				"globalDiscountPct", d("9")));
		assertThat(changed.code()).isEqualTo("DISCOUNT_EXCEEDS_MAX");
		assertThat(changed.at("/details/field").asString()).isEqualTo("globalDiscountPct");
		// kept: saved and validated by the Vendeur
		Res kept = vendeur.putCurrent(SALES + "/" + bl.id(), salesDoc("DELIVERY", s, c,
				List.of(body("sourceLineId", pf.at("/lines/0/id").asLong(), "quantity", 2)), "sourceDocumentId", pfId,
				"globalDiscountPct", d("8")));
		assertThat(kept.status()).as("%s", kept.body()).isEqualTo(200);
		Res validated = validateSale(vendeur, bl.id());
		assertThat(validated.status()).as("%s", validated.body()).isEqualTo(200);
		// 2 x 150 = 300.00 - 8 % = 276.00 HT
		assertThat(dec(validated.at("/totals/totalHt"))).isEqualByComparingTo("276.00");
		// a delivery typed without the proforma still has the normal rule
		Res free = createSale(vendeur, salesDoc("DELIVERY", s, c, List.of(sale(a, "1")), "globalDiscountPct", d("8")));
		assertThat(free.code()).isEqualTo("DISCOUNT_EXCEEDS_MAX");
	}

	@Test
	void cancelledDocumentsPrintWithAWatermark() {
		Shop s = shop("Impression Annule");
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "10", "100");
		long c = customer(s, "C");
		JsonNode bl = validatedSale(s.owner(), salesDoc("DELIVERY", s, c, List.of(sale(a, "1"))));
		long id = bl.at("/id").asLong();
		assertThat(pdf(s.owner(), SALES + "/" + id + "/pdf").assertPdf().text()).doesNotContain("ANNULÉ");
		assertThat(s.owner().post(SALES + "/" + id + "/cancel", body("reason", "erreur")).status()).isEqualTo(200);
		assertThat(pdf(s.owner(), SALES + "/" + id + "/pdf?lang=fr").assertPdf().text())
			.contains("ANNULÉ", "Document annulé", bl.at("/number").asString()).doesNotContain("BROUILLON");
		PdfDoc ar = pdf(s.owner(), SALES + "/" + id + "/pdf?lang=ar").assertPdf();
		assertThat(ar.text()).contains(bl.at("/number").asString()).doesNotContain("ANNULÉ");
		assertThat(ar.hasArabic()).isTrue();

		JsonNode order = validated(s.owner(), doc("ORDER", s, List.of(line(a, "5", "90"))));
		long orderId = order.at("/id").asLong();
		assertThat(s.owner().post("/api/purchases/documents/" + orderId + "/cancel", body("reason", "erreur")).status())
			.isEqualTo(200);
		assertThat(pdf(s.owner(), "/api/purchases/documents/" + orderId + "/pdf").assertPdf().text())
			.contains("ANNULÉ", order.at("/number").asString());
	}

	@Test
	void detailExposesTheCompanyTaxRegime() {
		Shop s = shop("Regime Detail");
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		long c = customer(s, "C");
		Res draft = createSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(sale(a, "1"))));
		assertThat(draft.at("/companyTaxRegime").asString()).isEqualTo("NORMAL");
		assertThat(validateSale(s.owner(), draft.id()).at("/companyTaxRegime").asString()).isEqualTo("NORMAL");
		companySettings(s, "taxRegime", "IFU");
		assertThat(s.owner().get(SALES + "/" + draft.id()).at("/companyTaxRegime").asString())
			.as("validated: the snapshot").isEqualTo("NORMAL");
		Res ifuDraft = createSale(s.owner(), salesDoc("PROFORMA", s, c, List.of(sale(a, "1"))));
		assertThat(ifuDraft.at("/companyTaxRegime").asString()).as("draft: the current regime").isEqualTo("IFU");
	}

	@Test
	void creditOverrideNeedsAConfirmationAndExposureShowsTheNumbers() {
		Shop s = shop("Credit Confirmation");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "100", "100");
		long c = customer(s, "C", "creditLimit", 1000, "paymentTermsDays", 30);
		long tenant = s.tenant().tenantId();
		db.sql("INSERT INTO opening_balance (tenant_id, company_id, customer_id, balance_date, amount) VALUES (?, ?, ?, CURRENT_DATE, 300)")
			.params(tenant, s.companyId(), c).update();

		// exposure before any document: balance 300, nothing open, 700 available
		JsonNode e0 = owner.get("/api/sales/customers/" + c + "/exposure").body();
		assertThat(dec(e0.at("/openingBalance"))).isEqualByComparingTo("300");
		assertThat(dec(e0.at("/balance"))).isEqualByComparingTo("300");
		assertThat(dec(e0.at("/openDeliveries"))).isEqualByComparingTo("0");
		assertThat(dec(e0.at("/creditLimit"))).isEqualByComparingTo("1000");
		assertThat(dec(e0.at("/available"))).isEqualByComparingTo("700");
		assertThat(e0.at("/priceLevelName").asString()).isEqualTo("Gros");
		assertThat(e0.at("/paymentTermsDays").asInt()).isEqualTo(30);

		// BL 2 x 150 + 19 % = 357.00 → exposure 657.00 <= 1000
		JsonNode bl1 = validatedSale(owner, salesDoc("DELIVERY", s, c, List.of(sale(a, "2"))));
		JsonNode e1 = owner.get("/api/sales/customers/" + c + "/exposure").body();
		assertThat(dec(e1.at("/openDeliveries"))).isEqualByComparingTo("357.00");
		assertThat(dec(e1.at("/available"))).isEqualByComparingTo("343.00");

		// BL 3 x 150 + 19 % = 535.50 → 300 + 357 + 535.50 = 1192.50 > 1000
		Res bl2 = createSale(owner, salesDoc("DELIVERY", s, c, List.of(sale(a, "3"))));
		Res confirm = validateSale(owner, bl2.id());
		assertThat(confirm.status()).isEqualTo(409);
		assertThat(confirm.code()).isEqualTo("CREDIT_LIMIT_CONFIRMATION_REQUIRED");
		assertThat(dec(confirm.at("/details/balance"))).isEqualByComparingTo("300");
		assertThat(dec(confirm.at("/details/openDeliveries"))).isEqualByComparingTo("357.00");
		assertThat(dec(confirm.at("/details/document"))).isEqualByComparingTo("535.50");
		assertThat(dec(confirm.at("/details/exposure"))).isEqualByComparingTo("1192.50");
		assertThat(dec(confirm.at("/details/creditLimit"))).isEqualByComparingTo("1000");
		assertThat(dec(confirm.at("/details/excess"))).isEqualByComparingTo("192.50");
		assertThat(owner.get(SALES + "/" + bl2.id()).at("/status").asString()).as("nothing written").isEqualTo("DRAFT");

		// a user without sales.credit_override: refused even with the flag
		String seller = customRoleUser(s, "Vendeur", Set.of("sales.view", "sales.create", "sales.validate"));
		Api vendeur = login(seller, s.tenant().password());
		Res refused = vendeur.post(SALES + "/" + bl2.id() + "/validate", body("acceptCreditLimitOverride", true));
		assertThat(refused.code()).isEqualTo("CREDIT_LIMIT_EXCEEDED");
		assertThat(dec(refused.at("/details/exposure"))).isEqualByComparingTo("1192.50");

		// the owner confirms
		Res ok = owner.post(SALES + "/" + bl2.id() + "/validate", body("acceptCreditLimitOverride", true));
		assertThat(ok.status()).as("%s", ok.body()).isEqualTo(200);
		JsonNode e2 = owner.get("/api/sales/customers/" + c + "/exposure").body();
		assertThat(dec(e2.at("/openDeliveries"))).isEqualByComparingTo("892.50");
		assertThat(dec(e2.at("/available"))).as("over the limit: negative").isEqualByComparingTo("-192.50");

		// invoice of BL1: balance + 357, open deliveries - 357 (same total exposure)
		validatedSale(owner, salesDoc("INVOICE", s, c, List.of(), "deliveryIds", List.of(bl1.at("/id").asLong()),
				"paymentMethod", "TERM"));
		JsonNode e3 = owner.get("/api/sales/customers/" + c + "/exposure").body();
		assertThat(dec(e3.at("/invoices"))).isEqualByComparingTo("357.00");
		assertThat(dec(e3.at("/balance"))).isEqualByComparingTo("657.00");
		assertThat(dec(e3.at("/openDeliveries"))).isEqualByComparingTo("535.50");

		// counter sale "à terme" for this customer: the same confirmation, by the owner (sales.counter +
		// credit_override); paid at once it would not be checked (prompt 21, CashRulesIntegrationTests)
		Res counter = owner.post("/api/sales/counter", body("customerId", c, "depotId", s.depotId(), "paymentMethod",
				"TERM", "lines", List.of(sale(a, "1"))));
		assertThat(counter.code()).isEqualTo("CREDIT_LIMIT_CONFIRMATION_REQUIRED");
		Res counterOk = owner.post("/api/sales/counter", body("customerId", c, "depotId", s.depotId(),
				"paymentMethod", "TERM", "acceptCreditLimitOverride", true, "lines", List.of(sale(a, "1"))));
		assertThat(counterOk.status()).as("%s", counterOk.body()).isEqualTo(201);

		// COMPTOIR: no limit; a cashier (sales.counter) may read it; another company's customer: 404
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		JsonNode comptoir = cashier.get("/api/sales/customers/" + comptoir(s) + "/exposure").body();
		assertThat(comptoir.at("/counterCustomer").asBoolean()).isTrue();
		assertThat(comptoir.at("/creditLimit").isNull()).isTrue();
		assertThat(comptoir.at("/available").isNull()).isTrue();
		Shop other = shop("Credit Autre");
		long otherCustomer = customer(other, "X");
		assertThat(owner.get("/api/sales/customers/" + otherCustomer + "/exposure").status()).isEqualTo(404);
		String buyer = customRoleUser(s, "Acheteur", Set.of("purchases.view"));
		assertThat(login(buyer, s.tenant().password()).get("/api/sales/customers/" + c + "/exposure").status())
			.isEqualTo(403);
	}

}
