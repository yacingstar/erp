package dz.erp.backend.reports;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.YearMonth;
import java.util.List;
import java.util.Set;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/**
 * Dashboard, reports and accountant exports on ONE small dataset whose numbers are checked by hand (report 23).
 * <pre>
 * products   A  TVA 19 %, Gros 100.00, cost 60 (family Boissons)      B  TVA 9 %, Gros 50.00, cost 35, minimum 1000
 *            L  lots L1 (expires in 10 days, 5 pcs) and L2 (in 60 days)
 * customers  C1 normal, C2 TVA-exempt; stamp duty bracket 1 % min 5.00
 * today      inv1 C1 A x10 + B x4 (TERM, due +30): HT 1200, TVA 190 + 18 = 208, TTC 1408
 *            inv2 C2 A x5 (exempt, due +30):      HT 500, TVA 0, TTC 500
 *            inv3 C1 B x2 (CASH):                 HT 100, TVA 9, stamp 5.00, TTC 114
 *            cn1  credit note of inv1, A x2 back:  HT -200, TVA -38, TTC -238
 *            supplier invoice F-001 A x1 at 60 (due +3): HT 60, TVA 11.40, TTC 71.40
 *            payment IN cash 84 (C1, on inv3), cheque IN 200 (C2, due +5, not allocated)
 * day -40    inv0 C2 A x1 (due -10): HT 100 (outside the month, overdue)
 *
 * today's sales: HT 1600, TVA 179, TTC (no stamp) 1779, TTC 1784, 3 invoices + 1 credit note
 *   A: qty 13, HT 1300, TVA 152, cost 780, margin 520 (40 %)   B: qty 6, HT 300, TVA 27, cost 210, margin 90 (30 %)
 *   cost 990, margin 610, 38.13 %
 * receivables: C1 1408 + 114 - 238 - 84 = 1200, C2 500 + 100 - 200 = 400 -> 1600, overdue 100 (inv0)
 * TVA of the month: collected 9 % 27 + 19 % 152 = 179, deductible 19 % 11.40, net 167.60, stamp 5.00
 * </pre>
 */
class ReportsIntegrationTests extends ReportsTestBase {

	private Shop s;

	private long a;

	private long b;

	private long c1;

	private long c2;

	private long familyId;

	private long inv3Id;

	private String cnNumber;

	@BeforeAll
	void dataset() {
		s = shop("Rapports A");
		a = product(s, "A", s.tva19());
		b = product(s, "B", s.tva9());
		long l = product(s, "L", s.tva19(), true, true);
		familyId = s.owner().post("/api/masterdata/families", body("name", "Boissons")).id();
		db.sql("UPDATE product SET family_id = ? WHERE id = ?").params(familyId, a).update();
		db.sql("UPDATE product SET min_stock = 1000 WHERE id = ?").param(b).update();
		price(s, a, "100");
		price(s, b, "50");
		stockIn(s, a, "100", "60");
		stockIn(s, b, "100", "35");
		stockInLot(s, l, "5", "10", "L1", day(10));
		stockInLot(s, l, "5", "10", "L2", day(60));
		c1 = customer(s, "C1");
		c2 = customer(s, "C2", "tvaExempt", true);
		assertThat(s.owner().post("/api/settings/stamp-duty-brackets", body("validFrom", "2020-01-01", "amountFrom",
				d("0"), "amountTo", null, "ratePct", d("1"), "minAmount", d("5"))).status()).isEqualTo(201);

		validated(s.owner(), doc("INVOICE", s, List.of(line(a, "1", "60")), "supplierInvoiceNumber", "F-001",
				"supplierInvoiceDate", day(0), "dueDate", day(3), "stampDuty", 0, "paymentMethod", "TERM"));

		validatedSale(s.owner(), salesDoc("INVOICE", s, c2, List.of(sale(a, "1")), "paymentMethod", "TERM", "docDate",
				day(-40), "dueDate", day(-10)));
		JsonNode inv1 = validatedSale(s.owner(), salesDoc("INVOICE", s, c1, List.of(sale(a, "10"), sale(b, "4")),
				"paymentMethod", "TERM", "dueDate", day(30)));
		assertThat(dec(inv1.at("/totals/totalTtc"))).isEqualByComparingTo("1408.00");
		JsonNode inv2 = validatedSale(s.owner(), salesDoc("INVOICE", s, c2, List.of(sale(a, "5")), "paymentMethod", "TERM",
				"dueDate", day(30)));
		assertThat(dec(inv2.at("/totals/totalTtc"))).isEqualByComparingTo("500.00");
		JsonNode inv3 = validatedSale(s.owner(), salesDoc("INVOICE", s, c1, List.of(sale(b, "2")), "paymentMethod", "CASH"));
		assertThat(dec(inv3.at("/totals/stampDuty"))).isEqualByComparingTo("5.00");
		assertThat(dec(inv3.at("/totals/totalTtc"))).isEqualByComparingTo("114.00");
		inv3Id = inv3.at("/id").asLong();
		JsonNode cn = validatedSale(s.owner(), salesDoc("CREDIT_NOTE", s, c1,
				List.of(body("sourceLineId", inv1.at("/lines/0/id").asLong(), "quantity", 2)), "sourceDocumentId",
				inv1.at("/id").asLong(), "returnsGoods", true));
		assertThat(dec(cn.at("/totals/totalTtc"))).isEqualByComparingTo("238.00");
		cnNumber = cn.at("/number").asString();

		openCashSession(s, "0");
		payment(body("direction", "IN", "customerId", c1, "method", "CASH", "amount", d("84"), "treasuryAccountId",
				cashBox(s), "allocations", List.of(body("invoiceId", inv3Id, "amount", d("84")))));
		payment(body("direction", "IN", "customerId", c2, "method", "CHEQUE", "amount", d("200"), "instrumentNumber",
				"CHQ-77", "instrumentBank", "BNA", "instrumentDueDate", day(5)));
	}

