package dz.erp.backend.purchases;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;
import dz.erp.backend.platform.access.SystemRole;

/**
 * Depot access per user (shared.security.DepotAccess): a user limited to depot PRIN never sees documents of depot
 * D2 (404 NOT_FOUND, left out of the lists) and can't use D2 in a new or changed document (403
 * DEPOT_NOT_ACCESSIBLE). A transfer needs BOTH depots. The owner sees everything.
 */
class DepotAccessIntegrationTests extends DocumentTestBase {

	@Test
	void aUserLimitedToOneDepotOnlySeesAndUsesThatDepot() {
		Shop s = shop("Depot Access");
		long p = product(s, "P1", s.tva19());
		Res d2 = s.owner().post("/api/settings/depots", body("code", "D2", "name", "Dépôt 2"));
		assertThat(d2.status()).as("%s", d2.body()).isEqualTo(201);
		long depot2 = d2.id();

		// ---------- the owner prepares documents in D2 (and one in PRIN) ----------
		JsonNode order2 = validated(s.owner(), body("docType", "ORDER", "supplierId", s.supplierId(), "depotId", depot2,
				"lines", List.of(line(p, "10", "100"))));
		JsonNode receipt2 = validated(s.owner(), body("docType", "RECEIPT", "supplierId", s.supplierId(), "depotId",
				depot2, "lines", List.of(line(p, "10", "100"))));
		long draft2 = createDoc(s.owner(), body("docType", "ORDER", "supplierId", s.supplierId(), "depotId", depot2,
				"lines", List.of(line(p, "1", "1")))).id();
		long draft1 = createDoc(s.owner(), doc("ORDER", s, List.of(line(p, "1", "1")))).id();
		Res transfer = s.owner().post("/api/stock/transfers", body("fromDepotId", depot2, "toDepotId", s.depotId(),
				"lines", List.of(body("productId", p, "quantity", 1))));
		assertThat(transfer.status()).as("%s", transfer.body()).isEqualTo(201);
		Res count2 = s.owner().post("/api/stock/counts", body("kind", "COUNT", "depotId", depot2, "lines",
				List.of(body("productId", p, "countedQty", 10))));
		assertThat(count2.status()).isEqualTo(201);

		// ---------- a Gérant limited to PRIN ----------
		Api manager = login(createUser(s.tenant(), s.companyId(), SystemRole.MANAGER, s.depotId()), PASSWORD);

		// reading a D2 document = it does not exist for him
		long order2Id = order2.at("/id").asLong();
		for (Res res : List.of(manager.get("/api/purchases/documents/" + order2Id),
				manager.get("/api/purchases/documents/" + draft2),
				manager.putCurrent("/api/purchases/documents/" + draft2, doc("ORDER", s, List.of(line(p, "1", "1")))),
				manager.delete("/api/purchases/documents/" + draft2),
				manager.post("/api/purchases/documents/" + draft2 + "/validate"),
				manager.post("/api/purchases/documents/" + order2Id + "/cancel", body("reason", "x")),
				manager.get("/api/purchases/documents/" + draft2 + "/landed-costs"),
				manager.get("/api/stock/transfers/" + transfer.id()),
				manager.post("/api/stock/transfers/" + transfer.id() + "/validate"),
				manager.get("/api/stock/counts/" + count2.id()),
				manager.post("/api/stock/counts/" + count2.id() + "/validate"))) {
			assertThat(res.status()).as("%s", res.body()).isEqualTo(404);
			assertThat(res.code()).isEqualTo("NOT_FOUND");
		}

		// lists only show PRIN documents
		JsonNode list = manager.get("/api/purchases/documents").body();
		assertThat(list.at("/totalItems").asInt()).isEqualTo(1);
		assertThat(list.at("/items/0/id").asLong()).isEqualTo(draft1);
		assertThat(manager.get("/api/stock/transfers").at("/totalItems").asInt()).isZero();
		assertThat(manager.get("/api/stock/counts").at("/totalItems").asInt()).isZero();
		assertThat(manager.get("/api/purchases/receipts/not-invoiced?supplierId=" + s.supplierId()).body().size())
			.as("the D2 reception is not offered for an invoice").isZero();
		assertThat(s.owner().get("/api/purchases/receipts/not-invoiced?supplierId=" + s.supplierId()).body().size())
			.isEqualTo(1);

		// using D2 in a new or changed document: 403 DEPOT_NOT_ACCESSIBLE on the field
		Res newDoc = createDoc(manager, body("docType", "RECEIPT", "supplierId", s.supplierId(), "depotId", depot2,
				"lines", List.of(line(p, "1", "1"))));
		assertThat(newDoc.status()).isEqualTo(403);
		assertThat(newDoc.code()).isEqualTo("DEPOT_NOT_ACCESSIBLE");
		assertThat(newDoc.at("/details/field").asString()).isEqualTo("depotId");
		assertThat(newDoc.at("/details/depotId").asLong()).isEqualTo(depot2);
		Res moved = manager.putCurrent("/api/purchases/documents/" + draft1, body("docType", "ORDER", "supplierId",
				s.supplierId(), "depotId", depot2, "lines", List.of(line(p, "1", "1"))));
		assertThat(moved.code()).as("moving his draft to D2").isEqualTo("DEPOT_NOT_ACCESSIBLE");
		Res newTransfer = manager.post("/api/stock/transfers", body("fromDepotId", s.depotId(), "toDepotId", depot2,
				"lines", List.of(body("productId", p, "quantity", 1))));
		assertThat(newTransfer.status()).isEqualTo(403);
		assertThat(newTransfer.at("/details/field").asString()).as("a transfer needs BOTH depots").isEqualTo("toDepotId");
		Res newCount = manager.post("/api/stock/counts", body("kind", "COUNT", "depotId", depot2, "lines",
				List.of(body("productId", p, "countedQty", 1))));
		assertThat(newCount.code()).isEqualTo("DEPOT_NOT_ACCESSIBLE");

		// a D2 order can't be the source of his reception: he can't see it
		Res fromOrder = createDoc(manager, doc("RECEIPT", s, List.of(body("sourceLineId",
				order2.at("/lines/0/id").asLong(), "quantity", 1)), "sourceDocumentId", order2Id));
		assertThat(fromOrder.code()).isEqualTo("INVALID_REFERENCE");

		// his own depot works as before
		Res own = createDoc(manager, doc("RECEIPT", s, List.of(line(p, "2", "100"))));
		assertThat(own.status()).isEqualTo(201);
		assertThat(validate(manager, own.id()).status()).isEqualTo(200);

		// the owner is never limited (also for a depot created after his login)
		assertThat(s.owner().get("/api/purchases/documents").at("/totalItems").asInt()).isEqualTo(5);
		assertThat(s.owner().get("/api/stock/transfers/" + transfer.id()).status()).isEqualTo(200);
		assertThat(receipt2.at("/depotId").asLong()).isEqualTo(depot2);
	}

}
