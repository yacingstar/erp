package dz.erp.backend.purchases;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;

/**
 * Report 15 fixes: the global discount lowers the purchase unit cost, the due date follows the supplier's payment
 * terms, and "below minimum" also lists products that never had stock in a depot.
 */
class PurchaseCostRulesIntegrationTests extends DocumentTestBase {

	/**
	 * The worked example of BLUEPRINT Group 4 (unit cost rule):
	 * <pre>
	 * A 10 x 100.00 = 1000.00, B 30 x 50.00 = 1500.00 → subtotal 2500.00; global discount 5 % = 125.00
	 * discount shares by line total HT: A 125 x 1000/2500 = 50.00, B 75.00
	 * transport 200.00 by value: A 80.00, B 120.00
	 * unit cost A = (1000.00 - 50.00 + 80.00) / 10 = 103.0000 ; B = (1500.00 - 75.00 + 120.00) / 30 = 51.5000
	 * </pre>
	 */
	@Test
	void theGlobalDiscountLowersTheUnitCost() {
		Shop s = shop("Cost Discount");
		long a = product(s, "A", s.tva19());
		long b = product(s, "B", s.tva19());
		Res draft = createDoc(s.owner(), doc("RECEIPT", s, List.of(line(a, "10", "100"), line(b, "30", "50")),
				"globalDiscountPct", 5));
		assertThat(draft.status()).as("%s", draft.body()).isEqualTo(201);
		assertThat(s.owner().post("/api/purchases/documents/" + draft.id() + "/landed-costs",
				body("description", "Transport", "amountHt", 200)).status()).isEqualTo(201);
		JsonNode done = validate(s.owner(), draft.id()).body();
		assertThat(dec(done.at("/totals/globalDiscountAmount"))).isEqualByComparingTo("125.00");
		assertThat(dec(done.at("/totals/totalHt"))).isEqualByComparingTo("2375.00");
		assertThat(dec(done.at("/lines/0/unitCost"))).isEqualByComparingTo("103.0000");
		assertThat(dec(done.at("/lines/1/unitCost"))).isEqualByComparingTo("51.5000");
		assertThat(cmup(a)).isEqualByComparingTo("103.0000");
		assertThat(cmup(b)).isEqualByComparingTo("51.5000");
	}

	@Test
	void theDiscountSpreadIsToTheCentAndAddsUp() {
		// 33.33 + 33.33 + 33.34 = 100.00; 10 % = 10.00; exact shares 3.333 / 3.333 / 3.334 → 3.33 + 3.33 + 3.34
		// (the missing cent goes to the largest remainder) → net 30.00 each → unit cost 30.0000 each
		Shop s = shop("Cost Cents");
		long x = product(s, "X", s.tva19());
		long y = product(s, "Y", s.tva9());
		long z = product(s, "Z", s.tva0());
		JsonNode done = validated(s.owner(), doc("RECEIPT", s, List.of(line(x, "1", "33.33"), line(y, "1", "33.33"),
				line(z, "1", "33.34")), "globalDiscountPct", 10));
		for (int i = 0; i < 3; i++) {
			assertThat(dec(done.at("/lines/" + i + "/unitCost"))).isEqualByComparingTo("30.0000");
		}
	}

	@Test
	void anIfuCompanyPaysTvaOnTheDiscountedLine() {
		// 10 x 100.00 = 1000.00, 5 % → net 950.00, TVA 19 % of the net = 180.50 → (950.00 + 180.50) / 10 = 113.0500
		Shop s = shop("Cost IFU Discount");
		db.sql("UPDATE company SET tax_regime = 'IFU' WHERE id = ?").param(s.companyId()).update();
		long a = product(s, "A", s.tva19());
		JsonNode done = validated(s.owner(), doc("RECEIPT", s, List.of(line(a, "10", "100")), "globalDiscountPct", 5));
		assertThat(dec(done.at("/lines/0/unitCost"))).isEqualByComparingTo("113.0500");
	}

