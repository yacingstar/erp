package dz.erp.backend.payments;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.PdfDoc;
import dz.erp.backend.printing.AmountInWords;

/**
 * Statements (relevés), debt aging and the payment / statement PDFs (report 20, PART 5), with one customer whose
 * history has every kind of line. Product E: 1000.00 a piece, 0 % TVA (TTC = HT). Days are counted from today.
 * <pre>
 * opening balance  1000.00  (day -120)             I5  600.00  doc -150 due -120
 * I1  3000.00  doc -100 due -70                    I2  2000.00 doc -50  due -40
 * I4   800.00  doc -15  due -15                    I3  1500.00 doc -10  due +20
 * credit note on I3  300.00 (day -8)
 * P1 cash 1000.00 (day -60) → opening balance      P2 cheque 2000.00 (day -30) → I1, BOUNCED today
 * P3 transfer 500.00 (day -5) → I2                 P4 cash 400.00 (day -3), not allocated (advance)
 * P5 cash 200.00 (day -2), CANCELLED today
 *
 * balance = 1000 + (600 + 3000 + 2000 + 800 + 1500) - 300 - (1000 + 500 + 400) = 6700.00
 *           (P2 bounced and P5 cancelled do not count)
 * </pre>
 */
class StatementAgingIntegrationTests extends PaymentsTestBase {

	private static final Path SAMPLES = Path.of("target", "print-samples");

	private Shop s;

	private long c1;

	private long p1;

	private long p2;

	@BeforeAll
	void history() {
		s = shop("Pay Releve");
		companySettings(s, "legalName", "Relevé Grossiste SARL", "nif", "001616099999999");
		Api owner = s.owner();
		long e = productE(s);
		long bank = bankAccount(s, "BNA");
		openCashSession(s, "0");
		c1 = customer(s, "C1");
		long opening = openingBalance(s, "customerId", c1, "1000", day(-120));
		invoice(s, c1, e, "0.6", -150, -120);                                       // I5 600
		long i1 = invoice(s, c1, e, "3", -100, -70).at("/id").asLong();             // I1 3000
		long i2 = invoice(s, c1, e, "2", -50, -40).at("/id").asLong();              // I2 2000
		invoice(s, c1, e, "0.8", -15, -15);                                         // I4 800
		long i3 = invoice(s, c1, e, "1.5", -10, 20).at("/id").asLong();             // I3 1500
		validatedSale(owner, salesDoc("CREDIT_NOTE", s, c1, List.of(sale(e, "0.3", "1000")), "sourceDocumentId", i3,
				"returnsGoods", false, "docDate", day(-8)));                        // 300 on I3
		p1 = validatedPayment(owner, paymentIn(c1, "CASH", "1000", "treasuryAccountId", cashBox(s), "paymentDate",
				day(-60), "allocations", List.of(toOpening(opening, "1000")))).at("/id").asLong();
		p2 = validatedPayment(owner, paymentIn(c1, "CHEQUE", "2000", "instrumentNumber", "CH-55", "instrumentBank",
				"BEA", "paymentDate", day(-30), "allocations", List.of(toInvoice(i1, "2000")))).at("/id").asLong();
		validatedPayment(owner, paymentIn(c1, "TRANSFER", "500", "treasuryAccountId", bank, "paymentDate", day(-5),
				"allocations", List.of(toInvoice(i2, "500"))));
		validatedPayment(owner, paymentIn(c1, "CASH", "400", "treasuryAccountId", cashBox(s), "paymentDate", day(-3)));
		long p5 = validatedPayment(owner, paymentIn(c1, "CASH", "200", "treasuryAccountId", cashBox(s), "paymentDate",
				day(-2))).at("/id").asLong();
		assertThat(owner.post(PAYMENTS + "/" + p2 + "/bounce", body("reason", "Provision insuffisante")).status())
			.isEqualTo(200);
		assertThat(owner.post(PAYMENTS + "/" + p5 + "/cancel", body("reason", "Doublon")).status()).isEqualTo(200);
	}

