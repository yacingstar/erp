package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

/**
 * Settings: company information and depots (platform module), stamp duty brackets (sales module). All need
 * platform.settings.edit (the owner has it, the Gérant does not).
 */
class SettingsIntegrationTests extends IntegrationTestBase {

	private static List<String> values(JsonNode array, String field) {
		List<String> values = new ArrayList<>();
		array.forEach(n -> values.add(n.get(field).asString()));
		return values;
	}

	@Test
	void companyInformation() {
		Onboarded t = onboard("Réglages Société");
		Api owner = owner(t);
		Res current = owner.get("/api/settings/company");
		assertThat(current.status()).isEqualTo(200);
		assertThat(current.at("/id").asLong()).isEqualTo(t.companyId());
		assertThat(current.at("/legalName").asString()).isEqualTo("Réglages Société SARL");
		assertThat(current.at("/currency").asString()).isEqualTo("DZD");
		assertThat(current.at("/taxRegime").asString()).isEqualTo("NORMAL");

		Res updated = owner.putCurrent("/api/settings/company", body("legalName", "Réglages Société SARL", "tradeName",
				"Réglages", "address", "Zone industrielle, lot 12", "wilaya", "Blida", "rc", "09/00-1234567B21",
				"nif", "000916123456789", "nis", "000916123456789", "ai", "09123456789",
				"rib", "00799999000123456789", "bankName", "BNA", "taxRegime", "IFU", "email", "contact@reglages.dz"));
		assertThat(updated.status()).isEqualTo(200);
		assertThat(updated.at("/nif").asString()).isEqualTo("000916123456789");
		assertThat(updated.at("/taxRegime").asString()).isEqualTo("IFU");
		assertThat(db.sql("SELECT rib FROM company WHERE id = ?").param(t.companyId()).query(String.class).single())
			.isEqualTo("00799999000123456789");
		assertThat(owner.putCurrent("/api/settings/company", body("legalName", "x", "taxRegime", "AUTRE")).code())
			.isEqualTo("VALIDATION_ERROR");
		assertThat(owner.putCurrent("/api/settings/company", body("taxRegime", "NORMAL")).code()).isEqualTo("VALIDATION_ERROR");

		Api manager = login(createUser(t, t.companyId(), SystemRole.MANAGER), PASSWORD);
		// platform.settings.view (V22): the Gérant reads the company, but can't change it
		assertThat(manager.get("/api/settings/company").status()).isEqualTo(200);
		assertThat(manager.putCurrent("/api/settings/company", body("legalName", "x", "taxRegime", "NORMAL")).status())
			.isEqualTo(403);
	}

	@Test
	void depotsKeepAtLeastOneActive() {
		Onboarded t = onboard("Réglages Dépôts");
		Api owner = owner(t);
		JsonNode depots = owner.get("/api/settings/depots").body();
		assertThat(values(depots, "code")).containsExactly("PRIN");
		long prin = depots.get(0).get("id").asLong();

		Res last = owner.post("/api/settings/depots/" + prin + "/archive");
		assertThat(last.status()).isEqualTo(409);
		assertThat(last.code()).isEqualTo("LAST_ACTIVE_DEPOT");

		Res blida = owner.post("/api/settings/depots", body("code", "BLI", "name", "Dépôt Blida", "wilaya", "Blida"));
		assertThat(blida.status()).isEqualTo(201);
		assertThat(owner.post("/api/settings/depots", body("code", "BLI", "name", "x")).code()).isEqualTo("DUPLICATE_CODE");
		assertThat(owner.put("/api/settings/depots/" + blida.id(), body("code", "BLI", "name", "Entrepôt Blida"))
			.at("/name").asString()).isEqualTo("Entrepôt Blida");
		assertThat(owner.post("/api/settings/depots/" + prin + "/archive").at("/active").asBoolean()).isFalse();
		assertThat(owner.post("/api/settings/depots/" + blida.id() + "/archive").code()).isEqualTo("LAST_ACTIVE_DEPOT");
		assertThat(values(owner.get("/api/settings/depots").body(), "code")).containsExactly("BLI");
		assertThat(values(owner.get("/api/settings/depots?status=all").body(), "code")).containsExactly("BLI", "PRIN");
		assertThat(owner.post("/api/settings/depots/" + prin + "/unarchive").at("/active").asBoolean()).isTrue();

		Api manager = login(createUser(t, t.companyId(), SystemRole.MANAGER), PASSWORD);
		assertThat(manager.get("/api/settings/depots").status()).as("platform.settings.view").isEqualTo(200);
		assertThat(manager.post("/api/settings/depots", body("code", "MGR", "name", "Non")).status()).isEqualTo(403);
	}

