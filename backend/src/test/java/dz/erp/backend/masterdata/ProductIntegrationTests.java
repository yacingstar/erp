package dz.erp.backend.masterdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

/**
 * Products, packagings, barcodes, list search, price grid, lookup, cost price visibility and permissions.
 */
class ProductIntegrationTests extends IntegrationTestBase {

	private record Refs(long pcs, long kg, long tva19, long tva9, long gros, long demiGros, long detail) {
	}

	private Refs refs(Onboarded t) {
		return new Refs(idOf("unit", t.companyId(), "code", "PCS"), idOf("unit", t.companyId(), "code", "KG"),
				idOf("tax_rate", t.companyId(), "code", "TVA19"), idOf("tax_rate", t.companyId(), "code", "TVA9"),
				idOf("price_level", t.companyId(), "name", "Gros"), idOf("price_level", t.companyId(), "name", "Demi-gros"),
				idOf("price_level", t.companyId(), "name", "Détail"));
	}

	private static Map<String, Object> product(Refs r, String code, Object... extra) {
		Map<String, Object> body = body("code", code, "nameFr", "Produit " + code, "baseUnitId", r.pcs(), "taxRateId",
				r.tva19());
		for (int i = 0; i < extra.length; i += 2) {
			body.put((String) extra[i], extra[i + 1]);
		}
		return body;
	}

	private static List<String> codes(JsonNode page) {
		List<String> codes = new ArrayList<>();
		page.get("items").forEach(n -> codes.add(n.get("code").asString()));
		return codes;
	}

	@Test
	void createReadUpdateArchive() {
		Onboarded t = onboard("Prod CRUD");
		Refs r = refs(t);
		Api owner = owner(t);

		Res created = owner.post("/api/masterdata/products", product(r, " P100 ", "barcode", "6130000001001",
				"nameAr", "حليب", "minStock", 12.5, "costPrice", 99));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.at("/code").asString()).isEqualTo("P100");
		assertThat(created.at("/nameAr").asString()).isEqualTo("حليب");
		assertThat(created.at("/baseUnitCode").asString()).isEqualTo("PCS");
		assertThat(created.at("/taxRate").decimalValue()).isEqualByComparingTo("19");
		assertThat(created.at("/costPrice").decimalValue()).as("cost_price is never writable: still 0")
			.isEqualByComparingTo("0");
		assertThat(created.at("/createdAt").asString()).isNotBlank();
		long id = created.id();
		assertThat(db.sql("SELECT cost_price FROM product WHERE id = ?").param(id).query(java.math.BigDecimal.class)
			.single()).isEqualByComparingTo("0");

		Res updated = owner.putCurrent("/api/masterdata/products/" + id, product(r, "P100", "nameFr", "Lait 1L",
				"taxRateId", r.tva9(), "costPrice", 55));
		assertThat(updated.status()).isEqualTo(200);
		assertThat(updated.at("/nameFr").asString()).isEqualTo("Lait 1L");
		assertThat(updated.at("/taxRateCode").asString()).isEqualTo("TVA9");
		assertThat(updated.at("/barcode").isMissingNode()).as("PUT = whole product: barcode removed").isTrue();
		assertThat(updated.at("/costPrice").decimalValue()).isEqualByComparingTo("0");