	@Test
	void statementRunningBalanceEqualsTheCreditExposure() {
		Api owner = s.owner();
		// whole history: closing = the exposure balance of report 17 (same rows, same formula)
		JsonNode all = owner.get("/api/payments/statements/customers/" + c1).body();
		assertThat(dec(all.at("/openingBalance"))).isEqualByComparingTo("0");
		assertThat(dec(all.at("/closingBalance"))).isEqualByComparingTo("6700.00");
		assertThat(exposureBalance(owner, c1)).isEqualByComparingTo("6700.00");
		JsonNode exposure = owner.get("/api/sales/customers/" + c1 + "/exposure").body();
		assertThat(dec(exposure.at("/openingBalance"))).isEqualByComparingTo("1000.00");
		assertThat(dec(exposure.at("/paymentsIn"))).isEqualByComparingTo("1900.00");
		assertThat(all.at("/lines").size()).as("1 opening + 5 invoices + 1 credit note + 5 payments + bounce + cancel")
			.isEqualTo(14);
		assertThat(all.at("/lines/0/kind").asString()).as("I5, day -150").isEqualTo("INVOICE");
		assertThat(all.at("/lines/1/kind").asString()).isEqualTo("OPENING_BALANCE");
		assertThat(dec(all.at("/lines/1/balance"))).isEqualByComparingTo("1600.00");
		// the last line's balance is the closing balance
		assertThat(dec(all.at("/lines/13/balance"))).isEqualByComparingTo("6700.00");

		// from day -60 to today: opening = I5 600 + opening balance 1000 + I1 3000 = 4600.00
		JsonNode period = owner.get("/api/payments/statements/customers/" + c1 + "?from=" + day(-60) + "&to=" + day(0))
			.body();
		assertThat(dec(period.at("/openingBalance"))).isEqualByComparingTo("4600.00");
		String[][] expected = {
				{ "PAYMENT", "0", "1000.00", "3600.00" },       // P1 day -60
				{ "INVOICE", "2000.00", "0", "5600.00" },       // I2 day -50
				{ "PAYMENT", "0", "2000.00", "3600.00" },       // P2 cheque day -30
				{ "INVOICE", "800.00", "0", "4400.00" },        // I4 day -15
				{ "INVOICE", "1500.00", "0", "5900.00" },       // I3 day -10
				{ "CREDIT_NOTE", "0", "300.00", "5600.00" },    // credit note day -8
				{ "PAYMENT", "0", "500.00", "5100.00" },        // P3 day -5
				{ "PAYMENT", "0", "400.00", "4700.00" },        // P4 day -3
				{ "PAYMENT", "0", "200.00", "4500.00" },        // P5 day -2
				{ "BOUNCE", "2000.00", "0", "6500.00" },        // P2 bounced today
				{ "CANCELLATION", "200.00", "0", "6700.00" } }; // P5 cancelled today
		assertThat(period.at("/lines").size()).isEqualTo(expected.length);
		for (int i = 0; i < expected.length; i++) {
			JsonNode line = period.at("/lines/" + i);
			assertThat(line.at("/kind").asString()).as("line %s", i).isEqualTo(expected[i][0]);
			assertThat(dec(line.at("/debit"))).as("debit %s", i).isEqualByComparingTo(expected[i][1]);
			assertThat(dec(line.at("/credit"))).as("credit %s", i).isEqualByComparingTo(expected[i][2]);
			assertThat(dec(line.at("/balance"))).as("balance %s", i).isEqualByComparingTo(expected[i][3]);
		}
		assertThat(period.at("/lines/2/reference").asString()).as("the cheque number").isEqualTo("CH-55");
		assertThat(period.at("/lines/9/reference").asString()).isEqualTo("Provision insuffisante");
		// totals: debit 2000 + 800 + 1500 + 2000 + 200 = 6500; credit 1000 + 2000 + 300 + 500 + 400 + 200 = 4400
		assertThat(dec(period.at("/totalDebit"))).isEqualByComparingTo("6500.00");
		assertThat(dec(period.at("/totalCredit"))).isEqualByComparingTo("4400.00");
		assertThat(dec(period.at("/closingBalance"))).isEqualByComparingTo("6700.00");
		// a period that ends before the bounce: 4500.00 (P5 still counted then)
		assertThat(dec(owner.get("/api/payments/statements/customers/" + c1 + "?from=" + day(-60) + "&to=" + day(-1))
			.at("/closingBalance"))).isEqualByComparingTo("4500.00");
		assertThat(owner.get("/api/payments/statements/customers/" + c1 + "?from=" + day(0) + "&to=" + day(-1)).code())
			.isEqualTo("VALIDATION_ERROR");
	}

