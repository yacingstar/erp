package dz.erp.backend.purchases;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;
import dz.erp.backend.platform.access.SystemRole;

/** Who may do what (permissions, cost visibility) and company isolation for purchases and stock. */
class PurchaseStockAccessIntegrationTests extends DocumentTestBase {

	@Test
	void warehouseKeeperPreparesButDoesNotValidateAndNeverSeesCosts() {
		Shop s = shop("Access Magasinier");
		long p = product(s, "P1", s.tva19());
		Api keeper = login(createUser(s.tenant(), s.companyId(), SystemRole.WAREHOUSE_KEEPER), PASSWORD);
		Api manager = login(createUser(s.tenant(), s.companyId(), SystemRole.MANAGER), PASSWORD);

		// the Magasinier creates a reception draft, can't validate it; the Gérant validates
		Res draft = createDoc(keeper, doc("RECEIPT", s, List.of(line(p, "10", "100"))));
		assertThat(draft.status()).isEqualTo(201);
		assertThat(validate(keeper, draft.id()).status()).isEqualTo(403);
		assertThat(keeper.post("/api/purchases/documents/" + draft.id() + "/cancel", body("reason", "x")).status())
			.isEqualTo(403);
		JsonNode validated = validate(manager, draft.id()).body();
		assertThat(dec(validated.at("/lines/0/unitCost"))).as("the Gérant sees costs").isEqualByComparingTo("100");

		// no cost for the Magasinier: purchase line, stock card, count line, valuation
		JsonNode seen = keeper.get("/api/purchases/documents/" + draft.id()).body();
		assertThat(seen.at("/lines/0/unitPriceHt").isMissingNode()).as("he typed the price").isFalse();
		assertThat(seen.at("/lines/0/unitCost").isMissingNode()).isTrue();
		JsonNode card = keeper.get("/api/stock/products/" + p + "/card").body();
		assertThat(card.at("/moves/items/0/quantity").isMissingNode()).isFalse();
		assertThat(card.at("/moves/items/0/unitCost").isMissingNode()).isTrue();
		assertThat(manager.get("/api/stock/products/" + p + "/card").at("/moves/items/0/unitCost").isMissingNode()).isFalse();
		assertThat(keeper.get("/api/stock/valuation").status()).isEqualTo(403);
		assertThat(manager.get("/api/stock/valuation").status()).isEqualTo(200);
		assertThat(keeper.get("/api/masterdata/products/" + p).at("/costPrice").isMissingNode()).isTrue();

		Res count = keeper.post("/api/stock/counts", body("kind", "COUNT", "depotId", s.depotId(), "lines",
				List.of(body("productId", p, "countedQty", 9))));
		assertThat(count.status()).isEqualTo(201);
		JsonNode countDone = keeper.post("/api/stock/counts/" + count.id() + "/validate").body();
		assertThat(countDone.at("/lines/0/unitCost").isMissingNode()).isTrue();
		assertThat(keeper.post("/api/stock/counts", body("kind", "INITIAL", "depotId", s.depotId(), "lines",
				List.of(body("productId", p, "countedQty", 1, "unitCost", 5)))).status())
			.as("an opening stock types costs").isEqualTo(403);

		// credit notes need purchases.credit_note
		assertThat(createDoc(keeper, doc("CREDIT_NOTE", s, List.of(line(p, "1", "1")), "sourceDocumentId", draft.id()))
			.status()).isEqualTo(403);

		// a Commercial has no purchases.view and no stock.transfer
		Api salesperson = login(createUser(s.tenant(), s.companyId(), SystemRole.SALESPERSON), PASSWORD);
		assertThat(salesperson.get("/api/purchases/documents").status()).isEqualTo(403);
		assertThat(salesperson.get("/api/stock/levels").status()).as("stock.view").isEqualTo(200);
		assertThat(salesperson.post("/api/stock/transfers", body("fromDepotId", s.depotId(), "toDepotId", s.depotId(),
				"lines", List.of())).status()).isEqualTo(403);
	}