	private void payment(java.util.Map<String, Object> body) {
		Res created = s.owner().post("/api/payments/payments", body);
		assertThat(created.status()).as("payment: %s", created.body()).isEqualTo(201);
		Res validated = s.owner().post("/api/payments/payments/" + created.id() + "/validate");
		assertThat(validated.status()).as("validate payment: %s", validated.body()).isEqualTo(200);
	}

	private String today(String url) {
		return url + (url.contains("?") ? "&" : "?") + "from=" + day(0) + "&to=" + day(0);
	}

	// ---------- dashboard ----------

	@Test
	void dashboardValuesAreTheHandCheckedNumbers() {
		JsonNode d = s.owner().get("/api/dashboard").body();
		assertThat(dec(d.at("/sales/today/ht"))).isEqualByComparingTo("1600.00");
		assertThat(dec(d.at("/sales/today/ttc"))).isEqualByComparingTo("1784.00");
		assertThat(d.at("/sales/today/documents").asLong()).isEqualTo(3);
		assertThat(dec(d.at("/sales/month/ht"))).as("inv0 is in an earlier month").isEqualByComparingTo("1600.00");
		assertThat(dec(d.at("/sales/sameMonthLastYear/ht"))).isEqualByComparingTo("0");
		assertThat(d.at("/sales/lastYearTo").asString()).isEqualTo(today().minusYears(1).toString());

		assertThat(dec(d.at("/margin/salesHt"))).isEqualByComparingTo("1600.00");
		assertThat(dec(d.at("/margin/cost"))).isEqualByComparingTo("990.00");
		assertThat(dec(d.at("/margin/margin"))).isEqualByComparingTo("610.00");
		assertThat(dec(d.at("/margin/marginPct"))).isEqualByComparingTo("38.13");

		assertThat(dec(d.at("/cash/total"))).isEqualByComparingTo("84.00");
		assertThat(d.at("/cash/accounts").asInt()).isEqualTo(1);
		assertThat(dec(d.at("/receivables/total"))).isEqualByComparingTo("1600.00");
		assertThat(dec(d.at("/receivables/overdue"))).isEqualByComparingTo("100.00");
		assertThat(dec(d.at("/payablesDue/amount"))).isEqualByComparingTo("71.40");
		assertThat(d.at("/payablesDue/invoices").asInt()).isEqualTo(1);
		assertThat(dec(d.at("/instrumentsDue/receivedAmount"))).isEqualByComparingTo("200.00");
		assertThat(d.at("/instrumentsDue/received").asInt()).isEqualTo(1);
		assertThat(d.at("/instrumentsDue/issued").asInt()).isZero();
		assertThat(d.at("/stock/belowMinimum").asLong()).as("B in PRIN: 94 < 1000").isEqualTo(1);
		assertThat(d.at("/stock/expiringLots/lots").asLong()).as("L1 only").isEqualTo(1);
		assertThat(d.at("/stock/expiringLots/firstExpiry").asString()).isEqualTo(day(10));

		JsonNode perDay = d.at("/salesPerDay");
		assertThat(perDay.size()).isEqualTo(30);
		assertThat(perDay.get(29).at("/day").asString()).isEqualTo(day(0));
		assertThat(dec(perDay.get(29).at("/ht"))).isEqualByComparingTo("1600.00");
		assertThat(dec(perDay.get(0).at("/ht"))).isEqualByComparingTo("0");
		assertThat(d.at("/topProducts").size()).isEqualTo(2);
		assertThat(d.at("/topProducts/0/code").asString()).isEqualTo("A");
		assertThat(dec(d.at("/topProducts/0/ht"))).isEqualByComparingTo("1300.00");
		assertThat(dec(d.at("/topProducts/0/quantity"))).isEqualByComparingTo("13");
		assertThat(d.at("/topCustomers/0/code").asString()).isEqualTo("C1");
		assertThat(dec(d.at("/topCustomers/0/ht"))).isEqualByComparingTo("1100.00");
		assertThat(dec(d.at("/topCustomers/1/ht"))).isEqualByComparingTo("500.00");
	}