	@Test
	void customerAgingBuckets() {
		Api owner = s.owner();
		// remaining after allocations: I5 600 (due -120), I1 3000 (P2 bounced, due -70), I2 2000 - 500 = 1500 (due
		// -40), I4 800 (due -15), I3 1500 - 300 = 1200 (due +20), opening 1000 - 1000 = 0; advance P4 400
		JsonNode aging = owner.get("/api/payments/aging/customers").body();
		JsonNode row = rowOf(aging, c1);
		assertThat(dec(row.at("/notDue"))).isEqualByComparingTo("1200.00");
		assertThat(dec(row.at("/days0to30"))).isEqualByComparingTo("800.00");
		assertThat(dec(row.at("/days31to60"))).isEqualByComparingTo("1500.00");
		assertThat(dec(row.at("/days61to90"))).isEqualByComparingTo("3000.00");
		assertThat(dec(row.at("/over90"))).isEqualByComparingTo("600.00");
		assertThat(dec(row.at("/totalDue"))).isEqualByComparingTo("7100.00");
		assertThat(dec(row.at("/credits"))).isEqualByComparingTo("400.00");
		assertThat(dec(row.at("/balance"))).as("= statement = exposure").isEqualByComparingTo("6700.00");
		assertThat(dec(aging.at("/totals/balance"))).isEqualByComparingTo("6700.00");
		// 30 days later: everything ages by one bucket (I1 100 days → over 90)
		JsonNode later = rowOf(owner.get("/api/payments/aging/customers?asOf=" + day(30)).body(), c1);
		assertThat(dec(later.at("/notDue"))).isEqualByComparingTo("0");
		assertThat(dec(later.at("/days0to30"))).isEqualByComparingTo("1200.00");
		assertThat(dec(later.at("/days31to60"))).isEqualByComparingTo("800.00");
		assertThat(dec(later.at("/days61to90"))).isEqualByComparingTo("1500.00");
		assertThat(dec(later.at("/over90"))).isEqualByComparingTo("3600.00");
		// the payments.view user without reports.finance: statement yes, aging no
		Api cashier = login(createUser(s.tenant(), s.companyId(), dz.erp.backend.platform.access.SystemRole.CASHIER),
				PASSWORD);
		assertThat(cashier.get("/api/payments/statements/customers/" + c1).status()).isEqualTo(200);
		assertThat(cashier.get("/api/payments/aging/customers").status()).isEqualTo(403);
	}

	@Test
	void supplierStatementAndAging() {
		Api owner = s.owner();
		long bank = bankAccount(s, "OUT");
		long e = idOf("product", s.companyId(), "code", "E");
		long fs = supplier(s, "FS");
		openingBalance(s, "supplierId", fs, "-200", day(-60));                     // the supplier owes us 200
		java.util.Map<String, Object> bill = doc("INVOICE", s, List.of(line(e, "2", "1000")), "supplierInvoiceNumber",
				"FS-9", "supplierInvoiceDate", day(-20), "docDate", day(-20), "dueDate", day(10), "stampDuty", 0,
				"paymentMethod", "TERM");
		bill.put("supplierId", fs);
		long fv = validated(owner, bill).at("/id").asLong();
		validatedPayment(owner, paymentOut(fs, "TRANSFER", "1500", "treasuryAccountId", bank, "paymentDate", day(-1),
				"allocations", List.of(toInvoice(fv, "1500"))));
		// what we owe: -200 + 2000 - 1500 = 300.00; supplier account: invoice in credit, payments in debit
		JsonNode st = owner.get("/api/payments/statements/suppliers/" + fs).body();
		assertThat(st.at("/lines").size()).isEqualTo(3);
		assertThat(st.at("/lines/0/kind").asString()).isEqualTo("OPENING_BALANCE");
		assertThat(dec(st.at("/lines/0/debit"))).isEqualByComparingTo("200.00");
		assertThat(st.at("/lines/1/reference").asString()).as("the supplier's own number").isEqualTo("FS-9");
		assertThat(dec(st.at("/lines/1/credit"))).isEqualByComparingTo("2000.00");
		assertThat(dec(st.at("/lines/2/debit"))).isEqualByComparingTo("1500.00");
		assertThat(dec(st.at("/totalDebit"))).isEqualByComparingTo("1700.00");
		assertThat(dec(st.at("/totalCredit"))).isEqualByComparingTo("2000.00");
		assertThat(dec(st.at("/closingBalance"))).isEqualByComparingTo("300.00");
		// aging: 2000 - 1500 = 500 not yet due; the -200 opening balance is a credit; balance 300
		JsonNode row = rowOf(owner.get("/api/payments/aging/suppliers").body(), fs);
		assertThat(dec(row.at("/notDue"))).isEqualByComparingTo("500.00");
		assertThat(dec(row.at("/credits"))).isEqualByComparingTo("200.00");
		assertThat(dec(row.at("/balance"))).isEqualByComparingTo("300.00");
		// supplier statement PDF in Arabic
		PdfDoc ar = PdfDoc.of(owner.raw("/api/payments/statements/suppliers/" + fs + "/pdf?lang=ar")).assertPdf();
		save("statement-supplier-ar.pdf", ar);
		assertThat(ar.hasArabic()).isTrue();
		assertThat(ar.text()).contains("FS-9", "Fournisseur FS");
	}

