package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.platform.access.SystemRole;

/**
 * The hardening sweep (prompt 24), end to end through the HTTP chain (RLS on):
 * <ul>
 *   <li>item 3: optimistic locking on every form (draft documents, product + price grid, customer, supplier, company):
 *       a PUT with the version read → 200 and version + 1; the same old version again → 409 STALE_VERSION
 *       (currentVersion); no version → 400; a validation also changes the version;</li>
 *   <li>item 4: the audit_log rows (old → new) and the screen « Journal d'audit » (filters, options, permission, tenant
 *       isolation, never a secret); item 9: user_access audit columns;</li>
 *   <li>item 2: the TVA breakdown stored at validation is what the detail, the PDF model, the journals and the TVA summary
 *       show (proved by changing a stored row), and Σ = the totals for EVERY document of the test database;</li>
 *   <li>item 6: closing the remaining quantity of a partly received order;</li>
 *   <li>item 10: the cash journal's cash boxes with reports.finance alone.</li>
 * </ul>
 */
class HardeningSweepIntegrationTests extends PaymentsTestBase {

	// ---------- item 3 ----------

	@Test
	void everyFormIsProtectedByItsVersion() {
		Shop s = shop("Versions");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "100");
		stockIn(s, a, "50", "60");
		long c = customer(s, "V1");
		long bli = owner.post("/api/settings/depots", body("code", "BLI", "name", "Blida")).id();

		stale(owner, SALES, salesDoc("PROFORMA", s, c, List.of(sale(a, "1", "100"))));
		stale(owner, "/api/purchases/documents", doc("ORDER", s, List.of(line(a, "1", "60"))));
		stale(owner, "/api/stock/transfers", body("fromDepotId", s.depotId(), "toDepotId", bli, "lines",
				List.of(body("productId", a, "quantity", 1))));
		stale(owner, "/api/stock/counts", body("kind", "COUNT", "depotId", s.depotId(), "lines",
				List.of(body("productId", a, "countedQty", 50))));
		stale(owner, PAYMENTS, paymentIn(c, "CASH", "100", "treasuryAccountId", cashBox(s)));
		staleUpdate(owner, "/api/masterdata/products/" + a, body("code", "A", "nameFr", "Produit A modifié", "baseUnitId",
				s.unitId(), "taxRateId", s.tva19()));
		staleUpdate(owner, "/api/masterdata/customers/" + c, body("code", "V1", "name", "Client renommé"));
		staleUpdate(owner, "/api/masterdata/suppliers/" + s.supplierId(), body("code", "F1", "name", "Fournisseur renommé"));
		staleUpdate(owner, "/api/settings/company", body("legalName", "Versions SARL", "taxRegime", "NORMAL"));

		// the price grid belongs to the product: saving it needs (and changes) the PRODUCT's version
		long productVersion = owner.get("/api/masterdata/products/" + a).at("/version").asLong();
		Map<String, Object> grid = body("prices", List.of(body("priceLevelId", gros(s), "packagingId", null, "priceHt",
				new BigDecimal("120"))));
		staleUpdate(owner, "/api/masterdata/products/" + a + "/prices", grid);
		Res productStale = owner.put("/api/masterdata/products/" + a, with(body("code", "A", "nameFr", "X", "baseUnitId",
				s.unitId(), "taxRateId", s.tva19()), productVersion));
		assertThat(productStale.code()).as("the form opened before the grid was saved").isEqualTo("STALE_VERSION");