	@Test
	void dashboardTilesNeedTheirPermissionAndMarginsNeedCostView() {
		Api seller = loginAs(s, roleUser(s, "Rapports ventes sans coûts",
				Set.of("reports.sales", "reports.margins", "reports.stock", "masterdata.view"), null));
		JsonNode d = seller.get("/api/dashboard").body();
		assertThat(dec(d.at("/sales/today/ht"))).isEqualByComparingTo("1600.00");
		assertThat(d.at("/topProducts").size()).isEqualTo(2);
		for (String hidden : List.of("margin", "cash", "receivables", "payablesDue", "instrumentsDue", "stock")) {
			assertThat(d.get(hidden).isNull()).as("tile %s", hidden).isTrue();
		}
		// margins without masterdata.cost.view: refused, on screen and in Excel
		assertThat(seller.get(today("/api/reports/margins")).status()).isEqualTo(403);
		assertThat(seller.raw(today("/api/reports/margins.xlsx")).getResponse().getStatus()).isEqualTo(403);
		// stock movements without cost.view: quantities yes, values no
		JsonNode moves = seller.get(today("/api/reports/stock-moves?groupBy=TYPE")).body();
		assertThat(moves.at("/totals/moves").asLong()).isEqualTo(11);
		assertThat(moves.at("/totals/valueIn").isNull()).isTrue();
		assertThat(moves.at("/rows/0/valueOut").isNull()).isTrue();
		// no treasury permission: no cash journal
		assertThat(seller.get("/api/reports/cash-journal?accountId=" + cashBox(s)).status()).isEqualTo(403);
		assertThat(seller.raw("/api/reports/accounting/vat.xlsx").getResponse().getStatus()).isEqualTo(403);

		Api nobody = loginAs(s, roleUser(s, "Aucun rapport", Set.of("masterdata.view"), null));
		JsonNode empty = nobody.get("/api/dashboard").body();
		assertThat(empty.get("sales").isNull()).isTrue();
		assertThat(empty.get("salesPerDay").isNull()).isTrue();
		assertThat(nobody.get(today("/api/reports/sales")).status()).isEqualTo(403);
	}

	// ---------- reports ----------

	@Test
	void salesReportTotalsWithCreditNotesSubtracted() {
		JsonNode byProduct = s.owner().get(today("/api/reports/sales?groupBy=PRODUCT")).body();
		assertThat(dec(byProduct.at("/totals/ht"))).isEqualByComparingTo("1600.00");
		assertThat(dec(byProduct.at("/totals/tva"))).isEqualByComparingTo("179.00");
		assertThat(dec(byProduct.at("/totals/ttc"))).isEqualByComparingTo("1779.00");
		assertThat(byProduct.at("/totals/documents").asLong()).isEqualTo(4);
		assertThat(byProduct.at("/totalRows").asLong()).isEqualTo(2);
		assertThat(byProduct.at("/rows/0/code").asString()).isEqualTo("A");
		assertThat(dec(byProduct.at("/rows/0/quantity"))).as("10 + 5 - 2 returned").isEqualByComparingTo("13");
		assertThat(dec(byProduct.at("/rows/0/ht"))).isEqualByComparingTo("1300.00");
		assertThat(dec(byProduct.at("/rows/0/tva"))).isEqualByComparingTo("152.00");
		assertThat(dec(byProduct.at("/rows/1/ht"))).isEqualByComparingTo("300.00");
		assertThat(dec(byProduct.at("/rows/1/tva"))).isEqualByComparingTo("27.00");
		assertThat(byProduct.at("/rows/1/unit").asString()).isEqualTo("PCS");

		JsonNode byCustomer = s.owner().get(today("/api/reports/sales?groupBy=CUSTOMER")).body();
		assertThat(byCustomer.at("/rows/0/code").asString()).isEqualTo("C1");
		assertThat(dec(byCustomer.at("/rows/0/ht"))).as("1200 + 100 - 200").isEqualByComparingTo("1100.00");
		assertThat(dec(byCustomer.at("/rows/0/tva"))).isEqualByComparingTo("179.00");
		assertThat(byCustomer.at("/rows/0/quantity").isNull()).isTrue();
		assertThat(dec(byCustomer.at("/rows/1/tva"))).as("exempt customer").isEqualByComparingTo("0");

		JsonNode byFamily = s.owner().get(today("/api/reports/sales?groupBy=FAMILY")).body();
		assertThat(byFamily.at("/rows/0/label").asString()).isEqualTo("Boissons");
		assertThat(dec(byFamily.at("/rows/0/ht"))).isEqualByComparingTo("1300.00");
		assertThat(byFamily.at("/rows/1/key").asString()).isEqualTo("none");
		assertThat(dec(byFamily.at("/totals/ht"))).isEqualByComparingTo("1600.00");

		JsonNode byDay = s.owner().get("/api/reports/sales?groupBy=DAY&from=" + day(-45) + "&to=" + day(0)).body();
		assertThat(byDay.at("/totalRows").asLong()).isEqualTo(2);
		assertThat(byDay.at("/rows/0/key").asString()).isEqualTo(day(-40));
		assertThat(dec(byDay.at("/totals/ht"))).isEqualByComparingTo("1700.00");

		assertThat(dec(s.owner().get(today("/api/reports/sales?groupBy=DEPOT")).at("/rows/0/ht"))).isEqualByComparingTo("1600.00");
		JsonNode bySeller = s.owner().get(today("/api/reports/sales?groupBy=VALIDATED_BY")).body();
		assertThat(bySeller.at("/rows/0/label").asString()).isNotBlank();
		assertThat(dec(bySeller.at("/rows/0/ht"))).isEqualByComparingTo("1600.00");

		// filters
		assertThat(dec(s.owner().get(today("/api/reports/sales?groupBy=MONTH&customerId=" + c2)).at("/totals/ht")))
			.isEqualByComparingTo("500.00");
		JsonNode boissons = s.owner().get(today("/api/reports/sales?groupBy=PRODUCT&familyId=" + familyId)).body();
		assertThat(boissons.at("/totalRows").asLong()).isEqualTo(1);
		assertThat(dec(boissons.at("/totals/tva"))).isEqualByComparingTo("152.00");
		// paging: one row per page, the totals stay those of every row
		JsonNode page2 = s.owner().get(today("/api/reports/sales?groupBy=PRODUCT&page=1&size=1")).body();
		assertThat(page2.at("/rows").size()).isEqualTo(1);
		assertThat(page2.at("/rows/0/code").asString()).isEqualTo("B");
		assertThat(page2.at("/totalPages").asInt()).isEqualTo(2);
		assertThat(dec(page2.at("/totals/ht"))).isEqualByComparingTo("1600.00");
		assertThat(s.owner().get("/api/reports/sales?groupBy=COLOR").code()).isEqualTo("VALIDATION_ERROR");
		assertThat(s.owner().get("/api/reports/sales?from=" + day(0) + "&to=" + day(-1)).code())
			.isEqualTo("VALIDATION_ERROR");
	}

