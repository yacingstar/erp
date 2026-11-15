package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Opening balances (soldes initiaux, report 20 PART 1): CRUD (one per partner, never below what payments allocated to
 * it, not deleted once allocated) and the import of customers / suppliers with the optional columns "Solde initial"
 * and "Date solde initial" (written in the import's one all-or-nothing transaction; empty date = today for a new
 * balance, unchanged for an existing one; 0 = removed).
 */
class OpeningBalanceIntegrationTests extends PaymentsTestBase {

	private static final String OPENINGS = "/api/payments/opening-balances";

	private static final String CUSTOMERS = "/api/masterdata/import/customers";

	@Test
	void crudOnePerPartnerAndNeverBelowTheAllocations() {
		Shop s = shop("Pay Soldes");
		Api owner = s.owner();
		openCashSession(s, "0");
		long c1 = customer(s, "C1");
		Res created = owner.post(OPENINGS, body("customerId", c1, "amount", 1500, "balanceDate", day(-30), "notes",
				"Ancien logiciel"));
		assertThat(created.status()).as("%s", created.body()).isEqualTo(201);
		long id = created.id();
		assertThat(created.at("/partnerType").asString()).isEqualTo("CUSTOMER");
		assertThat(created.at("/partnerCode").asString()).isEqualTo("C1");
		assertThat(dec(created.at("/remaining"))).isEqualByComparingTo("1500.00");
		assertThat(created.at("/currency").asString()).isEqualTo("DZD");
		assertThat(owner.post(OPENINGS, body("customerId", c1, "amount", 10)).code()).isEqualTo("OPENING_BALANCE_EXISTS");
		assertThat(owner.post(OPENINGS, body("customerId", customer(s, "C2"), "amount", 0)).code())
			.isEqualTo("VALIDATION_ERROR");
		assertThat(owner.post(OPENINGS, body("customerId", c1, "supplierId", s.supplierId(), "amount", 5)).code())
			.isEqualTo("VALIDATION_ERROR");
		assertThat(owner.get(OPENINGS + "?partnerType=CUSTOMER&partnerId=" + c1).at("/totalItems").asInt()).isEqualTo(1);
		assertThat(exposureBalance(owner, c1)).isEqualByComparingTo("1500.00");

		// a payment of 1000.00 is allocated to it → it can't go below 1000.00 nor be deleted
		validatedPayment(owner, paymentIn(c1, "CASH", "1000", "treasuryAccountId", cashBox(s), "allocations",
				List.of(toOpening(id, "1000"))));
		Res below = owner.put(OPENINGS + "/" + id, body("amount", 900));
		assertThat(below.code()).isEqualTo("OPENING_BALANCE_BELOW_ALLOCATED");
		assertThat(dec(below.at("/details/allocated"))).isEqualByComparingTo("1000.00");
		JsonNode updated = owner.put(OPENINGS + "/" + id, body("amount", 1200)).body();
		assertThat(dec(updated.at("/allocated"))).isEqualByComparingTo("1000.00");
		assertThat(dec(updated.at("/remaining"))).isEqualByComparingTo("200.00");
		assertThat(updated.at("/balanceDate").asString()).as("date kept").isEqualTo(day(-30));
		assertThat(owner.delete(OPENINGS + "/" + id).code()).isEqualTo("OPENING_BALANCE_ALLOCATED");
		// 1200 - 1000 = 200
		assertThat(exposureBalance(owner, c1)).isEqualByComparingTo("200.00");

		// a supplier's: created and deleted (nothing allocated)
		Res supplier = owner.post(OPENINGS, body("supplierId", s.supplierId(), "amount", -250));
		assertThat(supplier.status()).isEqualTo(201);
		assertThat(supplier.at("/balanceDate").asString()).as("default today").isEqualTo(day(0));
		assertThat(owner.delete(OPENINGS + "/" + supplier.id()).status()).isEqualTo(204);
		assertThat(owner.get(OPENINGS + "/" + supplier.id()).status()).isEqualTo(404);
	}

