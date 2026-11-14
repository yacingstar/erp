package dz.erp.backend.purchases;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;

/** GET /api/purchases/last-price: the default price of a new purchase line. */
class PurchaseLastPriceIntegrationTests extends DocumentTestBase {

	private JsonNode last(Api api, long productId, Long packagingId, Long supplierId) {
		String url = "/api/purchases/last-price?productId=" + productId
				+ (packagingId == null ? "" : "&packagingId=" + packagingId)
				+ (supplierId == null ? "" : "&supplierId=" + supplierId);
		Res res = api.get(url);
		assertThat(res.status()).as("%s", res.body()).isEqualTo(200);
		return res.body();
	}

	@Test
	void latestValidatedPriceOfTheSupplierElseOfAnySupplier() {
		Shop s = shop("Last Price");
		Api owner = s.owner();
		long a = product(s, "A", s.tva19());
		long never = product(s, "N", s.tva19());
		long carton = owner.post("/api/masterdata/products/" + a + "/packagings", body("name", "Carton", "qtyPerPackage", 6))
			.id();
		long f2 = supplier(s, "F2");
		long f3 = supplier(s, "F3");

		receipt(s, line(a, "1", "100"));                                              // F1, 100
		validated(owner, doc("INVOICE", s, List.of(line(a, "1", "110")), "supplierInvoiceNumber", "F1-9",
				"supplierInvoiceDate", "2026-01-10"));                                 // F1, 110 (later)
		Map<String, Object> other = doc("RECEIPT", s, List.of(line(a, "1", "120")));
		other.put("supplierId", f2);
		validated(owner, other);                                                       // F2, 120 (latest)
		// not counted: a draft, a cancelled reception
		createDoc(owner, doc("RECEIPT", s, List.of(line(a, "1", "999"))));
		long cancelled = validated(owner, doc("RECEIPT", s, List.of(line(a, "1", "555")))).at("/id").asLong();
		assertThat(owner.post("/api/purchases/documents/" + cancelled + "/cancel", body("reason", "erreur")).status())
			.isEqualTo(200);

		JsonNode f1Price = last(owner, a, null, s.supplierId());
		assertThat(f1Price.at("/found").asBoolean()).isTrue();
		assertThat(dec(f1Price.at("/unitPriceHt"))).as("F1's latest").isEqualByComparingTo("110");
		assertThat(f1Price.at("/sameSupplier").asBoolean()).isTrue();
		assertThat(f1Price.at("/docType").asString()).isEqualTo("INVOICE");

		JsonNode fallback = last(owner, a, null, f3);
		assertThat(dec(fallback.at("/unitPriceHt"))).as("F3 never delivered A: any supplier's latest")
			.isEqualByComparingTo("120");
		assertThat(fallback.at("/sameSupplier").asBoolean()).isFalse();
		assertThat(fallback.at("/supplierId").asLong()).isEqualTo(f2);
		assertThat(dec(last(owner, a, null, null).at("/unitPriceHt"))).isEqualByComparingTo("120");

		assertThat(last(owner, a, carton, s.supplierId()).at("/found").asBoolean()).as("no carton bought yet").isFalse();
		JsonNode none = last(owner, never, null, s.supplierId());
		assertThat(none.at("/found").asBoolean()).isFalse();
		assertThat(none.at("/unitPriceHt").isMissingNode()).isTrue();
		assertThat(owner.get("/api/purchases/last-price?productId=999999999").code()).isEqualTo("INVALID_REFERENCE");
	}

}