	@Test
	void marginReport() {
		JsonNode byProduct = s.owner().get(today("/api/reports/margins?groupBy=PRODUCT")).body();
		assertThat(dec(byProduct.at("/rows/0/salesHt"))).isEqualByComparingTo("1300.00");
		assertThat(dec(byProduct.at("/rows/0/cost"))).as("(10 + 5 - 2) x 60").isEqualByComparingTo("780.00");
		assertThat(dec(byProduct.at("/rows/0/margin"))).isEqualByComparingTo("520.00");
		assertThat(dec(byProduct.at("/rows/0/marginPct"))).isEqualByComparingTo("40.00");
		assertThat(dec(byProduct.at("/rows/1/cost"))).isEqualByComparingTo("210.00");
		assertThat(dec(byProduct.at("/rows/1/marginPct"))).isEqualByComparingTo("30.00");
		assertThat(dec(byProduct.at("/totals/cost"))).isEqualByComparingTo("990.00");
		assertThat(dec(byProduct.at("/totals/margin"))).isEqualByComparingTo("610.00");
		assertThat(dec(byProduct.at("/totals/marginPct"))).isEqualByComparingTo("38.13");

		JsonNode byCustomer = s.owner().get(today("/api/reports/margins?groupBy=CUSTOMER")).body();
		assertThat(dec(byCustomer.at("/rows/0/cost"))).as("C1: 600 + 140 + 70 - 120").isEqualByComparingTo("690.00");
		assertThat(dec(byCustomer.at("/rows/0/margin"))).isEqualByComparingTo("410.00");
		JsonNode byFamily = s.owner().get(today("/api/reports/margins?groupBy=FAMILY")).body();
		assertThat(dec(byFamily.at("/rows/0/margin"))).isEqualByComparingTo("520.00");
		assertThat(dec(byFamily.at("/totals/margin"))).isEqualByComparingTo("610.00");
	}

	@Test
	void purchaseReportCountsInvoicesNotReceptions() {
		JsonNode bySupplier = s.owner().get(today("/api/reports/purchases?groupBy=SUPPLIER")).body();
		assertThat(bySupplier.at("/totalRows").asLong()).isEqualTo(1);
		assertThat(bySupplier.at("/rows/0/code").asString()).isEqualTo("F1");
		assertThat(dec(bySupplier.at("/totals/ht"))).as("the receptions are not purchases yet").isEqualByComparingTo("60.00");
		assertThat(dec(bySupplier.at("/totals/tva"))).isEqualByComparingTo("11.40");
		assertThat(dec(bySupplier.at("/totals/ttc"))).isEqualByComparingTo("71.40");
		JsonNode byProduct = s.owner().get(today("/api/reports/purchases?groupBy=PRODUCT")).body();
		assertThat(dec(byProduct.at("/rows/0/quantity"))).isEqualByComparingTo("1");
	}

