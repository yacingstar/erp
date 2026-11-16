package dz.erp.backend.masterdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

/** Customers and suppliers: CRUD, archive, default price level, credit limit, COMPTOIR, search by phone. */
class PartnerIntegrationTests extends IntegrationTestBase {

	private static List<String> codes(JsonNode page) {
		List<String> codes = new ArrayList<>();
		page.get("items").forEach(n -> codes.add(n.get("code").asString()));
		return codes;
	}

	@Test
	void customers() {
		Onboarded t = onboard("Clients");
		Api owner = owner(t);
		long gros = idOf("price_level", t.companyId(), "name", "Gros");
		long detail = idOf("price_level", t.companyId(), "name", "Détail");

		Res created = owner.post("/api/masterdata/customers", body("code", "C1", "name", "Supérette El Amel",
				"phone", "0550 12 34 56", "wilaya", "Alger", "email", "amel@example.dz", "nif", "001616123456789"));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.at("/priceLevelId").asLong()).as("default level when none given").isEqualTo(gros);
		assertThat(created.at("/creditLimit").isNull()).as("null = no limit").isTrue();
		assertThat(created.at("/taxRegime").asString()).isEqualTo("NORMAL");
		assertThat(created.at("/counterCustomer").asBoolean()).isFalse();
		long id = created.id();

		Res updated = owner.putCurrent("/api/masterdata/customers/" + id, body("code", "C1", "name", "Supérette El Amel",
				"priceLevelId", detail, "creditLimit", 50000, "taxRegime", "IFU", "tvaExempt", true, "paymentTermsDays", 30));
		assertThat(updated.at("/priceLevelId").asLong()).isEqualTo(detail);
		assertThat(updated.at("/creditLimit").decimalValue()).isEqualByComparingTo("50000");
		assertThat(updated.at("/taxRegime").asString()).isEqualTo("IFU");
		assertThat(updated.at("/tvaExempt").asBoolean()).isTrue();
		assertThat(updated.at("/phone").isNull()).as("PUT = whole customer").isTrue();

		assertThat(owner.post("/api/masterdata/customers", body("code", "C1", "name", "x")).code())
			.isEqualTo("DUPLICATE_CODE");
		assertThat(owner.post("/api/masterdata/customers", body("code", "C2", "name", "x", "priceLevelId", 999999)).code())
			.isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post("/api/masterdata/customers", body("code", "C2", "name", "x", "taxRegime", "FOO")).code())
			.isEqualTo("VALIDATION_ERROR");
		assertThat(owner.post("/api/masterdata/customers", body("code", "C2", "name", "x", "email", "pas-un-email")).code())
			.isEqualTo("VALIDATION_ERROR");
		assertThat(owner.post("/api/masterdata/customers", body("code", "C2", "name", "x", "creditLimit", -5)).code())
			.isEqualTo("VALIDATION_ERROR");

		owner.post("/api/masterdata/customers", body("code", "C3", "name", "Grossiste Oran", "phone", "0661 22 33 44",
				"wilaya", "Oran"));
		assertThat(codes(owner.get("/api/masterdata/customers?q=0661").body())).as("search by phone")
			.containsExactly("C3");
		assertThat(codes(owner.get("/api/masterdata/customers?q=amel").body())).containsExactly("C1");
		assertThat(codes(owner.get("/api/masterdata/customers?wilaya=oran").body())).containsExactly("C3");
		assertThat(codes(owner.get("/api/masterdata/customers?priceLevelId=" + detail).body())).containsExactly("C1");
		assertThat(codes(owner.get("/api/masterdata/customers?sort=name").body()))
			.containsExactly("COMPTOIR", "C3", "C1");

		long comptoir = idOf("customer", t.companyId(), "code", "COMPTOIR");
		Res protectedArchive = owner.post("/api/masterdata/customers/" + comptoir + "/archive");
		assertThat(protectedArchive.status()).isEqualTo(409);
		assertThat(protectedArchive.code()).isEqualTo("COUNTER_CUSTOMER_PROTECTED");
		assertThat(owner.putCurrent("/api/masterdata/customers/" + comptoir, body("code", "CPT", "name", "Comptoir")).code())
			.isEqualTo("COUNTER_CUSTOMER_CODE_LOCKED");
		assertThat(owner.putCurrent("/api/masterdata/customers/" + comptoir, body("code", "COMPTOIR", "name", "Vente comptoir"))
			.status()).isEqualTo(200);

		assertThat(owner.post("/api/masterdata/customers/" + id + "/archive").at("/active").asBoolean()).isFalse();
		assertThat(codes(owner.get("/api/masterdata/customers").body())).doesNotContain("C1");
		assertThat(codes(owner.get("/api/masterdata/customers?status=archived").body())).containsExactly("C1");

		Api cashier = login(createUser(t, t.companyId(), SystemRole.CASHIER), PASSWORD);
		assertThat(cashier.get("/api/masterdata/customers/" + id).status()).isEqualTo(200);
		assertThat(cashier.post("/api/masterdata/customers", body("code", "C9", "name", "x")).status()).isEqualTo(403);
	}

	@Test
	void suppliers() {
		Onboarded t = onboard("Fournisseurs");
		Api owner = owner(t);
		Res created = owner.post("/api/masterdata/suppliers", body("code", "F1", "name", "Cevital",
				"phone", "021 00 11 22", "rc", "16/00-0001", "paymentTermsDays", 60));
		assertThat(created.status()).isEqualTo(201);
		assertThat(created.at("/paymentTermsDays").asInt()).isEqualTo(60);
		owner.post("/api/masterdata/suppliers", body("code", "F2", "name", "Ifri"));
		assertThat(owner.post("/api/masterdata/suppliers", body("code", "F1", "name", "x")).code())
			.isEqualTo("DUPLICATE_CODE");
		assertThat(codes(owner.get("/api/masterdata/suppliers?q=021 00").body())).containsExactly("F1");
		assertThat(owner.putCurrent("/api/masterdata/suppliers/" + created.id(), body("code", "F1", "name", "Cevital SPA"))
			.at("/name").asString()).isEqualTo("Cevital SPA");
		assertThat(owner.post("/api/masterdata/suppliers/" + created.id() + "/archive").at("/active").asBoolean())
			.isFalse();
		assertThat(codes(owner.get("/api/masterdata/suppliers").body())).containsExactly("F2");
		assertThat(owner.get("/api/masterdata/suppliers/999999").status()).isEqualTo(404);
	}

}
