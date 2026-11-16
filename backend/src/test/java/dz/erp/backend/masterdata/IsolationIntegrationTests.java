package dz.erp.backend.masterdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

/**
 * Company isolation INSIDE one tenant (done by the app: RLS only separates tenants) and tenant isolation (RLS).
 */
class IsolationIntegrationTests extends IntegrationTestBase {

	private static List<String> codes(JsonNode page) {
		List<String> codes = new ArrayList<>();
		page.get("items").forEach(n -> codes.add(n.get("code").asString()));
		return codes;
	}

	/** A second company in the tenant, with the reference data a product needs (inserted as the DB owner). */
	private long secondCompany(Onboarded t) {
		long company = db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, ?) RETURNING id")
			.params(t.tenantId(), t.companyId() + " Bis SARL").query(Long.class).single();
		db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'PRIN', 'Dépôt 2')")
			.params(t.tenantId(), company).update();
		db.sql("INSERT INTO unit (tenant_id, company_id, code, name_fr) VALUES (?, ?, 'PCS', 'Pièce')")
			.params(t.tenantId(), company).update();
		db.sql("INSERT INTO tax_rate (tenant_id, company_id, code, name, rate) VALUES (?, ?, 'TVA19', 'TVA 19%', 19)")
			.params(t.tenantId(), company).update();
		db.sql("INSERT INTO price_level (tenant_id, company_id, name, sort_order, is_default) VALUES (?, ?, 'Gros', 1, TRUE)")
			.params(t.tenantId(), company).update();
		return company;
	}

	@Test
	void anOwnerWithTwoCompaniesNeverMixesThem() {
		Onboarded t = onboard("Iso Sociétés");
		long company1 = t.companyId();
		long company2 = secondCompany(t);
		Api owner = owner(t);                                      // 2 companies: none selected yet
		assertThat(owner.get("/api/masterdata/products").status()).as("no company = no permission").isEqualTo(403);

		// ---------- work in company 2 ----------
		owner.selectCompany(company2);
		long unit2 = idOf("unit", company2, "code", "PCS");
		long tva2 = idOf("tax_rate", company2, "code", "TVA19");
		long product2 = owner.post("/api/masterdata/products", body("code", "SAME", "nameFr", "Produit de la société 2",
				"baseUnitId", unit2, "taxRateId", tva2, "barcode", "999000")).id();
		long customer2 = owner.post("/api/masterdata/customers", body("code", "K2", "name", "Client 2")).id();
		long family2 = owner.post("/api/masterdata/families", body("name", "Famille 2")).id();

		// ---------- back in company 1 ----------
		owner.selectCompany(company1);
		long unit1 = idOf("unit", company1, "code", "PCS");
		long tva1 = idOf("tax_rate", company1, "code", "TVA19");
		Res sameCode = owner.post("/api/masterdata/products", body("code", "SAME", "nameFr", "Produit de la société 1",
				"baseUnitId", unit1, "taxRateId", tva1, "barcode", "999000"));
		assertThat(sameCode.status()).as("codes and barcodes are unique PER COMPANY").isEqualTo(201);

		for (Res res : List.of(owner.get("/api/masterdata/products/" + product2),
				owner.putCurrent("/api/masterdata/products/" + product2, body("code", "X", "nameFr", "X", "baseUnitId", unit1,
						"taxRateId", tva1)),
				owner.post("/api/masterdata/products/" + product2 + "/archive"),
				owner.get("/api/masterdata/products/" + product2 + "/prices"),
				owner.putCurrent("/api/masterdata/products/" + product2 + "/prices", Map.of("prices", List.of())),
				owner.post("/api/masterdata/products/" + product2 + "/packagings", body("name", "C", "qtyPerPackage", 2)),
				owner.get("/api/masterdata/customers/" + customer2),
				owner.post("/api/masterdata/customers/" + customer2 + "/archive"),
				owner.get("/api/masterdata/families/" + family2),
				owner.get("/api/masterdata/units/" + unit2))) {
			assertThat(res.status()).as("another company's row looks like it does not exist").isEqualTo(404);
			assertThat(res.code()).isEqualTo("NOT_FOUND");
		}
		Res foreignUnit = owner.post("/api/masterdata/products", body("code", "P9", "nameFr", "x", "baseUnitId", unit2,
				"taxRateId", tva1));
		assertThat(foreignUnit.code()).as("a reference to company 2 from company 1").isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post("/api/masterdata/products", body("code", "P9", "nameFr", "x", "baseUnitId", unit1,
				"taxRateId", tva1, "familyId", family2)).code()).isEqualTo("INVALID_REFERENCE");

		JsonNode list = owner.get("/api/masterdata/products?status=all").body();
		assertThat(codes(list)).containsExactly("SAME");
		assertThat(list.at("/items/0/nameFr").asString()).isEqualTo("Produit de la société 1");
		assertThat(codes(owner.get("/api/masterdata/customers?status=all").body())).containsExactly("COMPTOIR");
		assertThat(owner.get("/api/masterdata/products/lookup?q=999000").at("/0/nameFr").asString())
			.isEqualTo("Produit de la société 1");
		assertThat(owner.get("/api/masterdata/families").body().size()).isZero();
		assertThat(owner.get("/api/masterdata/units").body().size()).as("PCS KG L M of company 1 only").isEqualTo(4);
		assertThat(owner.get("/api/settings/company").at("/id").asLong()).isEqualTo(company1);

		// and the other way round
		owner.selectCompany(company2);
		assertThat(codes(owner.get("/api/masterdata/products").body())).containsExactly("SAME");
		assertThat(owner.get("/api/masterdata/products/" + product2).at("/nameFr").asString())
			.isEqualTo("Produit de la société 2");
		assertThat(owner.get("/api/masterdata/products/" + sameCode.id()).status()).isEqualTo(404);
		assertThat(owner.get("/api/settings/company").at("/id").asLong()).isEqualTo(company2);
	}

	@Test
	void tenantsStayIsolated() {
		Onboarded a = onboard("Iso Tenant A");
		Onboarded b = onboard("Iso Tenant B");
		Api ownerA = owner(a);
		long productA = ownerA.post("/api/masterdata/products", body("code", "A-ONLY", "nameFr", "Secret A",
				"baseUnitId", idOf("unit", a.companyId(), "code", "PCS"),
				"taxRateId", idOf("tax_rate", a.companyId(), "code", "TVA19"))).id();
		long customerA = idOf("customer", a.companyId(), "code", "COMPTOIR");

		Api ownerB = owner(b);
		assertThat(ownerB.get("/api/masterdata/products/" + productA).status()).isEqualTo(404);
		assertThat(ownerB.get("/api/masterdata/customers/" + customerA).status()).isEqualTo(404);
		assertThat(ownerB.post("/api/masterdata/products/" + productA + "/archive").status()).isEqualTo(404);
		assertThat(codes(ownerB.get("/api/masterdata/products?status=all").body())).isEmpty();
		assertThat(ownerB.get("/api/masterdata/products/lookup?q=A-ONLY").body().size()).isZero();
		assertThat(db.sql("SELECT active FROM product WHERE id = ?").param(productA).query(Boolean.class).single())
			.isTrue();
	}

}