	@Test
	void receiptAndStatementPdfs() {
		Api owner = s.owner();
		// receipt of P1 (allocated to the opening balance), French
		PdfDoc fr = PdfDoc.of(owner.raw(PAYMENTS + "/" + p1 + "/pdf?lang=fr")).assertPdf();
		save("receipt-fr.pdf", fr);
		String number = owner.get(PAYMENTS + "/" + p1).at("/number").asString();
		assertThat(fr.contentDisposition()).contains(number + ".pdf");
		assertThat(fr.text()).contains("REÇU DE PAIEMENT", number, "Client C1", "1 000,00 DA", "Espèces",
				"Pièces réglées", "Solde initial", "Arrêté le présent reçu à la somme de :",
				AmountInWords.french(new BigDecimal("1000")), "Relevé Grossiste SARL", "Page 1 / 1")
			.doesNotContain("DZD");
		assertThat(fr.hasArabic()).isFalse();
		// Arabic: « دج », right to left; bilingual: both
		PdfDoc ar = PdfDoc.of(owner.raw(PAYMENTS + "/" + p1 + "/pdf?lang=ar")).assertPdf();
		save("receipt-ar.pdf", ar);
		assertThat(ar.hasArabic()).isTrue();
		assertThat(ar.hasArabicAmount("1000,00")).isTrue();
		assertThat(ar.text()).doesNotContain("DZD", "Reçu");
		PdfDoc bi = PdfDoc.of(owner.raw(PAYMENTS + "/" + p1 + "/pdf?lang=bilingual")).assertPdf();
		assertThat(bi.hasArabic()).isTrue();
		assertThat(bi.text()).contains("REÇU DE PAIEMENT", "1 000,00 DA");
		// the bounced cheque: its receipt says it has no effect; a draft prints BROUILLON without number
		assertThat(PdfDoc.of(owner.raw(PAYMENTS + "/" + p2 + "/pdf?lang=fr")).assertPdf().text())
			.contains("CH-55", "BEA", "Impayé", "sans effet");
		long draft = owner.post(PAYMENTS, paymentIn(c1, "CASH", "50", "treasuryAccountId", cashBox(s))).id();
		PdfDoc draftPdf = PdfDoc.of(owner.raw(PAYMENTS + "/" + draft + "/pdf")).assertPdf();
		assertThat(draftPdf.text()).contains("BROUILLON", "Document non validé");
		assertThat(draftPdf.contentDisposition()).contains("brouillon-" + draft + ".pdf");
		// a payment OUT is a « Bon de décaissement »
		long f = supplier(s, "FPDF");
		long out = validatedPayment(owner, paymentOut(f, "CASH", "75", "treasuryAccountId", cashBox(s))).at("/id")
			.asLong();
		PdfDoc voucher = PdfDoc.of(owner.raw(PAYMENTS + "/" + out + "/pdf?lang=fr")).assertPdf();
		assertThat(voucher.text()).contains("BON DE DÉCAISSEMENT", "Fournisseur FPDF", "75,00 DA",
				"Arrêté le présent bon de décaissement");

		// customer statement PDF FR / AR / bilingual
		PdfDoc stFr = PdfDoc.of(owner.raw("/api/payments/statements/customers/" + c1 + "/pdf?lang=fr&from=" + day(-60)))
			.assertPdf();
		save("statement-fr.pdf", stFr);
		assertThat(stFr.contentDisposition()).contains("releve-C1.pdf");
		assertThat(stFr.text()).contains("RELEVÉ DE COMPTE CLIENT", "Client C1", "Solde au début de la période",
				"4 600,00", "6 700,00 DA", "Impayé", "Annulation de règlement", "Avoir", "CH-55", "6 500,00", "4 400,00")
			.doesNotContain("DZD");
		PdfDoc stAr = PdfDoc.of(owner.raw("/api/payments/statements/customers/" + c1 + "/pdf?lang=ar")).assertPdf();
		save("statement-ar.pdf", stAr);
		assertThat(stAr.hasArabic()).isTrue();
		assertThat(stAr.hasArabicAmount("6700,00")).isTrue();
		PdfDoc stBi = PdfDoc.of(owner.raw("/api/payments/statements/customers/" + c1 + "/pdf?lang=bilingual"))
			.assertPdf();
		save("statement-bilingual.pdf", stBi);
		assertThat(stBi.text()).contains("RELEVÉ DE COMPTE CLIENT", "6 700,00 DA");
		assertThat(stBi.hasArabic()).isTrue();
		assertThat(owner.get("/api/payments/statements/customers/" + c1 + "/pdf?lang=xx").code())
			.isEqualTo("VALIDATION_ERROR");
	}

	private static JsonNode rowOf(JsonNode aging, long partnerId) {
		for (JsonNode row : aging.at("/rows")) {
			if (row.at("/partnerId").asLong() == partnerId) {
				return row;
			}
		}
		throw new AssertionError("partner " + partnerId + " not in " + aging);
	}

	private static void save(String name, PdfDoc doc) {
		try {
			Files.createDirectories(SAMPLES);
			Files.write(SAMPLES.resolve(name), doc.bytes());
			Files.writeString(SAMPLES.resolve(name + ".txt"), String.valueOf(doc.text()));
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
