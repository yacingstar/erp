package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.platform.access.SystemRole;

/** Counter sale + stamp duty, FEFO lots, permissions, depot access and company isolation. */
class SalesCounterAndAccessIntegrationTests extends SalesTestBase {

	private void bracket(Shop s, String validFrom, String from, String to, String rate, String min) {
		Res res = s.owner().post("/api/settings/stamp-duty-brackets", body("validFrom", validFrom, "amountFrom",
				from == null ? null : d(from), "amountTo", to == null ? null : d(to), "ratePct", d(rate), "minAmount",
				min == null ? null : d(min)));
		assertThat(res.status()).as("bracket: %s", res.body()).isEqualTo(201);
	}

	@Test
	void counterSaleWithStampDutyFromTheLatestBrackets() {
		Shop s = shop("Sales Counter");
		long a = product(s, "A", s.tva19());
		price(s, a, "100");
		stockIn(s, a, "50", "60");
		// older table (2 % on everything), the current one (latest valid_from <= today), and a future one
		bracket(s, "2025-01-01", "0", null, "2", null);
		bracket(s, "2026-01-01", "0", "300", "0", null);
		bracket(s, "2026-01-01", "300", "30000", "1", "5");
		bracket(s, "2026-01-01", "30000", null, "1.5", null);
		bracket(s, "2099-01-01", "0", null, "5", null);
		openCashSession(s, "0");                 // a counter sale paid in cash goes into the open session (report 20)
		bankAccount(s, "BNA1");                  // the card payment below goes to the only bank account
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);

