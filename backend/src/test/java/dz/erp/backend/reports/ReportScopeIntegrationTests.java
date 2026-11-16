package dz.erp.backend.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Reports are filtered by the current company AND, for depot-bound documents, by the user's depots: a user of depot
 * PRIN never sees the sales of BLI (screen, dashboard, Excel); another company of the same tenant sees none of them.
 */
class ReportScopeIntegrationTests extends ReportsTestBase {

	@Test
	void depotAndCompanyScope() throws Exception {
		Shop s = shop("Rapports dépôts");
		Res bli = s.owner().post("/api/settings/depots", body("code", "BLI", "name", "Dépôt Blida"));
		assertThat(bli.status()).as("%s", bli.body()).isEqualTo(201);
		long p = product(s, "P", s.tva0());
		price(s, p, "100");
		stockIn(s, p, "10", "50");
		validated(s.owner(), doc("RECEIPT", s, List.of(line(p, "10", "50")), "depotId", bli.id()));
		long k = customer(s, "K");
		validatedSale(s.owner(), salesDoc("INVOICE", s, k, List.of(sale(p, "1")), "paymentMethod", "TERM"));
		validatedSale(s.owner(), salesDoc("INVOICE", s, k, List.of(sale(p, "3")), "paymentMethod", "TERM", "depotId",
				bli.id()));

		// the owner: both depots
		JsonNode all = s.owner().get("/api/reports/sales?groupBy=DEPOT&from=" + day(0) + "&to=" + day(0)).body();
		assertThat(all.at("/totalRows").asLong()).isEqualTo(2);
		assertThat(dec(all.at("/totals/ht"))).isEqualByComparingTo("400.00");
		assertThat(all.at("/rows/0/code").asString()).isEqualTo("BLI");

		// a user of PRIN only
		Api prin = loginAs(s, roleUser(s, "Rapports PRIN",
				Set.of("reports.sales", "sales.view", "reports.margins", "masterdata.cost.view", "reports.accounting_export"),
				s.depotId()));
		JsonNode mine = prin.get("/api/reports/sales?groupBy=DEPOT&from=" + day(0) + "&to=" + day(0)).body();
		assertThat(mine.at("/totalRows").asLong()).isEqualTo(1);
		assertThat(mine.at("/rows/0/code").asString()).isEqualTo("PRIN");
		assertThat(dec(mine.at("/totals/ht"))).isEqualByComparingTo("100.00");
		assertThat(dec(prin.get("/api/reports/margins?from=" + day(0) + "&to=" + day(0)).at("/totals/salesHt")))
			.isEqualByComparingTo("100.00");
		Res other = prin.get("/api/reports/sales?depotId=" + bli.id());
		assertThat(other.status()).isEqualTo(403);
		assertThat(other.code()).isEqualTo("DEPOT_NOT_ACCESSIBLE");
		JsonNode dashboard = prin.get("/api/dashboard").body();
		assertThat(dec(dashboard.at("/sales/today/ht"))).isEqualByComparingTo("100.00");
		assertThat(dashboard.at("/topCustomers/0/ht").decimalValue()).isEqualByComparingTo("100.00");
		try (XSSFWorkbook book = xlsx(prin, "/api/reports/accounting/sales-journal.xlsx", null)) {
			Sheet sheet = book.getSheetAt(0);
			int h = headerRow(sheet, "Date");
			assertThat(text(sheet.getRow(h + 2).getCell(0))).as("one invoice, then the totals").isEqualTo("Total");
			assertThat(number(sheet, h, sheet.getRow(h + 2), "Total TTC")).isEqualTo(100.0);
			boolean depotsLine = false;
			for (int i = 0; i < h; i++) {
				if (sheet.getRow(i) != null && text(sheet.getRow(i).getCell(0)).equals("Dépôts : PRIN")) {
					depotsLine = true;
				}
			}
			assertThat(depotsLine).as("the file says it is limited to PRIN").isTrue();
		}

		// a second company of the same tenant sees none of it
		long tenant = s.tenant().tenantId();
		long company2 = db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Rapports 2 SARL') RETURNING id")
			.param(tenant).query(Long.class).single();
		db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'PRIN', 'Dépôt')")
			.params(tenant, company2).update();
		assertThat(s.owner().selectCompany(company2).status()).isEqualTo(200);
		JsonNode none = s.owner().get("/api/reports/sales?groupBy=CUSTOMER&from=" + day(0) + "&to=" + day(0)).body();
		assertThat(none.at("/totalRows").asLong()).isZero();
		assertThat(dec(none.at("/totals/ht"))).isEqualByComparingTo("0");
		assertThat(dec(s.owner().get("/api/dashboard").at("/sales/today/ht"))).isEqualByComparingTo("0");
		assertThat(s.owner().get("/api/reports/accounting/vat").at("/rates").size()).isZero();
		assertThat(s.owner().get("/api/reports/purchases?depotId=" + bli.id()).at("/totalRows").asLong())
			.as("a depot of company 1: nothing").isZero();
		assertThat(s.owner().get("/api/reports/stock-moves?depotId=" + bli.id()).code()).isEqualTo("INVALID_REFERENCE");
		assertThat(s.owner().selectCompany(s.companyId()).status()).isEqualTo(200);
	}

}