	@Test
	void importCustomersAndSuppliersWithTheirOpeningBalance() throws IOException {
		Shop s = shop("Pay Import");
		Api owner = s.owner();
		openCashSession(s, "0");

		// templates: the two new columns, and the customer template still imports cleanly
		for (String type : List.of("customers", "suppliers")) {
			byte[] template = owner.raw("/api/masterdata/import/templates/" + type + ".xlsx").getResponse()
				.getContentAsByteArray();
			try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(template))) {
				List<String> headers = new ArrayList<>();
				workbook.getSheetAt(0).getRow(0).forEach(c -> headers.add(c.getStringCellValue()));
				assertThat(headers).as(type).contains("Solde initial", "Date solde initial");
			}
			Res preview = owner.upload("/api/masterdata/import/" + type, "modele.xlsx", template);
			assertThat(preview.at("/rowsWithErrors").asInt()).as("%s template: %s", type, preview.body()).isZero();
		}

		// commit: a decimal with a comma, empty cells, a negative amount, an ISO date, an Excel day number, no date
		Res done = owner.upload(CUSTOMERS + "?mode=commit", "clients.csv", csv("""
				Code;Nom;Solde initial;Date solde initial
				C10;Client Dix;2500,50;31/12/2025
				C11;Client Onze;;
				C12;Client Douze;-300;2025-12-31
				C13;Client Treize;100;
				C14;Client Quatorze;50;46022
				"""));
		assertThat(done.status()).as("%s", done.body()).isEqualTo(200);
		assertThat(done.at("/toCreate").asInt()).isEqualTo(5);
		assertThat(opening(s, "C10")).isEqualTo("2500.50|2025-12-31");
		assertThat(opening(s, "C11")).isNull();
		assertThat(opening(s, "C12")).isEqualTo("-300.00|2025-12-31");
		assertThat(opening(s, "C13")).as("empty date = today").isEqualTo("100.00|" + day(0));
		assertThat(opening(s, "C14")).as("Excel day 46022").isEqualTo("50.00|2025-12-31");
		long c10 = idOf("customer", s.companyId(), "code", "C10");
		assertThat(exposureBalance(owner, c10)).isEqualByComparingTo("2500.50");

		// errors, all listed by the preview; a commit with errors writes nothing
		String bad = """
				Code;Nom;Solde initial;Date solde initial
				C20;Client Vingt;abc;
				C21;Client Vingt-et-un;100;32/13/2025
				C22;Client Vingt-deux;;01/01/2026
				""";
		JsonNode preview = owner.upload(CUSTOMERS, "clients.csv", csv(bad)).body();
		assertThat(preview.at("/rowsWithErrors").asInt()).isEqualTo(3);
		assertThat(preview.at("/errors").toString()).contains("\"code\":\"INVALID_NUMBER\"")
			.contains("\"code\":\"INVALID_DATE\"").contains("\"code\":\"OPENING_BALANCE_REQUIRED\"")
			.contains("\"column\":\"Solde initial\"").contains("\"column\":\"Date solde initial\"");
		assertThat(owner.upload(CUSTOMERS + "?mode=commit", "clients.csv", csv(bad)).code()).isEqualTo("IMPORT_HAS_ERRORS");
		assertThat(db.sql("SELECT COUNT(*) FROM customer WHERE company_id = ? AND code LIKE 'C2%'").param(s.companyId())
			.query(Long.class).single()).isZero();

		// update: C10 → 3000 (date kept), C12 → 0 = removed
		Res update = owner.upload(CUSTOMERS + "?mode=commit&onExisting=update", "maj.csv", csv("""
				Code;Nom;Solde initial;Date solde initial
				C10;;3000;
				C12;;0;
				"""));
		assertThat(update.status()).as("%s", update.body()).isEqualTo(200);
		assertThat(opening(s, "C10")).isEqualTo("3000.00|2025-12-31");
		assertThat(opening(s, "C12")).isNull();

		// 2000.00 allocated to C10's balance: 1500 is refused (below the allocations) and the WHOLE file with it
		long openingC10 = db.sql("SELECT id FROM opening_balance WHERE customer_id = ?").param(c10).query(Long.class)
			.single();
		validatedPayment(owner, paymentIn(c10, "CASH", "2000", "treasuryAccountId", cashBox(s), "allocations",
				List.of(toOpening(openingC10, "2000"))));
		String below = """
				Code;Nom;Solde initial
				C30;Client Trente;100
				C10;;1500
				""";
		JsonNode refused = owner.upload(CUSTOMERS + "?onExisting=update", "maj.csv", csv(below)).body();
		assertThat(refused.at("/errors/0/row").asInt()).isEqualTo(3);
		assertThat(refused.at("/errors/0/code").asString()).isEqualTo("OPENING_BALANCE_BELOW_ALLOCATED");
		assertThat(dec(refused.at("/errors/0/params/allocated"))).isEqualByComparingTo("2000.00");
		assertThat(owner.upload(CUSTOMERS + "?mode=commit&onExisting=update", "maj.csv", csv(below)).code())
			.isEqualTo("IMPORT_HAS_ERRORS");
		assertThat(db.sql("SELECT COUNT(*) FROM customer WHERE company_id = ? AND code = 'C30'").param(s.companyId())
			.query(Long.class).single()).as("all or nothing").isZero();
		assertThat(opening(s, "C10")).isEqualTo("3000.00|2025-12-31");
		assertThat(owner.upload(CUSTOMERS + "?onExisting=update", "maj.csv", csv("Code;Nom;Solde initial\nC10;;0\n"))
			.at("/errors/0/code").asString()).isEqualTo("OPENING_BALANCE_ALLOCATED");

		// suppliers: the same columns
		Res suppliers = owner.upload("/api/masterdata/import/suppliers?mode=commit", "fournisseurs.csv", csv("""
				Code;Nom;Solde initial;Date solde initial
				S1;Fournisseur Un;4000;15/10/2025
				"""));
		assertThat(suppliers.status()).as("%s", suppliers.body()).isEqualTo(200);
		long s1 = idOf("supplier", s.companyId(), "code", "S1");
		assertThat(db.sql("SELECT amount || '|' || balance_date FROM opening_balance WHERE supplier_id = ?").param(s1)
			.query(String.class).single()).isEqualTo("4000.00|2025-10-15");
		assertThat(dec(owner.get("/api/payments/statements/suppliers/" + s1).at("/closingBalance")))
			.isEqualByComparingTo("4000.00");
	}

	/** "amount|date" of the customer's opening balance, or null (owner role read). */
	private String opening(Shop s, String customerCode) {
		return db.sql("""
				SELECT o.amount || '|' || o.balance_date FROM opening_balance o
				  JOIN customer c ON c.id = o.customer_id WHERE c.company_id = ? AND c.code = ?""")
			.params(s.companyId(), customerCode).query(String.class).optional().orElse(null);
	}

	private static byte[] csv(String text) {
		return text.getBytes(StandardCharsets.UTF_8);
	}

}