		assertThat(owner.post("/api/masterdata/products", product(r, "P100")).code()).isEqualTo("DUPLICATE_CODE");
		Res missingName = owner.post("/api/masterdata/products", body("code", "P101", "baseUnitId", r.pcs(), "taxRateId", r.tva19()));
		assertThat(missingName.code()).isEqualTo("VALIDATION_ERROR");
		assertThat(missingName.at("/details/fields/nameFr").isMissingNode()).isFalse();
		Res badFamily = owner.post("/api/masterdata/products", product(r, "P102", "familyId", 999999));
		assertThat(badFamily.code()).isEqualTo("INVALID_REFERENCE");
		assertThat(badFamily.at("/details/field").asString()).isEqualTo("familyId");
		owner.post("/api/masterdata/units/" + r.kg() + "/archive");
		assertThat(owner.post("/api/masterdata/products", product(r, "P103", "baseUnitId", r.kg())).code())
			.as("archived unit").isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post("/api/masterdata/products", product(r, "P104", "minStock", -1)).code())
			.isEqualTo("VALIDATION_ERROR");

		assertThat(owner.post("/api/masterdata/products/" + id + "/archive").at("/active").asBoolean()).isFalse();
		assertThat(codes(owner.get("/api/masterdata/products").body())).doesNotContain("P100");
		assertThat(codes(owner.get("/api/masterdata/products?status=archived").body())).containsExactly("P100");
		assertThat(owner.get("/api/masterdata/products/" + id).at("/active").asBoolean()).isFalse();
		assertThat(owner.post("/api/masterdata/products/" + id + "/unarchive").at("/active").asBoolean()).isTrue();
		assertThat(owner.get("/api/masterdata/products/999999").status()).isEqualTo(404);
	}

	@Test
	void barcodesAreUniqueAcrossProductsAndPackagings() {
		Onboarded t = onboard("Prod Barcodes");
		Refs r = refs(t);
		Api owner = owner(t);
		long a = owner.post("/api/masterdata/products", product(r, "A", "barcode", "111")).id();
		long b = owner.post("/api/masterdata/products", product(r, "B")).id();

		Res productVsProduct = owner.post("/api/masterdata/products", product(r, "C", "barcode", "111"));
		assertThat(productVsProduct.status()).isEqualTo(409);
		assertThat(productVsProduct.code()).isEqualTo("DUPLICATE_BARCODE");
		assertThat(productVsProduct.at("/details/usedByProductId").asLong()).isEqualTo(a);

		Res packagingVsProduct = owner.post("/api/masterdata/products/" + b + "/packagings",
				body("name", "Carton", "qtyPerPackage", 12, "barcode", "111"));
		assertThat(packagingVsProduct.code()).isEqualTo("DUPLICATE_BARCODE");
		Res ownBarcode = owner.post("/api/masterdata/products/" + a + "/packagings",
				body("name", "Carton", "qtyPerPackage", 12, "barcode", "111"));
		assertThat(ownBarcode.code()).as("not even the product's own barcode").isEqualTo("DUPLICATE_BARCODE");

		Res carton = owner.post("/api/masterdata/products/" + a + "/packagings",
				body("name", "Carton de 12", "qtyPerPackage", 12, "barcode", "222"));
		assertThat(carton.status()).isEqualTo(201);
		long cartonId = carton.id();
		Res productVsPackaging = owner.post("/api/masterdata/products", product(r, "D", "barcode", "222"));
		assertThat(productVsPackaging.code()).isEqualTo("DUPLICATE_BARCODE");
		assertThat(productVsPackaging.at("/details/usedByPackagingId").asLong()).isEqualTo(cartonId);
		assertThat(owner.putCurrent("/api/masterdata/products/" + b, product(r, "B", "barcode", "222")).code())
			.isEqualTo("DUPLICATE_BARCODE");
		assertThat(owner.post("/api/masterdata/products/" + b + "/packagings",
				body("name", "Pack", "qtyPerPackage", 6, "barcode", "222")).code()).isEqualTo("DUPLICATE_BARCODE");

		assertThat(owner.putCurrent("/api/masterdata/products/" + a, product(r, "A", "barcode", "111")).status())
			.as("a product keeps its own barcode").isEqualTo(200);
		assertThat(owner.put("/api/masterdata/products/" + a + "/packagings/" + cartonId,
				body("name", "Carton de 12", "qtyPerPackage", 12, "barcode", "222")).status()).isEqualTo(200);

		assertThat(owner.post("/api/masterdata/products/" + a + "/packagings",
				body("name", "carton de 12", "qtyPerPackage", 6)).code()).isEqualTo("DUPLICATE_NAME");
		assertThat(owner.post("/api/masterdata/products/" + a + "/packagings",
				body("name", "Vide", "qtyPerPackage", 0)).code()).as("qty_per_package > 0").isEqualTo("VALIDATION_ERROR");
		assertThat(owner.put("/api/masterdata/products/" + b + "/packagings/" + cartonId,
				body("name", "X", "qtyPerPackage", 2)).status()).as("packaging of another product").isEqualTo(404);

		Res archived = owner.post("/api/masterdata/products/" + a + "/packagings/" + cartonId + "/archive");
		assertThat(archived.at("/active").asBoolean()).isFalse();
		assertThat(owner.get("/api/masterdata/products/" + a).at("/packagings/0/active").asBoolean()).isFalse();
	}

	@Test
	void listIsPagedSortedAndSearchable() {
		Onboarded t = onboard("Prod Liste");
		Refs r = refs(t);
		Api owner = owner(t);
		long fam = owner.post("/api/masterdata/families", body("name", "Laitiers")).id();
		owner.post("/api/masterdata/products", product(r, "L1", "nameFr", "Lait entier", "nameAr", "حليب كامل",
				"familyId", fam));
		long yaourt = owner.post("/api/masterdata/products", product(r, "L2", "nameFr", "Yaourt 50%_nature",
				"barcode", "6130000002002")).id();
		owner.post("/api/masterdata/products", product(r, "S1", "nameFr", "Sucre"));
		owner.post("/api/masterdata/products", product(r, "S2", "nameFr", "Semoule"));
		owner.post("/api/masterdata/products/" + yaourt + "/packagings",
				body("name", "Pack 4", "qtyPerPackage", 4, "barcode", "7770004"));

		JsonNode page = owner.get("/api/masterdata/products?size=3").body();
		assertThat(codes(page)).containsExactly("L1", "L2", "S1");
		assertThat(page.get("totalItems").asLong()).isEqualTo(4);
		assertThat(page.get("totalPages").asInt()).isEqualTo(2);
		assertThat(codes(owner.get("/api/masterdata/products?size=3&page=1").body())).containsExactly("S2");
		assertThat(codes(owner.get("/api/masterdata/products?sort=code,desc").body()))
			.containsExactly("S2", "S1", "L2", "L1");
		assertThat(codes(owner.get("/api/masterdata/products?sort=nameFr").body()))
			.containsExactly("L1", "S2", "S1", "L2");

		assertThat(codes(owner.get("/api/masterdata/products?q=lait").body())).containsExactly("L1");
		assertThat(codes(owner.get("/api/masterdata/products?q=حليب").body())).as("Arabic name").containsExactly("L1");
		assertThat(codes(owner.get("/api/masterdata/products?q=6130000002002").body())).containsExactly("L2");
		assertThat(codes(owner.get("/api/masterdata/products?q=7770004").body())).as("packaging barcode")
			.containsExactly("L2");
		assertThat(codes(owner.get("/api/masterdata/products?q=e_t").body()))
			.as("_ is not a wildcard (as a wildcard, 'e_t' would match 'Lait entier')").isEmpty();
		assertThat(codes(owner.get("/api/masterdata/products?q=_nat").body())).as("a real _ is found")
			.containsExactly("L2");
		assertThat(codes(owner.get("/api/masterdata/products?q=s").body())).contains("S1", "S2");
		assertThat(codes(owner.get("/api/masterdata/products?familyId=" + fam).body())).containsExactly("L1");
		JsonNode item = owner.get("/api/masterdata/products?q=L1").body().get("items").get(0);
		assertThat(item.get("familyName").asString()).isEqualTo("Laitiers");
		assertThat(item.has("notes")).as("list items stay small").isFalse();

		assertThat(owner.get("/api/masterdata/products?sort=costPrice").code()).isEqualTo("VALIDATION_ERROR");
		assertThat(owner.get("/api/masterdata/products?size=500").code()).isEqualTo("VALIDATION_ERROR");
		assertThat(owner.get("/api/masterdata/products?page=abc").code()).isEqualTo("VALIDATION_ERROR");
	}

	@Test
	void priceGridAndLookup() {
		Onboarded t = onboard("Prod Prix");
		Refs r = refs(t);
		Api owner = owner(t);
		long id = owner.post("/api/masterdata/products", product(r, "EAU15", "nameFr", "Eau minérale 1,5 L",
				"barcode", "6130000003003")).id();
		long carton = owner.post("/api/masterdata/products/" + id + "/packagings",
				body("name", "Carton de 12", "qtyPerPackage", 12, "barcode", "6130000003010")).id();

		Res put = owner.putCurrent("/api/masterdata/products/" + id + "/prices", Map.of("prices", List.of(
				body("priceLevelId", r.gros(), "packagingId", null, "priceHt", 30),
				body("priceLevelId", r.detail(), "packagingId", null, "priceHt", 35.5),
				body("priceLevelId", r.gros(), "packagingId", carton, "priceHt", 340))));
		assertThat(put.status()).isEqualTo(200);
		JsonNode grid = owner.get("/api/masterdata/products/" + id + "/prices").body();
		assertThat(grid.at("/levels").size()).isEqualTo(3);
		assertThat(grid.at("/rows/0/name").asString()).isEqualTo("PCS");
		assertThat(grid.at("/rows/1/packagingId").asLong()).isEqualTo(carton);
		// levels are in display order: 0 Gros, 1 Demi-gros, 2 Détail
		assertThat(grid.at("/rows/0/prices/0/priceHt").decimalValue()).isEqualByComparingTo("30");
		assertThat(grid.at("/rows/0/prices/1/priceHt").isNull()).isTrue();
		assertThat(grid.at("/rows/1/prices/0/effectivePriceHt").decimalValue()).isEqualByComparingTo("340");
		assertThat(grid.at("/rows/1/prices/2/priceHt").isNull()).isTrue();
		assertThat(grid.at("/rows/1/prices/2/effectivePriceHt").decimalValue()).as("35.5 x 12")
			.isEqualByComparingTo("426");
		assertThat(grid.at("/rows/1/prices/1/effectivePriceHt").isNull()).isTrue();

		// lookup: code (default level Gros), product barcode, packaging barcode, name
		JsonNode byCode = owner.get("/api/masterdata/products/lookup?q=eau15").body();
		assertThat(byCode.size()).isEqualTo(1);
		assertThat(byCode.at("/0/matchedBy").asString()).isEqualTo("CODE");
		assertThat(byCode.at("/0/priceLevelId").asLong()).isEqualTo(r.gros());
		assertThat(byCode.at("/0/unitPriceHt").decimalValue()).isEqualByComparingTo("30");
		assertThat(byCode.at("/0/packaging").isNull()).isTrue();
		JsonNode byBarcode = owner.get("/api/masterdata/products/lookup?q=6130000003003&priceLevelId=" + r.detail()).body();
		assertThat(byBarcode.at("/0/matchedBy").asString()).isEqualTo("BARCODE");
		assertThat(byBarcode.at("/0/unitPriceHt").decimalValue()).isEqualByComparingTo("35.5");
		JsonNode byPackDetail = owner.get("/api/masterdata/products/lookup?q=6130000003010&priceLevelId=" + r.detail()).body();
		assertThat(byPackDetail.at("/0/matchedBy").asString()).isEqualTo("PACKAGING_BARCODE");
		assertThat(byPackDetail.at("/0/packaging/id").asLong()).isEqualTo(carton);
		assertThat(byPackDetail.at("/0/packaging/qtyPerPackage").decimalValue()).isEqualByComparingTo("12");
		assertThat(byPackDetail.at("/0/unitPriceHt").decimalValue()).isEqualByComparingTo("426");
		assertThat(byPackDetail.at("/0/priceSource").asString()).isEqualTo("BASE_PRICE_X_QTY");
		JsonNode byPackGros = owner.get("/api/masterdata/products/lookup?q=6130000003010").body();
		assertThat(byPackGros.at("/0/unitPriceHt").decimalValue()).isEqualByComparingTo("340");
		assertThat(byPackGros.at("/0/priceSource").asString()).isEqualTo("PACKAGING_PRICE");
		JsonNode byPackDemi = owner.get("/api/masterdata/products/lookup?q=6130000003010&priceLevelId=" + r.demiGros()).body();
		assertThat(byPackDemi.at("/0/unitPriceHt").isNull()).isTrue();
		assertThat(byPackDemi.at("/0/priceSource").asString()).isEqualTo("NONE");
		JsonNode byName = owner.get("/api/masterdata/products/lookup?q=minérale").body();
		assertThat(byName.at("/0/matchedBy").asString()).isEqualTo("NAME");
		assertThat(owner.get("/api/masterdata/products/lookup?q=x&priceLevelId=999999").code())
			.isEqualTo("INVALID_REFERENCE");
		assertThat(owner.get("/api/masterdata/products/lookup").code()).isEqualTo("VALIDATION_ERROR");

		// PUT replaces the grid: cells not given are removed
		owner.putCurrent("/api/masterdata/products/" + id + "/prices", Map.of("prices", List.of(
				body("priceLevelId", r.gros(), "packagingId", null, "priceHt", 31))));
		JsonNode after = owner.get("/api/masterdata/products/" + id + "/prices").body();
		assertThat(after.at("/rows/0/prices/0/priceHt").decimalValue()).isEqualByComparingTo("31");
		assertThat(after.at("/rows/0/prices/2/priceHt").isNull()).isTrue();
		assertThat(after.at("/rows/1/prices/0/priceHt").isNull()).isTrue();
		assertThat(after.at("/rows/1/prices/0/effectivePriceHt").decimalValue()).isEqualByComparingTo("372");
		assertThat(db.sql("SELECT count(*) FROM product_price WHERE product_id = ?").param(id).query(Long.class).single())
			.isEqualTo(1);

		Res badLevel = owner.putCurrent("/api/masterdata/products/" + id + "/prices", Map.of("prices", List.of(
				body("priceLevelId", 999999, "packagingId", null, "priceHt", 1))));
		assertThat(badLevel.code()).isEqualTo("INVALID_REFERENCE");
		Res twice = owner.putCurrent("/api/masterdata/products/" + id + "/prices", Map.of("prices", List.of(
				body("priceLevelId", r.gros(), "priceHt", 1), body("priceLevelId", r.gros(), "priceHt", 2))));
		assertThat(twice.code()).isEqualTo("VALIDATION_ERROR");
		Res negative = owner.putCurrent("/api/masterdata/products/" + id + "/prices", Map.of("prices", List.of(
				body("priceLevelId", r.gros(), "priceHt", -1))));
		assertThat(negative.code()).isEqualTo("VALIDATION_ERROR");

		owner.post("/api/masterdata/products/" + id + "/archive");
		assertThat(owner.get("/api/masterdata/products/lookup?q=EAU15").body().size()).as("archived: not proposed")
			.isZero();
	}

	@Test
	void cashierReadsWithoutCostPriceManagerSeesIt() {
		Onboarded t = onboard("Prod Droits");
		Refs r = refs(t);
		Api owner = owner(t);
		long id = owner.post("/api/masterdata/products", product(r, "CP1")).id();
		db.sql("UPDATE product SET cost_price = 12.5 WHERE id = ?").param(id).update();   // as the stock module would

		Api cashier = login(createUser(t, t.companyId(), SystemRole.CASHIER), PASSWORD);
		Res list = cashier.get("/api/masterdata/products");
		assertThat(list.status()).isEqualTo(200);
		assertThat(list.at("/items/0/code").asString()).isEqualTo("CP1");
		assertThat(list.at("/items/0").has("costPrice")).as("absent, not null").isFalse();
		Res detail = cashier.get("/api/masterdata/products/" + id);
		assertThat(detail.status()).isEqualTo(200);
		assertThat(detail.body().has("costPrice")).isFalse();
		assertThat(cashier.get("/api/masterdata/products/lookup?q=CP1").at("/0").has("costPrice")).isFalse();
		assertThat(cashier.get("/api/masterdata/products/" + id + "/prices").status()).isEqualTo(200);
		assertThat(cashier.post("/api/masterdata/products", product(r, "CP2")).status()).isEqualTo(403);
		assertThat(cashier.putCurrent("/api/masterdata/products/" + id, product(r, "CP1")).status()).isEqualTo(403);
		assertThat(cashier.post("/api/masterdata/products/" + id + "/archive").status()).isEqualTo(403);
		assertThat(cashier.putCurrent("/api/masterdata/products/" + id + "/prices", Map.of("prices", List.of())).status())
			.isEqualTo(403);

		Api manager = login(createUser(t, t.companyId(), SystemRole.MANAGER), PASSWORD);
		assertThat(manager.get("/api/masterdata/products/" + id).at("/costPrice").decimalValue())
			.isEqualByComparingTo("12.5");
		assertThat(manager.get("/api/masterdata/products").at("/items/0/costPrice").decimalValue())
			.isEqualByComparingTo("12.5");
		assertThat(manager.post("/api/masterdata/products", product(r, "CP2")).status()).isEqualTo(201);
		assertThat(manager.putCurrent("/api/masterdata/products/" + id + "/prices", Map.of("prices", List.of(
				body("priceLevelId", r.gros(), "priceHt", 20)))).status()).isEqualTo(200);
		assertThat(db.sql("SELECT cost_price FROM product WHERE id = ?").param(id).query(java.math.BigDecimal.class)
			.single()).as("untouched by the API").isEqualByComparingTo("12.5");

		Api keeper = login(createUser(t, t.companyId(), SystemRole.WAREHOUSE_KEEPER), PASSWORD);
		assertThat(keeper.get("/api/masterdata/products/" + id).body().has("costPrice")).isFalse();
	}

}
