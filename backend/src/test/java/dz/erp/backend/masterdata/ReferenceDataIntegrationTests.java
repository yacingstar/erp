package dz.erp.backend.masterdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

/**
 * TVA rates, units, families and price levels: CRUD, archive / unarchive, IN_USE refusals, the family tree and the
 * "exactly one default price level" rules. Through the real API, as erp_app.
 */
class ReferenceDataIntegrationTests extends IntegrationTestBase {

	private static List<String> values(JsonNode array, String field) {
		List<String> values = new ArrayList<>();
		array.forEach(n -> values.add(n.get(field).asString()));
		return values;
	}

	private Res createProduct(Api api, Onboarded t, String code, Object familyId, Object unitId, Object taxRateId) {
		return api.post("/api/masterdata/products", body("code", code, "nameFr", "Produit " + code, "familyId", familyId,
				"baseUnitId", unitId, "taxRateId", taxRateId));
	}

	@Test
	void taxRatesCrudArchiveAndInUse() {
		Onboarded t = onboard("Ref TVA");
		Api owner = owner(t);
		assertThat(values(owner.get("/api/masterdata/tax-rates").body(), "code"))
			.containsExactly("EXO", "TVA19", "TVA9");

		Res created = owner.post("/api/masterdata/tax-rates", body("code", " TVA7 ", "name", "TVA 7%", "rate", 7));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.at("/code").asString()).as("trimmed").isEqualTo("TVA7");
		assertThat(created.at("/rate").decimalValue()).isEqualByComparingTo("7");
		long id = created.id();

		Res duplicate = owner.post("/api/masterdata/tax-rates", body("code", "TVA7", "name", "x", "rate", 7));
		assertThat(duplicate.status()).isEqualTo(409);
		assertThat(duplicate.code()).isEqualTo("DUPLICATE_CODE");
		Res invalid = owner.post("/api/masterdata/tax-rates", body("code", "BAD", "name", "x", "rate", 120));
		assertThat(invalid.status()).isEqualTo(400);
		assertThat(invalid.code()).isEqualTo("VALIDATION_ERROR");
		assertThat(invalid.at("/details/fields/rate").isMissingNode()).isFalse();

		Res updated = owner.put("/api/masterdata/tax-rates/" + id, body("code", "TVA7", "name", "TVA réduite", "rate", 7.5));
		assertThat(updated.status()).isEqualTo(200);
		assertThat(updated.at("/name").asString()).isEqualTo("TVA réduite");

		long pcs = idOf("unit", t.companyId(), "code", "PCS");
		long productId = createProduct(owner, t, "P1", null, pcs, id).id();
		Res inUse = owner.post("/api/masterdata/tax-rates/" + id + "/archive");
		assertThat(inUse.status()).isEqualTo(409);
		assertThat(inUse.code()).isEqualTo("IN_USE");
		assertThat(inUse.at("/details/usedBy/products").asLong()).isEqualTo(1);

		owner.post("/api/masterdata/products/" + productId + "/archive");
		Res archived = owner.post("/api/masterdata/tax-rates/" + id + "/archive");
		assertThat(archived.status()).isEqualTo(200);
		assertThat(archived.at("/active").asBoolean()).isFalse();
		assertThat(values(owner.get("/api/masterdata/tax-rates").body(), "code")).as("hidden by default")
			.doesNotContain("TVA7");
		assertThat(values(owner.get("/api/masterdata/tax-rates?status=archived").body(), "code")).containsExactly("TVA7");
		assertThat(values(owner.get("/api/masterdata/tax-rates?status=all").body(), "code")).hasSize(4);
		assertThat(owner.get("/api/masterdata/tax-rates?status=deleted").code()).isEqualTo("VALIDATION_ERROR");

		Res usingArchived = createProduct(owner, t, "P2", null, pcs, id);
		assertThat(usingArchived.status()).isEqualTo(400);
		assertThat(usingArchived.code()).isEqualTo("INVALID_REFERENCE");
		assertThat(usingArchived.at("/details/field").asString()).isEqualTo("taxRateId");