	@Test
	void stockMovesReport() {
		JsonNode byType = s.owner().get(today("/api/reports/stock-moves?groupBy=TYPE")).body();
		assertThat(byType.at("/totals/moves").asLong()).as("5 in + 5 sales (inv0 left the stock today too) + 1 return").isEqualTo(11);
		assertThat(dec(byType.at("/totals/valueIn"))).as("6000 + 3500 + 50 + 50 + 60 + 120").isEqualByComparingTo("9780.00");
		assertThat(dec(byType.at("/totals/valueOut"))).as("600 + 140 + 300 + 70 + 60 (inv0)").isEqualByComparingTo("1170.00");
		assertThat(dec(byType.at("/totals/valueNet"))).isEqualByComparingTo("8610.00");
		JsonNode sale = null;
		for (JsonNode row : byType.at("/rows")) {
			if (row.at("/key").asString().equals("SALE_OUT")) {
				sale = row;
			}
		}
		assertThat(sale).isNotNull();
		assertThat(dec(sale.at("/qtyOut"))).isEqualByComparingTo("22");
		assertThat(dec(sale.at("/qtyNet"))).isEqualByComparingTo("-22");
		JsonNode onlyReturns = s.owner().get(today("/api/reports/stock-moves?groupBy=PRODUCT&moveType=SALE_RETURN_IN")).body();
		assertThat(onlyReturns.at("/rows/0/code").asString()).isEqualTo("A");
		assertThat(dec(onlyReturns.at("/rows/0/qtyIn"))).isEqualByComparingTo("2");
		assertThat(s.owner().get(today("/api/reports/stock-moves?moveType=GIFT")).code()).isEqualTo("VALIDATION_ERROR");
	}

	@Test
	void cashJournal() {
		JsonNode j = s.owner().get(today("/api/reports/cash-journal?accountId=" + cashBox(s))).body();
		assertThat(dec(j.at("/openingBalance"))).isEqualByComparingTo("0");
		assertThat(j.at("/page/totalRows").asLong()).as("session opening + the cash payment").isEqualTo(2);
		assertThat(j.at("/page/rows/0/rowType").asString()).isEqualTo("SESSION_OPEN");
		assertThat(j.at("/page/rows/1/kind").asString()).isEqualTo("PAYMENT_IN");
		assertThat(j.at("/page/rows/1/partnerName").asString()).isEqualTo("Client C1");
		assertThat(dec(j.at("/page/rows/1/balance"))).isEqualByComparingTo("84.00");
		assertThat(dec(j.at("/page/totals/amountIn"))).isEqualByComparingTo("84.00");
		assertThat(dec(j.at("/page/totals/balance"))).isEqualByComparingTo("84.00");

		XSSFWorkbook book = xlsx(s.owner(), today("/api/reports/cash-journal.xlsx?accountId=" + cashBox(s)), "journal-caisse.xlsx");
		Sheet sheet = book.getSheetAt(0);
		int h = headerRow(sheet, "Date / heure");
		assertThat(texts(sheet.getRow(h))).contains("Entrée", "Sortie", "Solde", "Écart");
		assertThat(cellText(sheet, h, sheet.getRow(h + 1), "Type")).isEqualTo("Ouverture de session");
		assertThat(cellText(sheet, h, sheet.getRow(h + 2), "Type")).isEqualTo("Encaissement");
		Row totals = sheet.getRow(h + 3);
		assertThat(text(totals.getCell(0))).isEqualTo("Total");
		assertThat(number(sheet, h, totals, "Solde")).isCloseTo(84.0, within(0.001));
	}

	// ---------- Excel of the report screens ----------