	@Test
	void stampDutyBracketsDoNotOverlap() {
		Onboarded t = onboard("Réglages Timbre");
		Api owner = owner(t);
		String url = "/api/settings/stamp-duty-brackets";
		Res low = owner.post(url, body("validFrom", "2026-01-01", "amountFrom", 0, "amountTo", 300, "ratePct", 0));
		assertThat(low.status()).isEqualTo(201);
		Res mid = owner.post(url, body("validFrom", "2026-01-01", "amountFrom", 300, "amountTo", 30000, "ratePct", 1,
				"minAmount", 5));
		assertThat(mid.status()).as("[0,300) and [300,30000) only touch").isEqualTo(201);

		Res overlap = owner.post(url, body("validFrom", "2026-01-01", "amountFrom", 20000, "ratePct", 1.5));
		assertThat(overlap.status()).isEqualTo(409);
		assertThat(overlap.code()).isEqualTo("BRACKET_OVERLAP");
		assertThat(overlap.at("/details/otherId").asLong()).isEqualTo(mid.id());
		assertThat(owner.post(url, body("validFrom", "2027-01-01", "amountFrom", 20000, "ratePct", 1.5)).status())
			.as("another valid_from").isEqualTo(201);
		assertThat(owner.post(url, body("validFrom", "2026-01-01", "amountFrom", 500, "amountTo", 400, "ratePct", 1))
			.code()).isEqualTo("VALIDATION_ERROR");
		assertThat(owner.post(url, body("amountFrom", 0, "ratePct", 1)).code()).isEqualTo("VALIDATION_ERROR");

		Res high = owner.post(url, body("validFrom", "2026-01-01", "amountFrom", 30000, "ratePct", 1.5, "minAmount", 0));
		assertThat(high.status()).isEqualTo(201);
		assertThat(high.at("/amountTo").isNull()).as("no upper limit").isTrue();
		assertThat(owner.put(url + "/" + mid.id(), body("validFrom", "2026-01-01", "amountFrom", 300, "amountTo", 40000,
				"ratePct", 1)).code()).as("update checked too").isEqualTo("BRACKET_OVERLAP");

		assertThat(owner.post(url + "/" + mid.id() + "/archive").at("/active").asBoolean()).isFalse();
		Res replacement = owner.post(url, body("validFrom", "2026-01-01", "amountFrom", 300, "amountTo", 30000,
				"ratePct", 1.2));
		assertThat(replacement.status()).as("archived brackets don't count").isEqualTo(201);
		assertThat(owner.post(url + "/" + mid.id() + "/unarchive").code()).isEqualTo("BRACKET_OVERLAP");
		assertThat(owner.get(url).body().size()).isEqualTo(4);
		assertThat(owner.get(url).at("/0/validFrom").asString()).as("newest first").isEqualTo("2027-01-01");

		Api manager = login(createUser(t, t.companyId(), SystemRole.MANAGER), PASSWORD);
		assertThat(manager.get(url).status()).as("platform.settings.view").isEqualTo(200);
		assertThat(manager.post(url, body("validFrom", "2028-01-01", "amountFrom", 0, "ratePct", 1)).status())
			.isEqualTo(403);
	}

}