	@Test
	void documentsAndStockOfAnotherCompanyAreNotFound() {
		Shop s = shop("Access Isolation");
		long company1 = s.companyId();
		// second company of the same tenant, with what a reception needs
		long company2 = db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Iso 2 SARL') RETURNING id")
			.param(s.tenant().tenantId()).query(Long.class).single();
		long depot2 = db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'PRIN', 'Dépôt 2') RETURNING id")
			.params(s.tenant().tenantId(), company2).query(Long.class).single();
		db.sql("INSERT INTO unit (tenant_id, company_id, code, name_fr) VALUES (?, ?, 'PCS', 'Pièce')")
			.params(s.tenant().tenantId(), company2).update();
		db.sql("INSERT INTO tax_rate (tenant_id, company_id, code, name, rate) VALUES (?, ?, 'TVA19', 'TVA 19%', 19)")
			.params(s.tenant().tenantId(), company2).update();
		Api owner = owner(s.tenant());
		owner.selectCompany(company2);
		long supplier2 = owner.post("/api/masterdata/suppliers", body("code", "F9", "name", "Fournisseur 2")).id();
		long product2 = owner.post("/api/masterdata/products", body("code", "X2", "nameFr", "Produit 2", "baseUnitId",
				idOf("unit", company2, "code", "PCS"), "taxRateId", idOf("tax_rate", company2, "code", "TVA19"))).id();
		Res r2 = owner.post("/api/purchases/documents", body("docType", "RECEIPT", "supplierId", supplier2, "depotId", depot2,
				"lines", List.of(line(product2, "5", "10"))));
		JsonNode receipt2 = owner.post("/api/purchases/documents/" + r2.id() + "/validate").body();
		assertThat(receipt2.at("/number").asString()).as("company 2 has no series yet: created on demand").matches("BR-\\d{4}-00001");
		long draft2 = owner.post("/api/purchases/documents", body("docType", "ORDER", "supplierId", supplier2, "depotId",
				depot2, "lines", List.of(line(product2, "1", "1")))).id();
		long count2 = owner.post("/api/stock/counts", body("kind", "COUNT", "depotId", depot2, "lines",
				List.of(body("productId", product2, "countedQty", 5)))).id();

		// ---------- back in company 1 ----------
		owner.selectCompany(company1);
		for (Res res : List.of(owner.get("/api/purchases/documents/" + r2.id()),
				owner.post("/api/purchases/documents/" + draft2 + "/validate"),
				owner.post("/api/purchases/documents/" + r2.id() + "/cancel", body("reason", "x")),
				owner.delete("/api/purchases/documents/" + draft2),
				owner.putCurrent("/api/purchases/documents/" + draft2, body("docType", "ORDER", "supplierId", s.supplierId(),
						"depotId", s.depotId(), "lines", List.of())),
				owner.get("/api/purchases/documents/" + draft2 + "/landed-costs"),
				owner.get("/api/stock/counts/" + count2),
				owner.post("/api/stock/counts/" + count2 + "/validate"),
				owner.get("/api/stock/products/" + product2 + "/card"))) {
			assertThat(res.status()).as("%s", res.body()).isEqualTo(404);
			assertThat(res.code()).isEqualTo("NOT_FOUND");
		}
		assertThat(owner.get("/api/purchases/documents").at("/totalItems").asInt()).isZero();
		assertThat(owner.get("/api/stock/levels").at("/totalItems").asInt()).isZero();
		assertThat(owner.get("/api/stock/valuation").at("/totalItems").asInt()).isZero();
		assertThat(owner.get("/api/purchases/receipts/not-invoiced?supplierId=" + supplier2).body().size()).isZero();
		// references to company 2 from company 1
		assertThat(createDoc(owner, doc("RECEIPT", s, List.of(line(product2, "1", "1")))).code()).isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post("/api/purchases/documents", body("docType", "RECEIPT", "supplierId", supplier2, "depotId",
				s.depotId(), "lines", List.of())).code()).isEqualTo("INVALID_REFERENCE");
		assertThat(owner.post("/api/stock/transfers", body("fromDepotId", depot2, "toDepotId", s.depotId(), "lines",
				List.of())).code()).isEqualTo("INVALID_REFERENCE");
		assertThat(owner.get("/api/stock/fefo?productId=" + product2 + "&depotId=" + s.depotId() + "&quantity=1").code())
			.isEqualTo("INVALID_REFERENCE");

		// company 2 still sees its own
		owner.selectCompany(company2);
		assertThat(owner.get("/api/stock/levels").at("/totalItems").asInt()).isEqualTo(1);
		assertThat(owner.get("/api/purchases/documents").at("/totalItems").asInt()).isEqualTo(2);
	}

}