	@Test
	void salesReportExcelHasTheScreenColumnsInFrenchAndArabic() throws Exception {
		try (XSSFWorkbook fr = xlsx(s.owner(), today("/api/reports/sales.xlsx?groupBy=PRODUCT&lang=fr"), "ventes-fr.xlsx")) {
			Sheet sheet = fr.getSheetAt(0);
			assertThat(sheet.isRightToLeft()).isFalse();
			int h = headerRow(sheet, "Code");
			assertThat(texts(sheet.getRow(h))).containsExactly("Code", "Produit", "Quantité", "Unité", "Nb documents",
					"Montant HT", "TVA", "TTC (hors timbre)");
			assertThat(text(sheet.getRow(h + 1).getCell(0))).isEqualTo("A");
			Row totals = sheet.getRow(h + 3);
			assertThat(text(totals.getCell(0))).isEqualTo("Total");
			assertThat(number(sheet, h, totals, "Montant HT")).isCloseTo(1600.0, within(0.001));
			assertThat(number(sheet, h, totals, "TVA")).isCloseTo(179.0, within(0.001));
			assertThat(number(sheet, h, totals, "TTC (hors timbre)")).isCloseTo(1779.0, within(0.001));
		}
		try (XSSFWorkbook ar = xlsx(s.owner(), today("/api/reports/sales.xlsx?groupBy=CUSTOMER&lang=ar"), "ventes-ar.xlsx")) {
			Sheet sheet = ar.getSheetAt(0);
			assertThat(sheet.isRightToLeft()).isTrue();
			int h = headerRow(sheet, "الرمز");
			assertThat(texts(sheet.getRow(h))).contains("الزبون", "المبلغ خارج الرسم");
		}
		// the English interface sends lang=en: exports stay French (legal use in Algeria), no error
		try (XSSFWorkbook en = xlsx(s.owner(), today("/api/reports/sales.xlsx?groupBy=PRODUCT&lang=en"), null)) {
			Sheet sheet = en.getSheetAt(0);
			assertThat(sheet.isRightToLeft()).isFalse();
			assertThat(texts(sheet.getRow(headerRow(sheet, "Code")))).contains("Produit", "Montant HT");
		}
		try (XSSFWorkbook en = xlsx(s.owner(), "/api/reports/accounting/vat.xlsx?lang=en", null)) {
			assertThat(en.getSheetAt(0).isRightToLeft()).isFalse();
		}
		try (XSSFWorkbook m = xlsx(s.owner(), today("/api/reports/margins.xlsx?groupBy=PRODUCT"), "marges.xlsx")) {
			Sheet sheet = m.getSheetAt(0);
			int h = headerRow(sheet, "Code");
			Row totals = sheet.getRow(h + 3);
			assertThat(number(sheet, h, totals, "Marge")).isCloseTo(610.0, within(0.001));
			assertThat(number(sheet, h, totals, "Marge %")).isCloseTo(38.13, within(0.001));
		}
		try (XSSFWorkbook p = xlsx(s.owner(), today("/api/reports/purchases.xlsx"), "achats.xlsx");
				XSSFWorkbook st = xlsx(s.owner(), today("/api/reports/stock-moves.xlsx?groupBy=TYPE"), "mouvements.xlsx")) {
			Sheet ps = p.getSheetAt(0);
			int h = headerRow(ps, "Code");
			assertThat(number(ps, h, ps.getRow(h + 2), "Montant HT")).isCloseTo(60.0, within(0.001));
			Sheet ss = st.getSheetAt(0);
			int sh = headerRow(ss, "Type de mouvement");
			assertThat(texts(ss.getRow(sh))).contains("Valeur entrée", "Valeur nette");
		}
	}

	// ---------- accountant exports ----------

	@Test
	void salesJournalExport() throws Exception {
		try (XSSFWorkbook book = xlsx(s.owner(), "/api/reports/accounting/sales-journal.xlsx?month=" + YearMonth.from(today()),
				"journal-ventes.xlsx")) {
			Sheet sheet = book.getSheetAt(0);
			int h = headerRow(sheet, "Date");
			assertThat(texts(sheet.getRow(h))).containsExactly("Date", "N°", "Type", "Facture d'origine", "Client", "NIF",
					"RC", "AI", "HT 9 %", "HT 19 %", "TVA 9 %", "TVA 19 %", "Droit de timbre", "Total HT", "Total TVA",
					"Total TTC", "Mode de paiement");
			// 4 documents of the month (inv0 is in an earlier month), then the totals
			assertThat(text(sheet.getRow(h + 5).getCell(0))).isEqualTo("Total");
			Row credit = null;
			for (int i = h + 1; i <= h + 4; i++) {
				if (cellText(sheet, h, sheet.getRow(i), "N°").equals(cnNumber)) {
					credit = sheet.getRow(i);
				}
			}
			assertThat(credit).as("the credit note row").isNotNull();
			assertThat(cellText(sheet, h, credit, "Type")).isEqualTo("Avoir");
			assertThat(number(sheet, h, credit, "Total TTC")).as("negative").isCloseTo(-238.0, within(0.001));
			assertThat(number(sheet, h, credit, "TVA 19 %")).isCloseTo(-38.0, within(0.001));
			assertThat(cellText(sheet, h, credit, "NIF")).isEqualTo("NIF-C1");
			Row totals = sheet.getRow(h + 5);
			assertThat(number(sheet, h, totals, "HT 9 %")).isCloseTo(300.0, within(0.001));
			assertThat(number(sheet, h, totals, "HT 19 %")).isCloseTo(1300.0, within(0.001));
			assertThat(number(sheet, h, totals, "TVA 9 %")).isCloseTo(27.0, within(0.001));
			assertThat(number(sheet, h, totals, "TVA 19 %")).isCloseTo(152.0, within(0.001));
			assertThat(number(sheet, h, totals, "Droit de timbre")).isCloseTo(5.0, within(0.001));
			assertThat(number(sheet, h, totals, "Total TTC")).isCloseTo(1784.0, within(0.001));
		}
		try (XSSFWorkbook ar = xlsx(s.owner(), "/api/reports/accounting/sales-journal.xlsx?lang=ar", null)) {
			assertThat(ar.getSheetAt(0).isRightToLeft()).isTrue();
			assertThat(texts(ar.getSheetAt(0).getRow(headerRow(ar.getSheetAt(0), "التاريخ")))).contains("رقم التعريف الجبائي",
					"حق الطابع");
		}
	}

