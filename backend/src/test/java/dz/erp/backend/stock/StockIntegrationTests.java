package dz.erp.backend.stock;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;

/** Lots, FEFO, transfers, inventory counts and the read-only stock views. */
class StockIntegrationTests extends DocumentTestBase {

	private static List<String> texts(JsonNode array, String field) {
		List<String> out = new ArrayList<>();
		array.forEach(n -> out.add(n.get(field).asString()));
		return out;
	}

	@Test
	void lotsAreRequiredForTrackedProductsAndFefoSuggestsEarliestExpiryFirst() {
		Shop s = shop("Stock Lots");
		long lotted = product(s, "LOT", s.tva19(), true, true);
		long plain = product(s, "PLAIN", s.tva19());

		assertThat(createDoc(s.owner(), doc("RECEIPT", s, List.of(line(lotted, "1", "10")))).code()).isEqualTo("LOT_REQUIRED");
		assertThat(createDoc(s.owner(), doc("RECEIPT", s, List.of(lotLine(lotted, "1", "10", "L1", null)))).code())
			.isEqualTo("EXPIRY_REQUIRED");
		assertThat(createDoc(s.owner(), doc("RECEIPT", s, List.of(lotLine(plain, "1", "10", "L1", null)))).code())
			.isEqualTo("LOT_NOT_TRACKED");

		receipt(s, lotLine(lotted, "5", "10", "L-MARS", "2027-03-01"), lotLine(lotted, "4", "10", "L-JANV", "2027-01-15"),
				lotLine(lotted, "2", "10", "L-OLD", "2020-01-01"));
		// typing the same lot again finds it; another expiry for it is refused
		receipt(s, lotLine(lotted, "1", "10", "L-MARS", "2027-03-01"));
		assertThat(db.sql("SELECT COUNT(*) FROM stock_lot WHERE product_id = ?").param(lotted).query(Long.class).single())
			.isEqualTo(3);
		Res mismatch = createDoc(s.owner(), doc("RECEIPT", s, List.of(lotLine(lotted, "1", "10", "L-MARS", "2028-01-01"))));
		assertThat(mismatch.code()).isEqualTo("LOT_EXPIRY_MISMATCH");

		// FEFO for 7: L-JANV (4, earliest) then 3 of L-MARS (6); the expired lot is never proposed
		JsonNode fefo = s.owner().get("/api/stock/fefo?productId=" + lotted + "&depotId=" + s.depotId() + "&quantity=7").body();
		assertThat(texts(fefo.get("lots"), "lotNumber")).containsExactly("L-JANV", "L-MARS");
		assertThat(dec(fefo.at("/lots/0/quantity"))).isEqualByComparingTo("4");
		assertThat(dec(fefo.at("/lots/1/quantity"))).isEqualByComparingTo("3");
		assertThat(dec(fefo.at("/shortfall"))).isEqualByComparingTo("0");
		assertThat(dec(fefo.at("/expiredQuantity"))).isEqualByComparingTo("2");
		JsonNode tooMuch = s.owner().get("/api/stock/fefo?productId=" + lotted + "&depotId=" + s.depotId() + "&quantity=15").body();
		// 4 + 6 available (not expired) → covered 10, shortfall 5
		assertThat(dec(tooMuch.at("/covered"))).isEqualByComparingTo("10");
		assertThat(dec(tooMuch.at("/shortfall"))).isEqualByComparingTo("5");
		assertThat(s.owner().get("/api/stock/fefo?productId=" + plain + "&depotId=" + s.depotId() + "&quantity=1").code())
			.isEqualTo("LOT_NOT_TRACKED");

		// levels list the lots, earliest expiry first
		JsonNode levels = s.owner().get("/api/stock/levels?q=LOT").body();
		assertThat(levels.at("/totalItems").asInt()).isEqualTo(1);
		assertThat(dec(levels.at("/items/0/quantity"))).isEqualByComparingTo("12");
		assertThat(texts(levels.at("/items/0/lots"), "lotNumber")).containsExactly("L-OLD", "L-JANV", "L-MARS");
	}

