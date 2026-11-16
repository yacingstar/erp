package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;

/**
 * Helpers of the sales tests: customers, sales prices (price level Gros), stock by a purchase reception, sales
 * document bodies, custom roles.
 */
public abstract class SalesTestBase extends DocumentTestBase {

	protected static final String SALES = "/api/sales/documents";

	protected long gros(Shop s) {
		return idOf("price_level", s.companyId(), "name", "Gros");
	}

	protected long comptoir(Shop s) {
		return idOf("customer", s.companyId(), "code", "COMPTOIR");
	}

	/** A customer at the Gros level; {@code extra}: more "key", value pairs (creditLimit, taxRegime, tvaExempt...). */
	protected long customer(Shop s, String code, Object... extra) {
		Map<String, Object> body = body("code", code, "name", "Client " + code, "address", "Rue " + code, "wilaya",
				"Alger", "nif", "NIF-" + code);
		body.putAll(body(extra));
		Res res = s.owner().post("/api/masterdata/customers", body);
		assertThat(res.status()).as("customer %s: %s", code, res.body()).isEqualTo(201);
		return res.id();
	}

	/** Sets the Gros price of the base unit (and optionally of one packaging: "packagingId", price...). */
	protected void price(Shop s, long productId, String basePrice, Object... packagingPrices) {
		List<Map<String, Object>> cells = new ArrayList<>();
		cells.add(body("priceLevelId", gros(s), "packagingId", null, "priceHt", new BigDecimal(basePrice)));
		for (int i = 0; i < packagingPrices.length; i += 2) {
			cells.add(body("priceLevelId", gros(s), "packagingId", packagingPrices[i], "priceHt",
					new BigDecimal((String) packagingPrices[i + 1])));
		}
		Res res = s.owner().putCurrent("/api/masterdata/products/" + productId + "/prices", body("prices", cells));
		assertThat(res.status()).as("prices: %s", res.body()).isEqualTo(200);
	}

	protected long packaging(Shop s, long productId, String name, String qty) {
		Res res = s.owner().post("/api/masterdata/products/" + productId + "/packagings",
				body("name", name, "qtyPerPackage", new BigDecimal(qty)));
		assertThat(res.status()).as("packaging: %s", res.body()).isEqualTo(201);
		return res.id();
	}

	/** Stock in by a validated purchase reception (sets the CMUP to {@code cost} when there was no stock). */
	protected void stockIn(Shop s, long productId, String quantity, String cost) {
		receipt(s, line(productId, quantity, cost));
	}

	protected void stockInLot(Shop s, long productId, String quantity, String cost, String lot, String expiry) {
		receipt(s, lotLine(productId, quantity, cost, lot, expiry));
	}

	/** A sales line without price (= the customer's level price). */
	protected static Map<String, Object> sale(long productId, String quantity) {
		return body("productId", productId, "quantity", new BigDecimal(quantity));
	}

	protected static Map<String, Object> sale(long productId, String quantity, String unitPriceHt) {
		Map<String, Object> line = sale(productId, quantity);
		line.put("unitPriceHt", new BigDecimal(unitPriceHt));
		return line;
	}

	protected static Map<String, Object> salesDoc(String type, Shop s, long customerId, List<Map<String, Object>> lines,
			Object... extra) {
		Map<String, Object> body = body("docType", type, "customerId", customerId, "depotId", s.depotId(), "lines",
				lines);
		body.putAll(body(extra));
		return body;
	}

	protected Res createSale(Api api, Map<String, Object> body) {
		return api.post(SALES, body);
	}

	protected Res validateSale(Api api, long id) {
		return api.post(SALES + "/" + id + "/validate");
	}

	protected Res validateSale(Api api, long id, boolean acceptBelowCost) {
		return api.post(SALES + "/" + id + "/validate", body("acceptBelowCost", acceptBelowCost));
	}

	/** Creates and validates a sales document; fails the test if either step is refused. */
	protected JsonNode validatedSale(Api api, Map<String, Object> body) {
		Res created = createSale(api, body);
		assertThat(created.status()).as("create: %s", created.body()).isEqualTo(201);
		Res validated = validateSale(api, created.id());
		assertThat(validated.status()).as("validate: %s", validated.body()).isEqualTo(200);
		return validated.body();
	}

	/** Company settings (PUT = the whole object): legal name kept, the given fields changed. */
	protected void companySettings(Shop s, Object... fields) {
		JsonNode current = s.owner().get("/api/settings/company").body();
		Map<String, Object> body = body("legalName", current.at("/legalName").asString(), "taxRegime",
				current.at("/taxRegime").asString(), "allowNegativeStock", current.at("/allowNegativeStock").asBoolean(),
				"maxDiscountPct", current.at("/maxDiscountPct").decimalValue());
		body.putAll(body(fields));
		Res res = s.owner().putCurrent("/api/settings/company", body);
		assertThat(res.status()).as("settings: %s", res.body()).isEqualTo(200);
	}

	/** A custom (not system) role with exactly these permissions, and a user with it (all depots). Returns the phone. */
	protected String customRoleUser(Shop s, String roleName, Set<String> permissions) {
		long tenant = s.tenant().tenantId();
		long roleId = db.sql("INSERT INTO role (tenant_id, name, is_system) VALUES (?, ?, FALSE) RETURNING id")
			.params(tenant, roleName).query(Long.class).single();
		for (String permission : permissions) {
			db.sql("INSERT INTO role_permission (tenant_id, role_id, permission) VALUES (?, ?, ?)")
				.params(tenant, roleId, permission).update();
		}
		String phone = "+213" + nextPhone().substring(1);
		long userId = db.sql("""
				INSERT INTO app_user (tenant_id, full_name, phone, password_hash)
				VALUES (?, ?, ?, (SELECT password_hash FROM app_user WHERE tenant_id = ? AND is_owner)) RETURNING id""")
			.params(tenant, roleName, phone, tenant).query(Long.class).single();
		db.sql("INSERT INTO user_access (tenant_id, user_id, company_id, depot_id, role_id) VALUES (?, ?, ?, NULL, ?)")
			.params(tenant, userId, s.companyId(), roleId).update();
		return phone;
	}

	protected BigDecimal stockOfLot(long depotId, long productId, String lotNumber) {
		return db.sql("""
				SELECT COALESCE(SUM(sl.quantity), 0) FROM stock_level sl JOIN stock_lot l ON l.id = sl.lot_id
				 WHERE sl.depot_id = ? AND sl.product_id = ? AND l.lot_number = ?""")
			.params(depotId, productId, lotNumber).query(BigDecimal.class).single();
	}

}