	@Test
	void purchaseAndPaymentsJournals() throws Exception {
		try (XSSFWorkbook book = xlsx(s.owner(), "/api/reports/accounting/purchase-journal.xlsx", "journal-achats.xlsx")) {
			Sheet sheet = book.getSheetAt(0);
			int h = headerRow(sheet, "Date");
			assertThat(texts(sheet.getRow(h))).contains("N° facture fournisseur", "Date facture fournisseur", "Fournisseur",
					"HT 19 %", "TVA 19 %", "TVA déductible");
			Row row = sheet.getRow(h + 1);
			assertThat(cellText(sheet, h, row, "N° facture fournisseur")).isEqualTo("F-001");
			assertThat(cellText(sheet, h, row, "TVA déductible")).isEqualTo("Oui");
			assertThat(number(sheet, h, row, "TVA 19 %")).isCloseTo(11.40, within(0.001));
			assertThat(number(sheet, h, sheet.getRow(h + 2), "Total TTC")).isCloseTo(71.40, within(0.001));
		}
		try (XSSFWorkbook book = xlsx(s.owner(), "/api/reports/accounting/payments-journal.xlsx", "journal-reglements.xlsx")) {
			Sheet sheet = book.getSheetAt(0);
			int h = headerRow(sheet, "Date");
			assertThat(texts(sheet.getRow(h))).containsExactly("Date", "N°", "Sens", "Tiers", "Mode", "N° chèque / traite",
					"Banque", "Échéance", "État", "Montant", "Compte", "Factures réglées");
			Row cash = sheet.getRow(h + 1);
			assertThat(cellText(sheet, h, cash, "Mode")).isEqualTo("Espèces");
			assertThat(cellText(sheet, h, cash, "Factures réglées")).endsWith("(84,00)");
			assertThat(cellText(sheet, h, cash, "Compte")).startsWith("CAISSE");
			Row cheque = sheet.getRow(h + 2);
			assertThat(cellText(sheet, h, cheque, "N° chèque / traite")).isEqualTo("CHQ-77");
			assertThat(cellText(sheet, h, cheque, "État")).isEqualTo("En portefeuille");
			assertThat(text(sheet.getRow(h + 3).getCell(0))).startsWith("Total encaissements");
			assertThat(number(sheet, h, sheet.getRow(h + 3), "Montant")).isCloseTo(284.0, within(0.001));
		}
		assertThat(s.owner().raw("/api/reports/accounting/payments-journal.xlsx?direction=SIDEWAYS").getResponse()
			.getStatus()).isEqualTo(400);
	}

	@Test
	void vatSummaryOfANormalCompany() throws Exception {
		JsonNode vat = s.owner().get("/api/reports/accounting/vat").body();
		assertThat(vat.at("/applies").asBoolean()).isTrue();
		assertThat(vat.at("/rates").size()).isEqualTo(2);
		assertThat(dec(vat.at("/rates/0/ratePct"))).isEqualByComparingTo("9");
		assertThat(dec(vat.at("/rates/0/collected"))).isEqualByComparingTo("27.00");
		assertThat(dec(vat.at("/rates/1/salesBase"))).as("1000 + 500 exempt - 200").isEqualByComparingTo("1300.00");
		assertThat(dec(vat.at("/rates/1/collected"))).isEqualByComparingTo("152.00");
		assertThat(dec(vat.at("/rates/1/purchasesBase"))).isEqualByComparingTo("60.00");
		assertThat(dec(vat.at("/rates/1/deductible"))).isEqualByComparingTo("11.40");
		assertThat(dec(vat.at("/collected"))).isEqualByComparingTo("179.00");
		assertThat(dec(vat.at("/deductible"))).isEqualByComparingTo("11.40");
		assertThat(dec(vat.at("/net"))).isEqualByComparingTo("167.60");
		assertThat(dec(vat.at("/stampDuty"))).isEqualByComparingTo("5.00");

		try (XSSFWorkbook book = xlsx(s.owner(), "/api/reports/accounting/vat.xlsx", "etat-tva.xlsx")) {
			Sheet sheet = book.getSheetAt(0);
			int h = headerRow(sheet, "Taux %");
			assertThat(texts(sheet.getRow(h))).containsExactly("Taux %", "Base HT ventes", "TVA collectée", "Base HT achats",
					"TVA déductible", "Solde");
			Row totals = sheet.getRow(h + 3);
			assertThat(text(totals.getCell(0))).isEqualTo("Total");
			assertThat(number(sheet, h, totals, "Solde")).isCloseTo(167.60, within(0.001));
			boolean netLine = false;
			for (Row row : sheet) {
				if (text(row.getCell(0)).equals("TVA nette à payer")) {
					netLine = row.getCell(1).getNumericCellValue() == 167.60;
				}
			}
			assertThat(netLine).isTrue();
		}
	}