	@Test
	void transferMovesStockAndCancelReversesIt() {
		Shop s = shop("Stock Transfer");
		long p = product(s, "P1", s.tva19());
		receipt(s, line(p, "10", "100"));
		long bli = s.owner().post("/api/settings/depots", body("code", "BLI", "name", "Dépôt Blida")).id();

		Res same = s.owner().post("/api/stock/transfers", body("fromDepotId", s.depotId(), "toDepotId", s.depotId(),
				"lines", List.of(body("productId", p, "quantity", 1))));
		assertThat(same.code()).isEqualTo("VALIDATION_ERROR");

		// too much: refused, and the number is NOT burnt
		long tooMuch = s.owner().post("/api/stock/transfers", body("fromDepotId", s.depotId(), "toDepotId", bli,
				"lines", List.of(body("productId", p, "quantity", 25)))).id();
		Res refused = s.owner().post("/api/stock/transfers/" + tooMuch + "/validate");
		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.code()).isEqualTo("INSUFFICIENT_STOCK");
		assertThat(dec(refused.at("/details/availableQuantity"))).isEqualByComparingTo("10");
		assertThat(s.owner().get("/api/stock/transfers/" + tooMuch).at("/status").asString()).isEqualTo("DRAFT");

		long t = s.owner().post("/api/stock/transfers", body("fromDepotId", s.depotId(), "toDepotId", bli, "notes",
				"Réassort", "lines", List.of(body("productId", p, "quantity", 4)))).id();
		JsonNode validated = s.owner().post("/api/stock/transfers/" + t + "/validate").body();
		assertThat(validated.at("/number").asString()).as("the failed one gave its number back").matches("TR-\\d{4}-00001");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("6");
		assertThat(stock(bli, p)).isEqualByComparingTo("4");
		assertThat(db.sql("SELECT string_agg(move_type || ':' || quantity || '@' || unit_cost, ',' ORDER BY depot_id) FROM stock_move WHERE transfer_line_id IS NOT NULL AND product_id = ?")
			.param(p).query(String.class).single())
			.as("both legs at the CMUP").isEqualTo("TRANSFER_OUT:-4.000@100.0000,TRANSFER_IN:4.000@100.0000");
		assertThat(cmup(p)).isEqualByComparingTo("100");
		assertThat(s.owner().putCurrent("/api/stock/transfers/" + t, body("fromDepotId", s.depotId(), "toDepotId", bli,
				"lines", List.of())).code()).isEqualTo("NOT_DRAFT");

		// stock card: running balance per depot + the document number
		JsonNode card = s.owner().get("/api/stock/products/" + p + "/card").body();
		assertThat(card.at("/moves/totalItems").asInt()).isEqualTo(3);
		assertThat(dec(card.at("/moves/items/1/balance"))).as("PRIN after the transfer").isEqualByComparingTo("6");
		assertThat(dec(card.at("/moves/items/2/balance"))).as("BLI after the transfer").isEqualByComparingTo("4");
		assertThat(card.at("/moves/items/0/source/documentType").asString()).isEqualTo("PURCHASE_RECEIPT");
		assertThat(card.at("/moves/items/0/source/number").asString()).matches("BR-\\d{4}-00001");
		assertThat(card.at("/moves/items/1/source/number").asString()).isEqualTo(validated.at("/number").asString());