	@Test
	void theDueDateFollowsTheSupplierPaymentTerms() {
		Shop s = shop("Due Date");
		long p = product(s, "P", s.tva19());
		Res supplier = s.owner().post("/api/masterdata/suppliers", body("code", "F30", "name", "Fournisseur 30 jours",
				"paymentTermsDays", 30));
		assertThat(supplier.status()).isEqualTo(201);

		JsonNode computed = createDoc(s.owner(), body("docType", "ORDER", "supplierId", supplier.id(), "depotId",
				s.depotId(), "docDate", "2026-03-01", "lines", List.of(line(p, "1", "1")))).body();
		assertThat(computed.at("/dueDate").asString()).as("2026-03-01 + 30 days").isEqualTo("2026-03-31");

		JsonNode typed = createDoc(s.owner(), body("docType", "ORDER", "supplierId", supplier.id(), "depotId",
				s.depotId(), "docDate", "2026-03-01", "dueDate", "2026-04-15", "lines", List.of(line(p, "1", "1"))))
			.body();
		assertThat(typed.at("/dueDate").asString()).as("a typed due date is kept").isEqualTo("2026-04-15");

		JsonNode noTerms = createDoc(s.owner(), doc("ORDER", s, List.of(line(p, "1", "1")), "docDate", "2026-03-01"))
			.body();
		assertThat(noTerms.at("/dueDate").asString()).as("0 days: due on the document date").isEqualTo("2026-03-01");
	}

	@Test
	void belowMinimumAlsoListsProductsWithoutAnyStockRow() {
		Shop s = shop("Below Min Missing");
		long d2 = s.owner().post("/api/settings/depots", body("code", "D2", "name", "Dépôt 2")).id();
		long never = productWithMin(s, "NEVER", "5");
		long low = productWithMin(s, "LOW", "5");
		long enough = productWithMin(s, "ENOUGH", "5");
		productWithMin(s, "NOMIN", "0");
		long archived = productWithMin(s, "OLD", "5");
		assertThat(s.owner().post("/api/masterdata/products/" + archived + "/archive").status()).isEqualTo(200);
		receipt(s, line(low, "2", "10"), line(enough, "8", "10"));

		// depot PRIN: LOW (2 < 5) and NEVER (no row: 0 < 5); not ENOUGH, NOMIN (no minimum), OLD (archived)
		JsonNode prin = s.owner().get("/api/stock/levels?belowMin=true&depotId=" + s.depotId()).body();
		assertThat(prin.at("/totalItems").asInt()).isEqualTo(2);
		assertThat(prin.at("/items/0/productCode").asString()).isEqualTo("LOW");
		assertThat(prin.at("/items/1/productCode").asString()).isEqualTo("NEVER");
		assertThat(prin.at("/items/1/productId").asLong()).isEqualTo(never);
		assertThat(dec(prin.at("/items/1/quantity"))).isEqualByComparingTo("0");
		assertThat(prin.at("/items/1/belowMin").asBoolean()).isTrue();
		assertThat(prin.at("/items/1/lots").size()).isZero();

		// no depot filter: every active depot; in D2 nothing was ever received → LOW, ENOUGH, NEVER are all missing
		JsonNode all = s.owner().get("/api/stock/levels?belowMin=true").body();
		assertThat(all.at("/totalItems").asInt()).isEqualTo(5);
		JsonNode d2Only = s.owner().get("/api/stock/levels?belowMin=true&depotId=" + d2).body();
		assertThat(d2Only.at("/totalItems").asInt()).isEqualTo(3);
		assertThat(d2Only.at("/items/0/depotCode").asString()).isEqualTo("D2");

		// without belowMin nothing changes: only real stock rows
		assertThat(s.owner().get("/api/stock/levels?depotId=" + s.depotId()).at("/totalItems").asInt()).isEqualTo(2);
	}

	private long productWithMin(Shop s, String code, String minStock) {
		Res res = s.owner().post("/api/masterdata/products", body("code", code, "nameFr", "Produit " + code,
				"baseUnitId", s.unitId(), "taxRateId", s.tva19(), "minStock", d(minStock)));
		assertThat(res.status()).as("%s", res.body()).isEqualTo(201);
		return res.id();
	}

}
