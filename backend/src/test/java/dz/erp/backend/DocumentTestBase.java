package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

import tools.jackson.databind.JsonNode;

import dz.erp.backend.platform.Permission;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.tenant.TenantId;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Helpers for the purchase / stock tests: a "shop" (new tenant + its default data + one supplier), products,
 * document bodies, and direct reads of CMUP / stock (as the DB owner, to check the numbers independently of the API).
 */
public abstract class DocumentTestBase extends IntegrationTestBase {

	@Autowired
	protected PlatformTransactionManager transactionManager;

	/** A new tenant with its owner logged in, the ids of its default rows and one supplier "F1". */
	protected record Shop(Onboarded tenant, Api owner, long companyId, long depotId, long tva19, long tva9, long tva0,
			long unitId, long supplierId) {
	}

	protected Shop shop(String name) {
		Onboarded t = onboard(name);
		Api owner = owner(t);
		long company = t.companyId();
		Res supplier = owner.post("/api/masterdata/suppliers", body("code", "F1", "name", "Fournisseur Un",
				"address", "Zone industrielle", "wilaya", "Blida", "nif", "000123456789012"));
		assertThat(supplier.status()).isEqualTo(201);
		return new Shop(t, owner, company, idOf("depot", company, "code", "PRIN"), idOf("tax_rate", company, "code", "TVA19"),
				idOf("tax_rate", company, "code", "TVA9"), idOf("tax_rate", company, "code", "EXO"),
				idOf("unit", company, "code", "PCS"), supplier.id());
	}

	protected long product(Shop s, String code, long taxRateId) {
		return product(s, code, taxRateId, false, false);
	}

	protected long product(Shop s, String code, long taxRateId, boolean trackLots, boolean trackExpiry) {
		Res res = s.owner().post("/api/masterdata/products", body("code", code, "nameFr", "Produit " + code,
				"baseUnitId", s.unitId(), "taxRateId", taxRateId, "trackLots", trackLots, "trackExpiry", trackExpiry));
		assertThat(res.status()).as("product %s: %s", code, res.body()).isEqualTo(201);
		return res.id();
	}

	protected long supplier(Shop s, String code) {
		Res res = s.owner().post("/api/masterdata/suppliers", body("code", code, "name", "Fournisseur " + code));
		assertThat(res.status()).isEqualTo(201);
		return res.id();
	}

	protected static Map<String, Object> line(long productId, String quantity, String unitPriceHt) {
		return body("productId", productId, "quantity", new BigDecimal(quantity), "unitPriceHt",
				new BigDecimal(unitPriceHt));
	}

	protected static Map<String, Object> lotLine(long productId, String quantity, String unitPriceHt, String lot,
			String expiry) {
		Map<String, Object> line = line(productId, quantity, unitPriceHt);
		line.put("lotNumber", lot);
		line.put("expiryDate", expiry);
		return line;
	}

	/** A document body; {@code extra} = more "key", value pairs (e.g. "sourceDocumentId", 12). */
	protected static Map<String, Object> doc(String type, Shop s, List<Map<String, Object>> lines, Object... extra) {
		Map<String, Object> body = body("docType", type, "supplierId", s.supplierId(), "depotId", s.depotId(), "lines",
				lines);
		body.putAll(body(extra));
		return body;
	}

	protected Res createDoc(Api api, Map<String, Object> body) {
		return api.post("/api/purchases/documents", body);
	}

	protected Res validate(Api api, long id) {
		return api.post("/api/purchases/documents/" + id + "/validate");
	}

	/** Creates and validates; fails the test if either step is refused. */
	protected JsonNode validated(Api api, Map<String, Object> body) {
		Res created = createDoc(api, body);
		assertThat(created.status()).as("create: %s", created.body()).isEqualTo(201);
		Res validated = validate(api, created.id());
		assertThat(validated.status()).as("validate: %s", validated.body()).isEqualTo(200);
		return validated.body();
	}

	@SafeVarargs
	protected final JsonNode receipt(Shop s, Map<String, Object>... lines) {
		return validated(s.owner(), doc("RECEIPT", s, List.of(lines)));
	}

	// ---------- treasury (report 20) ----------

	/** The "CAISSE" cash box of the depot PRIN (created for every company by the onboarding CLI). */
	protected long cashBox(Shop s) {
		return idOf("treasury_account", s.companyId(), "code", "CAISSE");
	}

	/** Opens a cash session on the CAISSE (a counter sale paid in cash needs one). Returns the session id. */
	protected long openCashSession(Shop s, String openingAmount) {
		Res res = s.owner().post("/api/treasury/cash-sessions", body("accountId", cashBox(s), "openingAmount",
				new BigDecimal(openingAmount)));
		assertThat(res.status()).as("open cash session: %s", res.body()).isEqualTo(201);
		return res.id();
	}

	/** A BANK account (CARD / TRANSFER payments, cheque deposits). */
	protected long bankAccount(Shop s, String code) {
		Res res = s.owner().post("/api/treasury/accounts", body("code", code, "name", "Banque " + code, "kind", "BANK",
				"bankName", "BNA", "accountNumber", "00100" + code));
		assertThat(res.status()).as("bank account: %s", res.body()).isEqualTo(201);
		return res.id();
	}

	// ---------- direct reads (DB owner) ----------

	protected BigDecimal cmup(long productId) {
		return db.sql("SELECT cost_price FROM product WHERE id = ?").param(productId).query(BigDecimal.class).single();
	}

	protected BigDecimal stock(long depotId, long productId) {
		return db.sql("SELECT COALESCE(SUM(quantity), 0) FROM stock_level WHERE depot_id = ? AND product_id = ?")
			.params(depotId, productId).query(BigDecimal.class).single();
	}

	protected long moveCount(long productId) {
		return db.sql("SELECT COUNT(*) FROM stock_move WHERE product_id = ?").param(productId).query(Long.class)
			.single();
	}

	protected static BigDecimal dec(JsonNode node) {
		assertThat(node.isMissingNode() || node.isNull()).as("missing number").isFalse();
		return node.decimalValue();
	}

	protected static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	// ---------- running code as a user, outside HTTP ----------

	/** The tenant owner as a CurrentUser (all permissions), to call services directly. */
	protected CurrentUser ownerUser(Shop s) {
		long userId = db.sql("SELECT id FROM app_user WHERE tenant_id = ? AND is_owner").param(s.tenant().tenantId())
			.query(Long.class).single();
		Set<String> all = Set.copyOf(Arrays.stream(Permission.values()).map(Permission::code).toList());
		return new CurrentUser(userId, TenantId.of(s.tenant().tenantId()), s.companyId(), Set.of(s.depotId()), all,
				true);
	}

	/** Runs {@code work} as {@code user}, inside ONE new transaction. */
	protected <T> T inTransaction(CurrentUser user, Callable<T> work) {
		return CurrentUserContext.callAs(user, () -> new TransactionTemplate(transactionManager).execute(status -> {
			try {
				return work.call();
			}
			catch (RuntimeException ex) {
				throw ex;
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}));
	}

}