		// cancel: reason required, exact reversals, stock back
		assertThat(s.owner().post("/api/stock/transfers/" + t + "/cancel", body("reason", "")).code()).isEqualTo("VALIDATION_ERROR");
		JsonNode cancelled = s.owner().post("/api/stock/transfers/" + t + "/cancel", body("reason", "Mauvais dépôt")).body();
		assertThat(cancelled.at("/status").asString()).isEqualTo("CANCELLED");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("10");
		assertThat(stock(bli, p)).isEqualByComparingTo("0");
		assertThat(db.sql("SELECT COUNT(*) FROM stock_move WHERE product_id = ? AND reversal_of_move_id IS NOT NULL")
			.param(p).query(Long.class).single()).isEqualTo(2);
		assertThat(s.owner().get("/api/stock/transfers?status=CANCELLED").at("/totalItems").asInt()).isEqualTo(1);
		assertThat(s.owner().delete("/api/stock/transfers/" + tooMuch).status()).isEqualTo(204);
	}

	@Test
	void initialInventorySetsStockAndCmupAndACountCreatesAdjustments() {
		Shop s = shop("Stock Counts");
		long p = product(s, "P1", s.tva19());
		long q = product(s, "P2", s.tva19());

		// ---------- INITIAL: 50 @ 12.5 and 20 @ 3.3333 ----------
		Res initial = s.owner().post("/api/stock/counts", body("kind", "INITIAL", "depotId", s.depotId(), "lines", List.of(
				body("productId", p, "countedQty", 50, "unitCost", 12.5), body("productId", q, "countedQty", 20, "unitCost", 3.3333))));
		assertThat(initial.status()).as("%s", initial.body()).isEqualTo(201);
		assertThat(s.owner().post("/api/stock/counts", body("kind", "INITIAL", "depotId", s.depotId(), "lines",
				List.of(body("productId", p, "countedQty", 1)))).code()).as("cost required").isEqualTo("VALIDATION_ERROR");
		JsonNode v = s.owner().post("/api/stock/counts/" + initial.id() + "/validate").body();
		assertThat(v.at("/number").asString()).matches("INV-\\d{4}-00001");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("50");
		assertThat(cmup(p)).isEqualByComparingTo("12.5");
		assertThat(cmup(q)).isEqualByComparingTo("3.3333");
		assertThat(db.sql("SELECT move_type FROM stock_move WHERE product_id = ?").param(p).query(String.class).single())
			.isEqualTo("INITIAL_IN");

		// ---------- COUNT: P1 found 47 (-3), P2 found 22 (+2) ----------
		Res dup = s.owner().post("/api/stock/counts", body("kind", "COUNT", "depotId", s.depotId(), "lines", List.of(
				body("productId", p, "countedQty", 1), body("productId", p, "countedQty", 2))));
		assertThat(dup.code()).isEqualTo("DUPLICATE_LINE");
		Res count = s.owner().post("/api/stock/counts", body("kind", "COUNT", "depotId", s.depotId(), "lines", List.of(
				body("productId", p, "countedQty", 47, "reason", "Casse"), body("productId", q, "countedQty", 22))));
		assertThat(dec(count.at("/lines/0/expectedQty"))).as("frozen only at validation").isEqualByComparingTo("0");
		JsonNode counted = s.owner().post("/api/stock/counts/" + count.id() + "/validate").body();
		assertThat(dec(counted.at("/lines/0/expectedQty"))).isEqualByComparingTo("50");
		assertThat(dec(counted.at("/lines/0/difference"))).isEqualByComparingTo("-3");
		assertThat(dec(counted.at("/lines/0/unitCost"))).as("the CMUP at validation").isEqualByComparingTo("12.5");
		assertThat(dec(counted.at("/lines/1/difference"))).isEqualByComparingTo("2");
		assertThat(db.sql("SELECT difference FROM inventory_count_line WHERE id = ?").param(counted.at("/lines/0/id").asLong())
			.query(java.math.BigDecimal.class).single()).as("the database computes the same").isEqualByComparingTo("-3");
		assertThat(stock(s.depotId(), p)).isEqualByComparingTo("47");
		assertThat(stock(s.depotId(), q)).isEqualByComparingTo("22");
		assertThat(db.sql("SELECT string_agg(move_type || ':' || quantity || '@' || unit_cost, ',' ORDER BY product_id) FROM stock_move WHERE inventory_line_id IN (SELECT id FROM inventory_count_line WHERE count_id = ?)")
			.param(count.id()).query(String.class).single())
			.isEqualTo("ADJUSTMENT_OUT:-3.000@12.5000,ADJUSTMENT_IN:2.000@3.3333");
		assertThat(cmup(p)).as("adjustments at the CMUP do not change it").isEqualByComparingTo("12.5");
		assertThat(cmup(q)).isEqualByComparingTo("3.3333");
		assertThat(s.owner().post("/api/stock/counts/" + count.id() + "/validate").code()).isEqualTo("NOT_DRAFT");

		// ---------- valuation: 47 x 12.5 = 587.50 ; 22 x 3.3333 = 73.3326 → 73.33 ; total 660.83 ----------
		JsonNode valuation = s.owner().get("/api/stock/valuation").body();
		assertThat(dec(valuation.at("/items/0/value"))).isEqualByComparingTo("587.50");
		assertThat(dec(valuation.at("/items/1/value"))).isEqualByComparingTo("73.33");
		assertThat(dec(valuation.at("/totalValue"))).isEqualByComparingTo("660.83");
	}

	@Test
	void levelsFiltersAndNegativeStockSetting() {
		Shop s = shop("Stock Levels");
		long low = product(s, "LOW", s.tva19());
		long ok = product(s, "OK", s.tva19());
		s.owner().putCurrent("/api/masterdata/products/" + low, body("code", "LOW", "nameFr", "Produit bas", "baseUnitId", s.unitId(),
				"taxRateId", s.tva19(), "minStock", 10));
		receipt(s, line(low, "3", "5"), line(ok, "30", "5"));

		JsonNode all = s.owner().get("/api/stock/levels").body();
		assertThat(texts(all.get("items"), "productCode")).containsExactly("LOW", "OK");
		JsonNode below = s.owner().get("/api/stock/levels?belowMin=true").body();
		assertThat(texts(below.get("items"), "productCode")).containsExactly("LOW");
		assertThat(below.at("/items/0/belowMin").asBoolean()).isTrue();
		assertThat(s.owner().get("/api/stock/levels?q=ok&depotId=" + s.depotId()).at("/totalItems").asInt()).isEqualTo(1);
		assertThat(s.owner().get("/api/stock/levels?page=1&size=1").at("/items/0/productCode").asString()).isEqualTo("OK");
		assertThat(s.owner().get("/api/stock/levels?depotId=999999").code()).isEqualTo("INVALID_REFERENCE");

		// allow_negative_stock: off by default (a transfer of 5 from 3 is refused), on → allowed
		long bli = s.owner().post("/api/settings/depots", body("code", "BLI", "name", "Blida")).id();
		Map<String, Object> transfer = body("fromDepotId", s.depotId(), "toDepotId", bli, "lines",
				List.of(body("productId", low, "quantity", 5)));
		long t1 = s.owner().post("/api/stock/transfers", transfer).id();
		assertThat(s.owner().post("/api/stock/transfers/" + t1 + "/validate").code()).isEqualTo("INSUFFICIENT_STOCK");
		JsonNode company = s.owner().get("/api/settings/company").body();
		assertThat(company.at("/allowNegativeStock").asBoolean()).isFalse();
		Res put = s.owner().putCurrent("/api/settings/company", body("legalName", company.at("/legalName").asString(),
				"taxRegime", "NORMAL", "allowNegativeStock", true));
		assertThat(put.at("/allowNegativeStock").asBoolean()).isTrue();
		assertThat(s.owner().post("/api/stock/transfers/" + t1 + "/validate").status()).isEqualTo(200);
		assertThat(stock(s.depotId(), low)).isEqualByComparingTo("-2");
	}

}