	@Test
	void vatSummaryOfAnIfuCompanySaysTvaDoesNotApply() throws Exception {
		Shop ifu = shop("Rapports IFU");
		companySettings(ifu, "taxRegime", "IFU");
		long p = product(ifu, "P", ifu.tva19());
		price(ifu, p, "100");
		stockIn(ifu, p, "10", "50");
		long k = customer(ifu, "K");
		JsonNode inv = validatedSale(ifu.owner(), salesDoc("INVOICE", ifu, k, List.of(sale(p, "1")), "paymentMethod", "TERM"));
		assertThat(dec(inv.at("/totals/totalTva"))).isEqualByComparingTo("0");
		JsonNode vat = ifu.owner().get("/api/reports/accounting/vat").body();
		assertThat(vat.at("/applies").asBoolean()).isFalse();
		assertThat(vat.at("/companyRegime").asString()).isEqualTo("IFU");
		assertThat(vat.at("/rates").size()).isZero();
		assertThat(dec(vat.at("/net"))).isEqualByComparingTo("0");
		try (XSSFWorkbook book = xlsx(ifu.owner(), "/api/reports/accounting/vat.xlsx", "etat-tva-ifu.xlsx")) {
			StringBuilder all = new StringBuilder();
			book.getSheetAt(0).forEach(row -> all.append(text(row.getCell(0))).append('\n'));
			assertThat(all.toString()).contains("Régime fiscal : IFU", "la TVA ne s'applique pas");
		}
	}

	@Test
	void annualCustomerStatement() throws Exception {
		boolean inv0SameYear = today().minusDays(40).getYear() == today().getYear();
		try (XSSFWorkbook book = xlsx(s.owner(), "/api/reports/accounting/customers-annual.xlsx?year=" + today().getYear(),
				"etat-clients.xlsx")) {
			Sheet sheet = book.getSheetAt(0);
			int h = headerRow(sheet, "Code");
			assertThat(texts(sheet.getRow(h))).containsExactly("Code", "Client", "NIF", "RC", "AI", "Adresse", "Total HT",
					"TVA", "Droit de timbre", "TTC");
			Row first = sheet.getRow(h + 1);
			assertThat(cellText(sheet, h, first, "Client")).isEqualTo("Client C1");
			assertThat(cellText(sheet, h, first, "NIF")).isEqualTo("NIF-C1");
			assertThat(cellText(sheet, h, first, "Adresse")).isEqualTo("Rue C1, Alger");
			assertThat(number(sheet, h, first, "Total HT")).isCloseTo(1100.0, within(0.001));
			assertThat(number(sheet, h, first, "TVA")).isCloseTo(179.0, within(0.001));
			assertThat(number(sheet, h, first, "Droit de timbre")).isCloseTo(5.0, within(0.001));
			assertThat(number(sheet, h, first, "TTC")).isCloseTo(1284.0, within(0.001));
			Row second = sheet.getRow(h + 2);
			assertThat(number(sheet, h, second, "Total HT")).isCloseTo(inv0SameYear ? 600.0 : 500.0, within(0.001));
			Row totals = sheet.getRow(h + 3);
			assertThat(text(totals.getCell(0))).isEqualTo("Total");
			assertThat(number(sheet, h, totals, "TTC")).isCloseTo(inv0SameYear ? 1884.0 : 1784.0, within(0.001));
		}
		assertThat(s.owner().raw("/api/reports/accounting/customers-annual.xlsx?year=1990").getResponse().getStatus())
			.isEqualTo(400);
	}

	// ---------- scope ----------

	@Test
	void otherTenantSeesNothingOfThisOne() {
		Shop other = shop("Rapports autre locataire");
		JsonNode sales = other.owner().get(today("/api/reports/sales?groupBy=CUSTOMER")).body();
		assertThat(sales.at("/totalRows").asLong()).isZero();
		assertThat(dec(sales.at("/totals/ht"))).isEqualByComparingTo("0");
		assertThat(dec(other.owner().get("/api/dashboard").at("/sales/today/ht"))).isEqualByComparingTo("0");
		assertThat(other.owner().get("/api/reports/cash-journal?accountId=" + cashBox(s)).status()).isEqualTo(404);
		assertThat(other.owner().raw("/api/reports/cash-journal.xlsx?accountId=" + cashBox(s)).getResponse().getStatus())
			.isEqualTo(404);
		assertThat(other.owner().get("/api/reports/accounting/vat").at("/rates").size()).isZero();
	}

}