		// 10 x 100 = 1000.00 HT + 190.00 TVA = 1190.00 → bracket 300–30000, 1 % = 11.90 (>= 5.00) → TTC 1201.90
		Res sold = cashier.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "10"))));
		assertThat(sold.status()).as("%s", sold.body()).isEqualTo(201);
		JsonNode invoice = sold.body();
		assertThat(invoice.at("/docType").asString()).isEqualTo("INVOICE");
		assertThat(invoice.at("/status").asString()).isEqualTo("VALIDATED");
		assertThat(invoice.at("/number").asString()).matches("FA-\\d{4}-00001");
		assertThat(invoice.at("/counterSale").asBoolean()).isTrue();
		assertThat(invoice.at("/movesStock").asBoolean()).isTrue();
		assertThat(invoice.at("/paymentMethod").asString()).isEqualTo("CASH");
		assertThat(invoice.at("/customer/id").asLong()).isEqualTo(comptoir(s));
		assertThat(dec(invoice.at("/totals/totalHt"))).isEqualByComparingTo("1000.00");
		assertThat(dec(invoice.at("/totals/totalTva"))).isEqualByComparingTo("190.00");
		assertThat(dec(invoice.at("/totals/stampDuty"))).isEqualByComparingTo("11.90");
		assertThat(dec(invoice.at("/totals/totalTtc"))).isEqualByComparingTo("1201.90");
		assertThat(invoice.at("/stampDutyNoBracket").asBoolean()).isFalse();
		assertThat(invoice.at("/lines/0/unitCost").isMissingNode()).as("cashier: no cost").isTrue();
		assertThat(stock(s.depotId(), a)).isEqualByComparingTo("40");
		assertThat(db.sql("SELECT unit_cost FROM sales_document_line WHERE document_id = ?").param(invoice.at("/id").asLong())
			.query(java.math.BigDecimal.class).single()).as("cost kept for margins").isEqualByComparingTo("60");

		// 3 x 100 = 300 + 57 = 357.00 → 1 % = 3.57 < minimum 5.00 → 5.00, TTC 362.00
		JsonNode min = cashier.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "3"))))
			.body();
		assertThat(dec(min.at("/totals/stampDuty"))).isEqualByComparingTo("5.00");
		assertThat(dec(min.at("/totals/totalTtc"))).isEqualByComparingTo("362.00");
		// 2 x 100 = 200 + 38 = 238.00 → bracket 0–300 at 0 % → 0.00, a bracket did apply
		JsonNode small = cashier.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "2"))))
			.body();
		assertThat(dec(small.at("/totals/stampDuty"))).isEqualByComparingTo("0");
		assertThat(small.at("/stampDutyNoBracket").asBoolean()).isFalse();
		// paid by card: no stamp duty
		JsonNode card = cashier.post("/api/sales/counter", body("depotId", s.depotId(), "paymentMethod", "CARD",
				"lines", List.of(sale(a, "10")))).body();
		assertThat(dec(card.at("/totals/stampDuty"))).isEqualByComparingTo("0");
		assertThat(card.at("/stampDutyNoBracket").isMissingNode()).isTrue();
		// same rules as any sale: the cashier sells at the level price, stock is checked
		assertThat(cashier.post("/api/sales/counter", body("depotId", s.depotId(), "lines",
				List.of(sale(a, "1", "90")))).code()).isEqualTo("PRICE_CHANGE_NOT_ALLOWED");
		assertThat(cashier.post("/api/sales/counter", body("depotId", s.depotId(), "lines",
				List.of(sale(a, "1000")))).code()).isEqualTo("INSUFFICIENT_STOCK");
		// a chosen customer instead of COMPTOIR
		long c1 = customer(s, "C1");
		JsonNode chosen = cashier.post("/api/sales/counter", body("customerId", c1, "depotId", s.depotId(), "lines",
				List.of(sale(a, "1")))).body();
		assertThat(chosen.at("/customer/name").asString()).isEqualTo("Client C1");
		assertThat(s.owner().get(SALES + "?counterSale=true").at("/totalItems").asInt()).isEqualTo(5);

		// a shop without any bracket: stamp duty 0 and the flag for the screen
		Shop bare = shop("Sales Counter Bare");
		long b = product(bare, "B", bare.tva19());
		price(bare, b, "100");
		stockIn(bare, b, "5", "60");
		openCashSession(bare, "0");
		JsonNode none = bare.owner().post("/api/sales/counter", body("depotId", bare.depotId(), "lines",
				List.of(sale(b, "1")))).body();
		assertThat(dec(none.at("/totals/stampDuty"))).isEqualByComparingTo("0");
		assertThat(none.at("/stampDutyNoBracket").asBoolean()).isTrue();
	}

	@Test
	void fefoChoosesTheLotsAndSplitsALine() {
		Shop s = shop("Sales FEFO");
		Api owner = s.owner();
		long p = product(s, "L", s.tva19(), true, true);
		long carton = packaging(s, p, "Carton de 2", "2");
		price(s, p, "10");
		stockInLot(s, p, "5", "4", "L1", "2027-01-31");
		stockInLot(s, p, "10", "4", "L2", "2027-06-30");
		stockInLot(s, p, "4", "4", "OLD", "2025-01-01");     // already expired: never chosen
		long c1 = customer(s, "C1");

		// 8 pieces, no lot: L1 (5, earliest expiry) + L2 (3) → the line is split in two
		JsonNode bl = validatedSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(p, "8"))));
		assertThat(bl.at("/lines").size()).isEqualTo(2);
		assertThat(bl.at("/lines/0/lotNumber").asString()).isEqualTo("L1");
		assertThat(dec(bl.at("/lines/0/qtyBase"))).isEqualByComparingTo("5");
		assertThat(bl.at("/lines/1/lotNumber").asString()).isEqualTo("L2");
		assertThat(dec(bl.at("/lines/1/qtyBase"))).isEqualByComparingTo("3");
		assertThat(bl.at("/lines/1/lineNo").asInt()).isEqualTo(2);
		assertThat(dec(bl.at("/totals/totalHt"))).isEqualByComparingTo("80.00");
		assertThat(stockOfLot(s.depotId(), p, "L1")).isEqualByComparingTo("0");
		assertThat(stockOfLot(s.depotId(), p, "L2")).isEqualByComparingTo("7");
		assertThat(stockOfLot(s.depotId(), p, "OLD")).isEqualByComparingTo("4");

		// the lots endpoint (transfer editor): L2 then the expired one flagged
		JsonNode lots = owner.get("/api/stock/products/" + p + "/lots?depotId=" + s.depotId()).body();
		assertThat(lots.size()).isEqualTo(2);
		assertThat(lots.get(0).at("/lotNumber").asString()).isEqualTo("OLD");
		assertThat(lots.get(0).at("/expired").asBoolean()).isTrue();
		assertThat(lots.get(1).at("/lotNumber").asString()).isEqualTo("L2");
		assertThat(dec(lots.get(1).at("/quantity"))).isEqualByComparingTo("7");

		// 3 cartons (6 pieces), a new lot expiring earlier: L3 3 + L2 3 → 1.5 cartons each, packaging kept
		stockInLot(s, p, "3", "4", "L3", "2026-12-31");
		Map<String, Object> cartons = sale(p, "3");
		cartons.put("packagingId", carton);
		JsonNode split = validatedSale(owner, salesDoc("DELIVERY", s, c1, List.of(cartons)));
		assertThat(split.at("/lines").size()).isEqualTo(2);
		assertThat(split.at("/lines/0/lotNumber").asString()).isEqualTo("L3");
		assertThat(dec(split.at("/lines/0/quantity"))).isEqualByComparingTo("1.5");
		assertThat(split.at("/lines/0/packagingId").asLong()).isEqualTo(carton);
		assertThat(dec(split.at("/lines/1/qtyBase"))).isEqualByComparingTo("3");
		// carton price = 10 x 2 = 20 → 1.5 x 20 x 2 lines = 60.00
		assertThat(dec(split.at("/totals/totalHt"))).isEqualByComparingTo("60.00");

		// a lot typed by the user is kept; more than the non-expired stock: INSUFFICIENT_STOCK with the numbers
		Map<String, Object> typed = sale(p, "1");
		typed.put("lotId", lots.get(1).at("/lotId").asLong());
		JsonNode withLot = validatedSale(owner, salesDoc("DELIVERY", s, c1, List.of(typed)));
		assertThat(withLot.at("/lines/0/lotNumber").asString()).isEqualTo("L2");
		Res tooMuch = validateSale(owner, createSale(owner, salesDoc("DELIVERY", s, c1, List.of(sale(p, "20")))).id());
		assertThat(tooMuch.code()).isEqualTo("INSUFFICIENT_STOCK");
		assertThat(dec(tooMuch.at("/details/availableQuantity"))).isEqualByComparingTo("3");
		assertThat(dec(tooMuch.at("/details/expiredQuantity"))).isEqualByComparingTo("4");
		assertThat(tooMuch.at("/details/field").asString()).isEqualTo("lines[0].lotId");
		// a lot on a proforma is refused, a lot of another product too
		Map<String, Object> proformaLot = sale(p, "1");
		proformaLot.put("lotId", lots.get(1).at("/lotId").asLong());
		assertThat(createSale(owner, salesDoc("PROFORMA", s, c1, List.of(proformaLot))).status()).isEqualTo(400);
	}

	@Test
	void permissionsOfCashierAndCommercial() {
		Shop s = shop("Sales Permissions");
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "20", "100");
		long c1 = customer(s, "C1");
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		Api commercial = login(createUser(s.tenant(), s.companyId(), SystemRole.SALESPERSON), PASSWORD);
		Api keeper = login(createUser(s.tenant(), s.companyId(), SystemRole.WAREHOUSE_KEEPER), PASSWORD);

		// cashier: counter only
		openCashSession(s, "0");
		assertThat(createSale(cashier, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1")))).status()).isEqualTo(403);
		long draft = createSale(s.owner(), salesDoc("DELIVERY", s, c1, List.of(sale(a, "1")))).id();
		assertThat(validateSale(cashier, draft).status()).isEqualTo(403);
		assertThat(cashier.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "1"))))
			.status()).isEqualTo(201);
		assertThat(cashier.get(SALES).status()).isEqualTo(200);

		// commercial: creates, changes and deletes drafts, never validates / cancels / counter / credit notes
		Res created = createSale(commercial, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1"))));
		assertThat(created.status()).isEqualTo(201);
		assertThat(commercial.putCurrent(SALES + "/" + created.id(), salesDoc("DELIVERY", s, c1, List.of(sale(a, "2"))))
			.status()).isEqualTo(200);
		assertThat(validateSale(commercial, created.id()).status()).isEqualTo(403);
		assertThat(commercial.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "1"))))
			.status()).isEqualTo(403);
		JsonNode bl = validatedSale(s.owner(), salesDoc("DELIVERY", s, c1, List.of(sale(a, "1"))));
		assertThat(commercial.post(SALES + "/" + bl.at("/id").asLong() + "/cancel", body("reason", "x")).status())
			.isEqualTo(403);
		JsonNode inv = validatedSale(s.owner(), salesDoc("INVOICE", s, c1, List.of(sale(a, "1")), "paymentMethod", "TERM"));
		assertThat(createSale(commercial, salesDoc("CREDIT_NOTE", s, c1, List.of(sale(a, "1", "1")), "sourceDocumentId",
				inv.at("/id").asLong())).status()).isEqualTo(403);
		assertThat(commercial.delete(SALES + "/" + created.id()).status()).isEqualTo(204);

		// warehouse keeper: reads sales, creates nothing
		assertThat(keeper.get(SALES).status()).isEqualTo(200);
		assertThat(createSale(keeper, salesDoc("PROFORMA", s, c1, List.of(sale(a, "1")))).status()).isEqualTo(403);
	}

	@Test
	void depotAccessAndCompanyIsolation() {
		Shop s = shop("Sales Access");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "20", "100");
		long c1 = customer(s, "C1");
		long d2 = owner.post("/api/settings/depots", body("code", "D2", "name", "Dépôt 2")).id();
		JsonNode pfD2 = validatedSale(owner, body("docType", "PROFORMA", "customerId", c1, "depotId", d2, "lines",
				List.of(sale(a, "1"))));
		long pfD2Id = pfD2.at("/id").asLong();
		long draftD2 = createSale(owner, body("docType", "DELIVERY", "customerId", c1, "depotId", d2, "lines",
				List.of(sale(a, "1")))).id();
		validatedSale(owner, salesDoc("PROFORMA", s, c1, List.of(sale(a, "1"))));

		// ---------- a Commercial limited to PRIN ----------
		Api limited = login(createUser(s.tenant(), s.companyId(), SystemRole.SALESPERSON, s.depotId()), PASSWORD);
		for (Res res : List.of(limited.get(SALES + "/" + pfD2Id), limited.get(SALES + "/" + draftD2),
				limited.putCurrent(SALES + "/" + draftD2, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1")))),
				limited.delete(SALES + "/" + draftD2),
				limited.post(SALES + "/" + pfD2Id + "/convert", body("targetType", "DELIVERY")))) {
			assertThat(res.status()).as("%s", res.body()).isEqualTo(404);
		}
		assertThat(limited.get(SALES).at("/totalItems").asInt()).as("only PRIN documents").isEqualTo(1);
		Res inD2 = createSale(limited, body("docType", "PROFORMA", "customerId", c1, "depotId", d2, "lines",
				List.of(sale(a, "1"))));
		assertThat(inD2.status()).isEqualTo(403);
		assertThat(inD2.code()).isEqualTo("DEPOT_NOT_ACCESSIBLE");
		assertThat(inD2.at("/details/field").asString()).isEqualTo("depotId");
		assertThat(createSale(limited, salesDoc("DELIVERY", s, c1, List.of(), "sourceDocumentId", pfD2Id)).code())
			.as("a D2 proforma as source").isEqualTo("INVALID_REFERENCE");
		assertThat(createSale(limited, salesDoc("DELIVERY", s, c1, List.of(sale(a, "1")))).status()).isEqualTo(201);
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER, s.depotId()), PASSWORD);
		assertThat(cashier.post("/api/sales/counter", body("depotId", d2, "lines", List.of(sale(a, "1")))).code())
			.isEqualTo("DEPOT_NOT_ACCESSIBLE");

		// ---------- a second company of the same tenant ----------
		long company1 = s.companyId();
		long tenant = s.tenant().tenantId();
		long company2 = db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Iso 2 SARL') RETURNING id")
			.param(tenant).query(Long.class).single();
		long depot2 = db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'PRIN', 'Dépôt 2') RETURNING id")
			.params(tenant, company2).query(Long.class).single();
		db.sql("INSERT INTO unit (tenant_id, company_id, code, name_fr) VALUES (?, ?, 'PCS', 'Pièce')")
			.params(tenant, company2).update();
		db.sql("INSERT INTO tax_rate (tenant_id, company_id, code, name, rate) VALUES (?, ?, 'TVA19', 'TVA 19%', 19)")
			.params(tenant, company2).update();
		long level2 = db.sql("""
				INSERT INTO price_level (tenant_id, company_id, name, sort_order, is_default)
				VALUES (?, ?, 'Gros', 1, TRUE) RETURNING id""").params(tenant, company2).query(Long.class).single();
		owner.selectCompany(company2);
		long customer2 = owner.post("/api/masterdata/customers", body("code", "K2", "name", "Client 2")).id();
		long product2 = owner.post("/api/masterdata/products", body("code", "X2", "nameFr", "Produit 2", "baseUnitId",
				idOf("unit", company2, "code", "PCS"), "taxRateId", idOf("tax_rate", company2, "code", "TVA19"))).id();
		owner.putCurrent("/api/masterdata/products/" + product2 + "/prices", body("prices",
				List.of(body("priceLevelId", level2, "packagingId", null, "priceHt", d("10")))));
		long proforma2 = owner.post(SALES, body("docType", "PROFORMA", "customerId", customer2, "depotId", depot2,
				"lines", List.of(sale(product2, "1")))).id();
		assertThat(owner.post(SALES + "/" + proforma2 + "/validate").at("/number").asString())
			.as("company 2 has no series yet: created on demand").matches("PF-\\d{4}-00001");
		long draft2 = owner.post(SALES, body("docType", "PROFORMA", "customerId", customer2, "depotId", depot2,
				"lines", List.of(sale(product2, "1")))).id();

		owner.selectCompany(company1);
		for (Res res : List.of(owner.get(SALES + "/" + proforma2), owner.post(SALES + "/" + draft2 + "/validate"),
				owner.post(SALES + "/" + proforma2 + "/cancel", body("reason", "x")), owner.delete(SALES + "/" + draft2),
				owner.putCurrent(SALES + "/" + draft2, salesDoc("PROFORMA", s, c1, List.of(sale(a, "1")))),
				owner.post(SALES + "/" + proforma2 + "/convert", body("targetType", "DELIVERY")),
				owner.get(SALES + "/" + proforma2 + "/margin"))) {
			assertThat(res.status()).as("%s", res.body()).isEqualTo(404);
			assertThat(res.code()).isEqualTo("NOT_FOUND");
		}
		assertThat(owner.get(SALES + "?customerId=" + customer2).at("/totalItems").asInt()).isZero();
		assertThat(owner.get("/api/sales/deliveries/not-invoiced?customerId=" + customer2).body().size()).isZero();
		assertThat(createSale(owner, salesDoc("PROFORMA", s, customer2, List.of(sale(a, "1")))).code())
			.isEqualTo("INVALID_REFERENCE");
		assertThat(createSale(owner, salesDoc("PROFORMA", s, c1, List.of(sale(product2, "1")))).code())
			.isEqualTo("INVALID_REFERENCE");
		owner.selectCompany(company2);
		assertThat(owner.get(SALES).at("/totalItems").asInt()).isEqualTo(2);
	}

}