		// a validation changes the version too: a screen still on the draft gets STALE_VERSION, not NOT_DRAFT
		Res draft = owner.post(SALES, salesDoc("DELIVERY", s, c, List.of(sale(a, "1"))));
		long read = draft.at("/version").asLong();
		assertThat(validateSale(owner, draft.id()).status()).isEqualTo(200);
		assertThat(owner.put(SALES + "/" + draft.id(), with(salesDoc("DELIVERY", s, c, List.of(sale(a, "2"))), read))
			.code()).isEqualTo("STALE_VERSION");
		assertThat(owner.putCurrent(SALES + "/" + draft.id(), salesDoc("DELIVERY", s, c, List.of(sale(a, "2")))).code())
			.as("with the current version: the usual answer").isEqualTo("NOT_DRAFT");
	}

	/** Create, then {@link #staleUpdate} on the new row. */
	private void stale(Api api, String base, Map<String, Object> body) {
		Res created = api.post(base, body);
		assertThat(created.status()).as("%s: %s", base, created.body()).isEqualTo(201);
		staleUpdate(api, base + "/" + created.id(), body);
	}

	/** PUT with the version read → 200 (+1); the same old version again → 409; no version → 400. */
	private void staleUpdate(Api api, String url, Map<String, Object> body) {
		long version = api.get(url).at("/version").asLong();
		Res first = api.put(url, with(body, version));
		assertThat(first.status()).as("%s: %s", url, first.body()).isEqualTo(200);
		long next = first.at("/version").asLong();
		assertThat(next).as(url).isGreaterThan(version);
		Res second = api.put(url, with(body, version));
		assertThat(second.status()).as(url).isEqualTo(409);
		assertThat(second.code()).isEqualTo("STALE_VERSION");
		assertThat(second.at("/details/currentVersion").asLong()).isEqualTo(next);
		Res missing = api.put(url, body);
		assertThat(missing.code()).as(url).isEqualTo("VALIDATION_ERROR");
		assertThat(missing.at("/details/fields/version").isMissingNode()).isFalse();
	}

	private static Map<String, Object> with(Map<String, Object> body, long version) {
		Map<String, Object> copy = new LinkedHashMap<>(body);
		copy.put("version", version);
		return copy;
	}

	// ---------- item 4 (+ 9) ----------

	@Test
	void importantChangesWriteAuditRowsShownByTheAuditJournal() {
		Shop s = shop("Audit");
		Api owner = s.owner();
		long tenant = s.tenant().tenantId();
		long a = product(s, "A", s.tva19());
		price(s, a, "100");
		price(s, a, "120");
		assertThat(owner.putCurrent("/api/masterdata/products/" + a, body("code", "A", "nameFr", "Produit A",
				"baseUnitId", s.unitId(), "taxRateId", s.tva9())).status()).isEqualTo(200);
		long c = customer(s, "AU", "creditLimit", 1000);
		assertThat(owner.putCurrent("/api/masterdata/customers/" + c, body("code", "AU", "name", "Client AU",
				"creditLimit", 5000)).status()).isEqualTo(200);
		companySettings(s, "maxDiscountPct", new BigDecimal("7.50"));
		String csv = "Code;Désignation FR;Unité;TVA\nIMP1;Importé 1;PCS;TVA19\nIMP2;Importé 2;PCS;TVA19\n";
		assertThat(owner.upload("/api/masterdata/import/products?mode=commit", "articles.csv",
				csv.getBytes(StandardCharsets.UTF_8)).status()).isEqualTo(200);
		stockIn(s, a, "10", "50");
		JsonNode invoice = validatedSale(owner, salesDoc("INVOICE", s, c, List.of(sale(a, "2")), "paymentMethod", "TERM"));
		JsonNode delivery = validatedSale(owner, salesDoc("DELIVERY", s, c, List.of(sale(a, "1"))));
		assertThat(owner.post(SALES + "/" + delivery.at("/id").asLong() + "/cancel", body("reason", "Erreur client"))
			.status()).isEqualTo(200);
		long session = openCashSession(s, "0");
		JsonNode cashPayment = validatedPayment(owner, paymentIn(c, "CASH", "50", "treasuryAccountId", cashBox(s)));
		assertThat(owner.post(PAYMENTS + "/" + cashPayment.at("/id").asLong() + "/cancel", body("reason", "Doublon"))
			.status()).isEqualTo(200);
		JsonNode cheque = validatedPayment(owner, paymentIn(c, "CHEQUE", "70", "instrumentNumber", "CH-1",
				"instrumentBank", "BNA"));
		assertThat(owner.post(PAYMENTS + "/" + cheque.at("/id").asLong() + "/bounce", body("reason", "Sans provision"))
			.status()).isEqualTo(200);
		validatedPayment(owner, paymentIn(c, "CASH", "20", "treasuryAccountId", cashBox(s)));
		assertThat(owner.post("/api/treasury/cash-sessions/" + session + "/close", body("countedAmount", 15)).status())
			.isEqualTo(200);

		// ---------- the rows, old → new ----------
		JsonNode prices = auditRow(tenant, "PRICE_CHANGE", a, 0);            // newest: 100 -> 120
		assertThat(prices.at("/old/prices/Gros ~1 PCS").decimalValue()).isEqualByComparingTo("100");
		assertThat(prices.at("/new/prices/Gros ~1 PCS").decimalValue()).isEqualByComparingTo("120");
		JsonNode cost = auditRow(tenant, "PRODUCT_COST_FIELDS", a, 0);
		assertThat(cost.at("/old/taxRateId").asLong()).isEqualTo(s.tva19());
		assertThat(cost.at("/new/taxRateId").asLong()).isEqualTo(s.tva9());
		assertThat(cost.at("/new/baseUnitId").isMissingNode()).as("only the fields that changed").isTrue();
		JsonNode credit = auditRow(tenant, "CUSTOMER_CREDIT_TERMS", c, 0);
		assertThat(credit.at("/old/creditLimit").decimalValue()).isEqualByComparingTo("1000");
		assertThat(credit.at("/new/creditLimit").decimalValue()).isEqualByComparingTo("5000");
		JsonNode settings = auditRow(tenant, "COMPANY_SETTINGS", s.companyId(), 0);
		assertThat(settings.at("/new/maxDiscountPct").decimalValue()).isEqualByComparingTo("7.50");
		assertThat(settings.at("/new/legalName").isMissingNode()).isTrue();
		JsonNode imported = auditRow(tenant, "IMPORT_PRODUCTS", s.companyId(), 0);
		assertThat(imported.at("/new/fileName").asString()).isEqualTo("articles.csv");
		assertThat(imported.at("/new/created").asInt()).isEqualTo(2);
		JsonNode validation = auditRow(tenant, "SALES_VALIDATE", invoice.at("/id").asLong(), 0);
		assertThat(validation.at("/new/number").asString()).isEqualTo(invoice.at("/number").asString());
		assertThat(validation.at("/new/totalTtc").decimalValue()).isEqualByComparingTo(dec(invoice.at("/totals/totalTtc")));
		assertThat(auditRow(tenant, "SALES_CANCEL", delivery.at("/id").asLong(), 0).at("/new/cancelReason").asString())
			.isEqualTo("Erreur client");
		assertThat(auditRow(tenant, "PURCHASE_VALIDATE", null, 0).at("/new/docType").asString()).isEqualTo("RECEIPT");
		assertThat(auditRow(tenant, "PAYMENT_CANCEL", cashPayment.at("/id").asLong(), 0).at("/new/amount").decimalValue())
			.isEqualByComparingTo("50");
		assertThat(auditRow(tenant, "PAYMENT_BOUNCE", cheque.at("/id").asLong(), 0).at("/old/instrumentStatus")
			.asString()).isEqualTo("IN_HAND");
		JsonNode closed = auditRow(tenant, "CASH_SESSION_CLOSE", session, 0);
		assertThat(closed.at("/new/expectedAmount").decimalValue()).isEqualByComparingTo("20");
		assertThat(closed.at("/new/difference").decimalValue()).isEqualByComparingTo("-5");
		assertThat(auditRow(tenant, "CASH_SESSION_OPEN", session, 0).at("/new/openingAmount").decimalValue())
			.isEqualByComparingTo("0");
		// never a secret
		assertThat(db.sql("""
				SELECT COUNT(*) FROM audit_log WHERE tenant_id = ?
				   AND (COALESCE(old_values::text, '') || COALESCE(new_values::text, '')) ~* '(password_hash|bcrypt|temporaryPassword|session_id)'""")
			.param(tenant).query(Long.class).single()).isZero();

		// ---------- the screen ----------
		JsonNode page = owner.get("/api/settings/audit?action=PRICE_CHANGE").body();
		assertThat(page.at("/totalItems").asLong()).isEqualTo(2);
		JsonNode newest = page.at("/items/0");
		assertThat(newest.at("/entityType").asString()).isEqualTo("product");
		assertThat(newest.at("/entityId").asLong()).isEqualTo(a);
		assertThat(newest.at("/userName").asString()).isNotBlank();
		assertThat(newest.at("/oldValues/prices").isObject()).isTrue();
		long ownerId = newest.at("/userId").asLong();
		assertThat(owner.get("/api/settings/audit?entityType=customer&entityId=" + c).at("/totalItems").asLong())
			.isEqualTo(1);
		assertThat(owner.get("/api/settings/audit?userId=" + ownerId).at("/totalItems").asLong()).isGreaterThan(10);
		assertThat(owner.get("/api/settings/audit?from=" + day(1) + "&to=" + day(2)).at("/totalItems").asLong())
			.as("nothing tomorrow").isZero();
		assertThat(owner.get("/api/settings/audit?size=3").at("/items").size()).isEqualTo(3);
		JsonNode options = owner.get("/api/settings/audit/options").body();
		assertThat(strings(options.get("actions"))).contains("PRICE_CHANGE", "SALES_VALIDATE", "CASH_SESSION_CLOSE");
		assertThat(strings(options.get("entityTypes"))).contains("product", "payment", "cash_session");
		Api manager = login(createUser(s.tenant(), s.companyId(), SystemRole.MANAGER), PASSWORD);
		assertThat(manager.get("/api/settings/audit").status()).as("platform.audit.view").isEqualTo(200);
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		assertThat(cashier.get("/api/settings/audit").status()).isEqualTo(403);
		Api other = owner(onboard("Audit autre"));
		assertThat(other.get("/api/settings/audit?action=PRICE_CHANGE").at("/totalItems").asLong())
			.as("tenant isolation").isZero();

		// ---------- item 9: user_access has its audit columns, filled with the author ----------
		Res user = owner.post("/api/settings/users", body("fullName", "Accès audité", "phone", nextPhone(), "language",
				"fr", "owner", false));
		assertThat(user.status()).as("%s", user.body()).isEqualTo(201);
		long userId = user.at("/user/id").asLong();
		long role = db.sql("SELECT id FROM role WHERE tenant_id = ? AND system_code = 'CASHIER'").param(tenant)
			.query(Long.class).single();
		assertThat(owner.post("/api/settings/users/" + userId + "/accesses", body("companyId", s.companyId(), "depotId",
				null, "roleId", role)).status()).isEqualTo(201);
		Map<String, Object> access = db.sql("SELECT created_by, updated_by, created_at FROM user_access WHERE user_id = ?")
			.param(userId).query().singleRow();
		assertThat(((Number) access.get("created_by")).longValue()).isEqualTo(ownerId);
		assertThat(((Number) access.get("updated_by")).longValue()).isEqualTo(ownerId);
		assertThat(access.get("created_at")).isNotNull();
	}

	/**
	 * The {@code index}-th newest row of this action (entityId null = any) as {@code {"old": ..., "new": ...}}. A key with
	 * a "/" (« Gros / PCS ») is read with "~1" in a JSON pointer.
	 */
	private JsonNode auditRow(long tenant, String action, Long entityId, int index) {
		List<String> rows = db.sql("""
				SELECT json_build_object('old', old_values, 'new', new_values)::text FROM audit_log
				 WHERE tenant_id = ? AND action = ? AND (CAST(? AS bigint) IS NULL OR entity_id = CAST(? AS bigint))
				 ORDER BY id DESC""")
			.params(tenant, action, entityId, entityId).query(String.class).list();
		assertThat(rows).as("audit rows %s of %s", action, entityId).hasSizeGreaterThan(index);
		return json.readTree(rows.get(index));
	}

	private static List<String> strings(JsonNode array) {
		List<String> out = new ArrayList<>();
		array.forEach(n -> out.add(n.asString()));
		return out;
	}

	// ---------- item 2 ----------

	@Test
	void theStoredTvaBreakdownIsWhatDocumentsJournalsAndTheSummaryShow() {
		Shop s = shop("TVA stockée");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		long b = product(s, "B", s.tva9());
		long z = product(s, "Z", s.tva0());
		for (long p : List.of(a, b, z)) {
			price(s, p, "10");
			stockIn(s, p, "100", "5");
		}
		long c = customer(s, "T1");
		JsonNode invoice = validatedSale(owner, salesDoc("INVOICE", s, c, List.of(sale(a, "3", "33.3333"),
				sale(b, "7", "12.345"), sale(z, "1", "50.01")), "globalDiscountPct", new BigDecimal("2.50"),
				"paymentMethod", "TERM"));
		long id = invoice.at("/id").asLong();
		List<Map<String, Object>> rows = db.sql("""
				SELECT tax_rate_pct, base_ht, tva FROM sales_document_tax WHERE document_id = ? ORDER BY tax_rate_pct""")
			.param(id).query().listOfRows();
		assertThat(rows).hasSize(3);
		BigDecimal base = BigDecimal.ZERO;
		BigDecimal tva = BigDecimal.ZERO;
		for (int i = 0; i < rows.size(); i++) {
			JsonNode shown = invoice.at("/taxes/" + i);
			assertThat(dec(shown.at("/ratePct"))).isEqualByComparingTo((BigDecimal) rows.get(i).get("tax_rate_pct"));
			assertThat(dec(shown.at("/baseHt"))).isEqualByComparingTo((BigDecimal) rows.get(i).get("base_ht"));
			assertThat(dec(shown.at("/tva"))).isEqualByComparingTo((BigDecimal) rows.get(i).get("tva"));
			base = base.add((BigDecimal) rows.get(i).get("base_ht"));
			tva = tva.add((BigDecimal) rows.get(i).get("tva"));
		}
		assertThat(base).isEqualByComparingTo(dec(invoice.at("/totals/totalHt")));
		assertThat(tva).isEqualByComparingTo(dec(invoice.at("/totals/totalTva")));

		// proof that the screens READ the stored rows (never recompute): change a stored TVA (owner role), look again
		String month = day(0).substring(0, 7);
		BigDecimal collectedBefore = dec(owner.get("/api/reports/accounting/vat?month=" + month).at("/collected"));
		db.sql("UPDATE sales_document_tax SET tva = tva + 1 WHERE document_id = ? AND tax_rate_pct = 19").param(id).update();
		try {
			BigDecimal stored19 = (BigDecimal) rows.get(2).get("tva");
			assertThat(dec(owner.get(SALES + "/" + id).at("/taxes/2/tva"))).as("detail (and so the PDF)")
				.isEqualByComparingTo(stored19.add(BigDecimal.ONE));
			assertThat(dec(owner.get("/api/reports/accounting/vat?month=" + month).at("/collected")))
				.as("TVA summary = the sales journal added up").isEqualByComparingTo(collectedBefore.add(BigDecimal.ONE));
		}
		finally {
			db.sql("UPDATE sales_document_tax SET tva = tva - 1 WHERE document_id = ? AND tax_rate_pct = 19").param(id)
				.update();
		}

		// an exempt customer: the bases are stored, the TVA is 0
		long exempt = customer(s, "EXO", "tvaExempt", true);
		long exemptInvoice = validatedSale(owner, salesDoc("INVOICE", s, exempt, List.of(sale(a, "2", "10")),
				"paymentMethod", "TERM")).at("/id").asLong();
		assertThat(db.sql("SELECT base_ht || '/' || tva FROM sales_document_tax WHERE document_id = ?").param(exemptInvoice)
			.query(String.class).single()).isEqualTo("20.00/0.00");
		// a purchase invoice
		long purchase = validated(owner, doc("INVOICE", s, List.of(line(a, "3", "11.1111"), line(b, "2", "7.77")),
				"globalDiscountPct", new BigDecimal("3"), "supplierInvoiceNumber", "TVA-1", "supplierInvoiceDate", day(0),
				"stampDuty", 0, "paymentMethod", "TERM")).at("/id").asLong();
		assertThat(db.sql("SELECT COUNT(*) FROM purchase_document_tax WHERE document_id = ?").param(purchase)
			.query(Long.class).single()).isEqualTo(2);

		// EVERY validated document of the whole test database (all the other tests' too): Σ = the stored totals
		for (String kind : List.of("sales", "purchase")) {
			assertThat(db.sql("""
					SELECT COUNT(*) FROM %1$s_document d
					  LEFT JOIN (SELECT document_id, SUM(base_ht) AS base, SUM(tva) AS tva FROM %1$s_document_tax
					              GROUP BY document_id) t ON t.document_id = d.id
					 WHERE d.status <> 'DRAFT'
					   AND (t.base IS DISTINCT FROM d.total_ht OR t.tva IS DISTINCT FROM d.total_tva)""".formatted(kind))
				.query(Long.class).single()).as(kind).isZero();
			assertThat(db.sql("SELECT COUNT(*) FROM %s_document_tax t JOIN %s_document d ON d.id = t.document_id WHERE d.status = 'DRAFT'"
					.formatted(kind, kind)).query(Long.class).single()).as("drafts have no rows").isZero();
		}
	}

	// ---------- item 6 ----------

	@Test
	void theRemainingQuantityOfAPartlyReceivedOrderIsClosed() {
		Shop s = shop("Commande soldée");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		JsonNode order = validated(owner, doc("ORDER", s, List.of(line(a, "10", "20"))));
		long orderId = order.at("/id").asLong();
		long orderLine = order.at("/lines/0/id").asLong();
		String close = "/api/purchases/documents/" + orderId + "/close";
		assertThat(owner.post(close, body("reason", "Rupture fournisseur")).code())
			.as("nothing received yet: cancel it instead").isEqualTo("ORDER_NOT_PARTLY_RECEIVED");
		validated(owner, doc("RECEIPT", s, List.of(body("sourceLineId", orderLine, "quantity", 4)), "sourceDocumentId",
				orderId));
		Res waiting = createDoc(owner, doc("RECEIPT", s, List.of(body("sourceLineId", orderLine, "quantity", 2)),
				"sourceDocumentId", orderId));
		assertThat(waiting.status()).isEqualTo(201);
		assertThat(owner.post(close, body("reason", " ")).code()).isEqualTo("VALIDATION_ERROR");
		Api storekeeper = login(createUser(s.tenant(), s.companyId(), SystemRole.WAREHOUSE_KEEPER), PASSWORD);
		assertThat(storekeeper.post(close, body("reason", "x")).status()).as("purchases.cancel").isEqualTo(403);

		Res closed = owner.post(close, body("reason", "Rupture fournisseur"));
		assertThat(closed.status()).as("%s", closed.body()).isEqualTo(200);
		assertThat(closed.at("/receptionStatus").asString()).isEqualTo("CLOSED");
		assertThat(closed.at("/status").asString()).as("still validated").isEqualTo("VALIDATED");
		assertThat(closed.at("/closeReason").asString()).isEqualTo("Rupture fournisseur");
		assertThat(dec(closed.at("/lines/0/remainingQtyBase"))).isEqualByComparingTo("0");
		assertThat(dec(closed.at("/lines/0/receivedQtyBase"))).isEqualByComparingTo("4");
		assertThat(owner.get("/api/purchases/documents?docType=ORDER").at("/items/0/receptionStatus").asString())
			.isEqualTo("CLOSED");
		assertThat(owner.post(close, body("reason", "Encore")).code()).isEqualTo("ORDER_CLOSED");
		// no reception any more: a new draft, nor the draft made before the closing
		assertThat(createDoc(owner, doc("RECEIPT", s, List.of(body("sourceLineId", orderLine, "quantity", 1)),
				"sourceDocumentId", orderId)).code()).isEqualTo("ORDER_CLOSED");
		assertThat(validate(owner, waiting.id()).code()).isEqualTo("ORDER_CLOSED");
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("4");
		assertThat(db.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'PURCHASE_ORDER_CLOSE' AND entity_id = ?")
			.param(orderId).query(Long.class).single()).isEqualTo(1);
	}

	// ---------- items 8 and 10 ----------

	@Test
	void settingsViewAndTheCashJournalBoxesNeedOnlyTheirReadPermission() {
		Shop s = shop("Lecture seule");
		Api manager = login(createUser(s.tenant(), s.companyId(), SystemRole.MANAGER), PASSWORD);
		assertThat(manager.get("/api/settings/company").at("/legalName").asString()).isNotBlank();
		assertThat(manager.get("/api/settings/depots").body().size()).isEqualTo(1);
		assertThat(manager.get("/api/settings/stamp-duty-brackets").status()).isEqualTo(200);
		assertThat(manager.putCurrent("/api/settings/company", body("legalName", "x", "taxRegime", "NORMAL")).status())
			.isEqualTo(403);
		assertThat(manager.get("/api/auth/me").body().toString()).contains("platform.settings.view");

		// customRoleUser copies the owner's password hash
		Api finance = login(customRoleUser(s, "Comptable caisse", Set.of("reports.finance")), s.tenant().password());
		JsonNode boxes = finance.get("/api/reports/cash-journal/accounts").body();
		assertThat(boxes.size()).isEqualTo(1);
		assertThat(boxes.at("/0/code").asString()).isEqualTo("CAISSE");
		assertThat(boxes.at("/0/balance").isMissingNode()).as("only what the select needs").isTrue();
		assertThat(finance.get("/api/reports/cash-journal?accountId=" + boxes.at("/0/id").asLong()).status())
			.isEqualTo(200);
		assertThat(finance.get("/api/treasury/accounts").status()).isEqualTo(403);
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		assertThat(cashier.get("/api/reports/cash-journal/accounts").status()).isEqualTo(403);
	}

}