		assertThat(owner.post("/api/masterdata/tax-rates/" + id + "/unarchive").at("/active").asBoolean()).isTrue();
		assertThat(owner.get("/api/masterdata/tax-rates/999999").code()).isEqualTo("NOT_FOUND");
		assertThat(owner.get("/api/masterdata/tax-rates/999999").status()).isEqualTo(404);
		assertThat(owner.get("/api/masterdata/tax-rates?q=réduite").body().size()).isEqualTo(1);
	}

	@Test
	void unitsCrudAndInUse() {
		Onboarded t = onboard("Ref Unités");
		Api owner = owner(t);
		Res carton = owner.post("/api/masterdata/units", body("code", "CRT", "nameFr", "Carton", "nameAr", "كرتون"));
		assertThat(carton.status()).isEqualTo(201);
		assertThat(carton.at("/nameAr").asString()).isEqualTo("كرتون");
		assertThat(owner.post("/api/masterdata/units", body("code", "CRT", "nameFr", "x")).code())
			.isEqualTo("DUPLICATE_CODE");
		assertThat(owner.post("/api/masterdata/units", body("code", "", "nameFr", "x")).code())
			.isEqualTo("VALIDATION_ERROR");

		long tva = idOf("tax_rate", t.companyId(), "code", "TVA19");
		createProduct(owner, t, "U1", null, carton.id(), tva);
		Res inUse = owner.post("/api/masterdata/units/" + carton.id() + "/archive");
		assertThat(inUse.code()).isEqualTo("IN_USE");
		long unused = idOf("unit", t.companyId(), "code", "M");
		assertThat(owner.post("/api/masterdata/units/" + unused + "/archive").at("/active").asBoolean()).isFalse();
		assertThat(values(owner.get("/api/masterdata/units").body(), "code")).containsExactly("CRT", "KG", "L", "PCS");
	}

	@Test
	void familiesFormATreeWithoutCycles() {
		Onboarded t = onboard("Ref Familles");
		Api owner = owner(t);
		long boissons = owner.post("/api/masterdata/families", body("name", "Boissons")).id();
		long eaux = owner.post("/api/masterdata/families", body("name", "Eaux", "parentId", boissons)).id();
		long jus = owner.post("/api/masterdata/families", body("name", "Jus", "parentId", boissons)).id();
		owner.post("/api/masterdata/families", body("name", "Hygiène"));

		JsonNode tree = owner.get("/api/masterdata/families/tree").body();
		assertThat(values(tree, "name")).containsExactly("Boissons", "Hygiène");
		assertThat(values(tree.get(0).get("children"), "name")).containsExactly("Eaux", "Jus");

		assertThat(owner.post("/api/masterdata/families", body("name", "boissons")).code())
			.as("names unique ignoring case").isEqualTo("DUPLICATE_NAME");
		Res cycle = owner.put("/api/masterdata/families/" + boissons, body("name", "Boissons", "parentId", eaux));
		assertThat(cycle.status()).isEqualTo(400);
		assertThat(cycle.code()).isEqualTo("FAMILY_CYCLE");
		assertThat(owner.put("/api/masterdata/families/" + boissons, body("name", "Boissons", "parentId", boissons))
			.code()).isEqualTo("FAMILY_CYCLE");
		assertThat(owner.post("/api/masterdata/families", body("name", "Orphan", "parentId", 999999)).code())
			.isEqualTo("INVALID_REFERENCE");

		Res parentInUse = owner.post("/api/masterdata/families/" + boissons + "/archive");
		assertThat(parentInUse.code()).isEqualTo("IN_USE");
		assertThat(parentInUse.at("/details/usedBy/families").asLong()).isEqualTo(2);

		long pcs = idOf("unit", t.companyId(), "code", "PCS");
		long tva = idOf("tax_rate", t.companyId(), "code", "TVA19");
		createProduct(owner, t, "EAU1", eaux, pcs, tva);
		createProduct(owner, t, "HYG1", null, pcs, tva);
		assertThat(owner.post("/api/masterdata/families/" + eaux + "/archive").at("/details/usedBy/products").asLong())
			.isEqualTo(1);
		JsonNode inBoissons = owner.get("/api/masterdata/products?familyId=" + boissons).body();
		assertThat(values(inBoissons.get("items"), "code")).as("sub-families included").containsExactly("EAU1");

		assertThat(owner.post("/api/masterdata/families/" + jus + "/archive").status()).isEqualTo(200);
		assertThat(values(owner.get("/api/masterdata/families/tree").body().get(0).get("children"), "name"))
			.containsExactly("Eaux");
	}

	@Test
	void exactlyOneDefaultPriceLevel() {
		Onboarded t = onboard("Ref Niveaux");
		Api owner = owner(t);
		JsonNode levels = owner.get("/api/masterdata/price-levels").body();
		assertThat(values(levels, "name")).containsExactly("Gros", "Demi-gros", "Détail");
		long gros = levels.get(0).get("id").asLong();
		long detail = levels.get(2).get("id").asLong();
		assertThat(levels.get(0).get("isDefault").asBoolean()).isTrue();

		Res archiveDefault = owner.post("/api/masterdata/price-levels/" + gros + "/archive");
		assertThat(archiveDefault.status()).isEqualTo(409);
		assertThat(archiveDefault.code()).isEqualTo("CANNOT_ARCHIVE_DEFAULT");
		Res undefault = owner.put("/api/masterdata/price-levels/" + gros, body("name", "Gros", "sortOrder", 1, "isDefault", false));
		assertThat(undefault.code()).isEqualTo("DEFAULT_LEVEL_REQUIRED");

		Res superGros = owner.post("/api/masterdata/price-levels",
				body("name", "Super gros", "sortOrder", 0, "isDefault", true));
		assertThat(superGros.status()).isEqualTo(201);
		assertThat(superGros.at("/isDefault").asBoolean()).isTrue();
		assertThat(owner.get("/api/masterdata/price-levels/" + gros).at("/isDefault").asBoolean())
			.as("the old default is no longer default").isFalse();
		assertThat(db.sql("SELECT count(*) FROM price_level WHERE company_id = ? AND is_default")
			.param(t.companyId()).query(Long.class).single()).isEqualTo(1);
		assertThat(values(owner.get("/api/masterdata/price-levels").body(), "name"))
			.as("sorted by sortOrder").containsExactly("Super gros", "Gros", "Demi-gros", "Détail");

		Res grosInUse = owner.post("/api/masterdata/price-levels/" + gros + "/archive");
		assertThat(grosInUse.code()).as("the COMPTOIR customer uses Gros").isEqualTo("IN_USE");
		assertThat(grosInUse.at("/details/usedBy/customers").asLong()).isEqualTo(1);

		assertThat(owner.post("/api/masterdata/price-levels/" + detail + "/archive").status()).isEqualTo(200);
		Res archivedDefault = owner.put("/api/masterdata/price-levels/" + detail,
				body("name", "Détail", "sortOrder", 3, "isDefault", true));
		assertThat(archivedDefault.code()).isEqualTo("LEVEL_ARCHIVED");
		assertThat(owner.put("/api/masterdata/price-levels/" + gros, body("name", "Gros", "sortOrder", 1, "isDefault", true))
			.at("/isDefault").asBoolean()).isTrue();
		assertThat(owner.get("/api/masterdata/price-levels/" + superGros.id()).at("/isDefault").asBoolean()).isFalse();
		assertThat(owner.post("/api/masterdata/price-levels", body("name", "gros")).code()).isEqualTo("DUPLICATE_NAME");
	}

	@Test
	void aCashierReadsButCannotEdit() {
		Onboarded t = onboard("Ref Caissier");
		Api cashier = login(createUser(t, t.companyId(), SystemRole.CASHIER), PASSWORD);
		assertThat(cashier.get("/api/masterdata/tax-rates").status()).isEqualTo(200);
		assertThat(cashier.get("/api/masterdata/families/tree").status()).isEqualTo(200);
		for (String url : List.of("/api/masterdata/tax-rates", "/api/masterdata/units", "/api/masterdata/families",
				"/api/masterdata/price-levels")) {
			Res refused = cashier.post(url, body("code", "X", "name", "X", "nameFr", "X", "rate", 1));
			assertThat(refused.status()).as(url).isEqualTo(403);
			assertThat(refused.code()).isEqualTo("FORBIDDEN");
		}
	}

}
