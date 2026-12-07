package dz.erp.backend.sales;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.PdfDoc;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.printing.AmountInWords;

/**
 * PDF printing with the real Gotenberg container (same image as compose.yaml): sales documents (invoice in FR / AR /
 * bilingual, delivery note with and without prices, proforma, credit note, counter ticket), purchase order, draft
 * watermark, legal mentions, permissions, depot access and company isolation. The text of each PDF is extracted with
 * PDFBox. A copy of the PDFs is written to target/print-samples (to look at them).
 */
class PrintingIntegrationTests extends SalesTestBase {

	private static final Path SAMPLES = Path.of("target", "print-samples");

	private Shop s;

	private long a;

	private long c1;

	@BeforeAll
	void shop() {
		s = shop("Impression");
		companySettings(s, "legalName", "Impression Grossiste SARL", "tradeName", "Impression Gros", "legalForm",
				"SARL", "address", "12 rue des Frères Bouadou", "commune", "Bir Mourad Raïs", "wilaya", "Alger",
				"phone", "023 50 50 50", "rc", "16/00-0123456B21", "nif", "001616012345678", "nis", "001616012345699",
				"ai", "16123456789", "rib", "00799999000123456789", "bankName", "BNA");
		a = product(s, "A", s.tva19());
		price(s, a, "150");
		stockIn(s, a, "100", "100");
		c1 = customer(s, "C1", "rc", "16/00-7654321B20", "nis", "NIS-C1", "ai", "AI-C1");
		Res bracket = s.owner().post("/api/settings/stamp-duty-brackets", body("validFrom", "2020-01-01",
				"amountFrom", d("0"), "amountTo", null, "ratePct", d("1"), "minAmount", d("5")));
		assertThat(bracket.status()).as("%s", bracket.body()).isEqualTo(201);
	}

	private PdfDoc pdf(Api api, String url) {
		return PdfDoc.of(api.raw(url));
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

	/** "1 243,25" as printed (no-break spaces normalized to spaces by PdfDoc). */
	private static String money(JsonNode amount) {
		BigDecimal value = amount.decimalValue().setScale(2);
		String[] parts = value.toPlainString().split("\\.");
		StringBuilder whole = new StringBuilder(parts[0]);
		for (int i = whole.length() - 3; i > 0; i -= 3) {
			whole.insert(i, ' ');
		}
		return whole + "," + parts[1];
	}

	@Test
	void invoiceInFrenchArabicAndBilingual() {
		// direct invoice, cash: 8 x 150 = 1200.00 HT, TVA 228.00, stamp duty 1 % of 1428.00 = 14.28 → 1442.28
		JsonNode invoice = validatedSale(s.owner(), salesDoc("INVOICE", s, c1, List.of(sale(a, "8")),
				"paymentMethod", "CASH"));
		long id = invoice.at("/id").asLong();
		String number = invoice.at("/number").asString();
		assertThat(dec(invoice.at("/totals/totalTtc"))).isEqualByComparingTo("1442.28");
		// the customer is renamed AFTER validation: the PDF keeps the snapshot
		Res renamed = s.owner().putCurrent("/api/masterdata/customers/" + c1, body("code", "C1", "name", "Client Renommé",
				"priceLevelId", gros(s), "nif", "NIF-NOUVEAU"));
		assertThat(renamed.status()).as("%s", renamed.body()).isEqualTo(200);

		PdfDoc fr = pdf(s.owner(), SALES + "/" + id + "/pdf?lang=fr").assertPdf();
		save("invoice-fr.pdf", fr);
		assertThat(fr.contentDisposition()).startsWith("inline").contains(number + ".pdf");
		assertThat(fr.text()).contains("FACTURE", number, "Client C1", "NIF-C1", "16/00-7654321B20",
				"Impression Grossiste SARL", "Impression Gros", "001616012345678", "001616012345699", "16123456789",
				"00799999000123456789", "BNA", "16/00-0123456B21", "12 rue des Frères Bouadou")
			.contains("1 200,00", "228,00", "14,28", "1 442,28 DA", "150,00")
			.contains("Mode de règlement", "Espèces", "Droit de timbre", "Détail de la TVA")
			.contains("Arrêtée la présente facture à la somme de :")
			.contains(AmountInWords.french(d("1442.28")))
			.contains("Page 1 / 1")
			.doesNotContain("Client Renommé", "NIF-NOUVEAU", "BROUILLON", "مسودة", "DZD", "دج");
		assertThat(AmountInWords.french(d("1442.28")))
			.isEqualTo("mille quatre cent quarante-deux dinars et vingt-huit centimes");
		assertThat(fr.hasArabic()).as("French only").isFalse();

		PdfDoc ar = pdf(s.owner(), SALES + "/" + id + "/pdf?lang=ar").assertPdf();
		save("invoice-ar.pdf", ar);
		assertThat(ar.hasArabic()).isTrue();
		assertThat(ar.text()).contains(number, "Client C1", "NIF-C1", "1 442,28", "14,28")
			.doesNotContain("Facture", "Mode de règlement", "Arrêtée", "DZD", " DA ");
		// PART 0 (report 20): the currency word of an Arabic page is « دج » (PDFBox gives the two letters of a
		// right-to-left word in either order, the spaces removed)
		assertThat(ar.hasArabicAmount("1442,28")).as("1 442,28 دج in the Arabic PDF").isTrue();

		PdfDoc bi = pdf(s.owner(), SALES + "/" + id + "/pdf?lang=bilingual").assertPdf();
		save("invoice-bilingual.pdf", bi);
		assertThat(bi.hasArabic()).isTrue();
		assertThat(bi.text()).as("bilingual amounts follow the French side").contains("1 442,28 DA")
			.doesNotContain("DZD");
		assertThat(bi.text()).contains("FACTURE", number, "Client C1", "1 442,28", "Mode de règlement",
				AmountInWords.french(d("1442.28")));

		// no lang: the company default (FR); then the company switches to Arabic
		assertThat(pdf(s.owner(), SALES + "/" + id + "/pdf").assertPdf().hasArabic()).isFalse();
		companySettings(s, "documentLanguage", "AR");
		assertThat(pdf(s.owner(), SALES + "/" + id + "/pdf").assertPdf().hasArabic()).isTrue();
		companySettings(s, "documentLanguage", "FR");

		assertThat(pdf(s.owner(), SALES + "/" + id + "/pdf?lang=xx").code()).isEqualTo("VALIDATION_ERROR");
	}

	/**
	 * Prompt 33: English is an INTERFACE language only. A user whose language is 'en' gets "en" from /me, and
	 * printing with the default language still works and is French (no English print exists). The Excel exports with
	 * lang=en (French headers) are checked in ReportsIntegrationTests.
	 */
	@Test
	void englishUserGetsEnFromMeAndPrintsInFrench() {
		JsonNode invoice = validatedSale(s.owner(), salesDoc("INVOICE", s, c1, List.of(sale(a, "2")),
				"paymentMethod", "CASH"));
		String phone = createUser(s.tenant(), s.companyId(), SystemRole.MANAGER);
		Res saved = login(phone, PASSWORD).put("/api/auth/me/language", body("language", "en"));
		assertThat(saved.status()).as("%s", saved.body()).isEqualTo(200);
		assertThat(saved.at("/user/language").asString()).isEqualTo("en");

		Api english = login(phone, PASSWORD); // a new login: the saved language comes back from the database
		assertThat(english.get("/api/auth/me").at("/user/language").asString()).isEqualTo("en");

		PdfDoc pdf = pdf(english, SALES + "/" + invoice.at("/id").asLong() + "/pdf").assertPdf();
		assertThat(pdf.text()).contains("FACTURE", invoice.at("/number").asString(), "Mode de règlement");
		assertThat(pdf.hasArabic()).isFalse();
		assertThat(pdf(english, SALES + "/" + invoice.at("/id").asLong() + "/pdf?lang=en").code())
			.as("there is no English print: ?lang=en is refused like any unknown value")
			.isEqualTo("VALIDATION_ERROR");

		Res other = login(phone, PASSWORD).put("/api/auth/me/language", body("language", "de"));
		assertThat(other.code()).isEqualTo("VALIDATION_ERROR");
	}

	@Test
	void draftPrintsWithWatermarkAndWithoutNumber() {
		Res draft = createSale(s.owner(), salesDoc("INVOICE", s, c1, List.of(sale(a, "2")), "paymentMethod", "TERM"));
		assertThat(draft.status()).isEqualTo(201);
		PdfDoc fr = pdf(s.owner(), SALES + "/" + draft.id() + "/pdf").assertPdf();
		save("draft-fr.pdf", fr);
		assertThat(fr.text()).contains("BROUILLON", "Document non validé", "Client C1", "357,00")
			.doesNotContain("FA-");
		assertThat(fr.contentDisposition()).contains("brouillon-" + draft.id() + ".pdf");
		PdfDoc ar = pdf(s.owner(), SALES + "/" + draft.id() + "/pdf?lang=ar").assertPdf();
		assertThat(ar.hasArabic()).isTrue();
		assertThat(ar.text()).doesNotContain("BROUILLON", "FA-");
	}

	@Test
	void deliveryProformaCreditNoteTicketAndPurchaseOrder() {
		// delivery note: with prices by default, without on request
		JsonNode bl = validatedSale(s.owner(), salesDoc("DELIVERY", s, c1, List.of(sale(a, "3"))));
		String url = SALES + "/" + bl.at("/id").asLong() + "/pdf";
		PdfDoc withPrices = pdf(s.owner(), url).assertPdf();
		save("delivery.pdf", withPrices);
		assertThat(withPrices.text()).contains("BON DE LIVRAISON", bl.at("/number").asString(), "150,00", "535,50",
				"Arrêté le présent bon de livraison", "Reçu par");
		PdfDoc noPrices = pdf(s.owner(), url + "?prices=false").assertPdf();
		save("delivery-no-prices.pdf", noPrices);
		assertThat(noPrices.text()).contains("BON DE LIVRAISON", bl.at("/number").asString(), "Client C1", "Qté")
			.doesNotContain("150,00", "535,50", "Montant HT", "Total TTC", "Arrêté");

		// proforma
		JsonNode pf = validatedSale(s.owner(), salesDoc("PROFORMA", s, c1, List.of(sale(a, "1"))));
		PdfDoc proforma = pdf(s.owner(), SALES + "/" + pf.at("/id").asLong() + "/pdf?prices=false").assertPdf();
		assertThat(proforma.text()).as("prices=false is only for delivery notes")
			.contains("FACTURE PROFORMA", pf.at("/number").asString(), "178,50",
					"Arrêtée la présente facture proforma");

		// credit note of an invoice
		JsonNode invoice = validatedSale(s.owner(), salesDoc("INVOICE", s, c1, List.of(sale(a, "2")),
				"paymentMethod", "TERM"));
		JsonNode cn = validatedSale(s.owner(), salesDoc("CREDIT_NOTE", s, c1,
				List.of(body("sourceLineId", invoice.at("/lines/0/id").asLong(), "quantity", 1)), "sourceDocumentId",
				invoice.at("/id").asLong(), "returnsGoods", true));
		PdfDoc credit = pdf(s.owner(), SALES + "/" + cn.at("/id").asLong() + "/pdf").assertPdf();
		save("credit-note.pdf", credit);
		assertThat(credit.text()).contains("AVOIR", cn.at("/number").asString(),
				"Avoir sur la facture N° " + invoice.at("/number").asString(), "178,50", "Arrêté le présent avoir");

		// counter ticket (80 mm) of a counter sale; refused for another invoice
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		openCashSession(s, "0");
		Res sold = cashier.post("/api/sales/counter", body("depotId", s.depotId(), "lines", List.of(sale(a, "1"))));
		assertThat(sold.status()).as("%s", sold.body()).isEqualTo(201);
		PdfDoc ticket = pdf(cashier, SALES + "/" + sold.id() + "/ticket").assertPdf();
		save("ticket.pdf", ticket);
		assertThat(ticket.pages()).as("one long page").isEqualTo(1);
		assertThat(ticket.text()).contains("Ticket de caisse", sold.at("/number").asString(), "Client comptoir",
				"183,50", "Espèces", "Merci de votre visite");
		assertThat(pdf(cashier, SALES + "/" + sold.id() + "/ticket?lang=ar").assertPdf().hasArabic()).isTrue();
		assertThat(pdf(s.owner(), SALES + "/" + invoice.at("/id").asLong() + "/ticket").code())
			.isEqualTo("NOT_A_COUNTER_SALE");

		// purchase order, to send to the supplier
		Res order = createDoc(s.owner(), doc("ORDER", s, List.of(line(a, "20", "95.5"))));
		PdfDoc draftOrder = pdf(s.owner(), "/api/purchases/documents/" + order.id() + "/pdf").assertPdf();
		assertThat(draftOrder.text()).contains("BROUILLON", "Fournisseur Un");
		JsonNode orderValidated = validate(s.owner(), order.id()).body();
		PdfDoc po = pdf(s.owner(), "/api/purchases/documents/" + order.id() + "/pdf").assertPdf();
		save("purchase-order.pdf", po);
		assertThat(po.text()).contains("BON DE COMMANDE", orderValidated.at("/number").asString(), "Fournisseur Un",
				"000123456789012", "95,50", "1 910,00", "Arrêté le présent bon de commande", "Impression Grossiste SARL")
			.doesNotContain("BROUILLON");
		assertThat(pdf(s.owner(), "/api/purchases/documents/" + order.id() + "/pdf?prices=false").assertPdf().text())
			.doesNotContain("95,50", "1 910,00");
		JsonNode receipt = receipt(s, line(a, "1", "90"));
		assertThat(pdf(s.owner(), "/api/purchases/documents/" + receipt.at("/id").asLong() + "/pdf").code())
			.isEqualTo("NOT_PRINTABLE");

		// a cancelled delivery note prints with its number and the "ANNULÉ" watermark (prompt 19)
		assertThat(s.owner().post(SALES + "/" + bl.at("/id").asLong() + "/cancel", body("reason", "erreur")).status())
			.isEqualTo(200);
		assertThat(pdf(s.owner(), url).assertPdf().text()).contains("ANNULÉ", bl.at("/number").asString());
	}

	@Test
	void legalMentionsIfuCompanyAndExemptCustomer() {
		Shop ifu = shop("Impression IFU");
		long p = product(ifu, "P", ifu.tva19());
		price(ifu, p, "100");
		stockIn(ifu, p, "10", "50");
		long exempt = customer(ifu, "EX", "tvaExempt", true);
		JsonNode exemptInvoice = validatedSale(ifu.owner(), salesDoc("INVOICE", ifu, exempt, List.of(sale(p, "1")),
				"paymentMethod", "TERM"));
		PdfDoc exemptPdf = pdf(ifu.owner(), SALES + "/" + exemptInvoice.at("/id").asLong() + "/pdf").assertPdf();
		assertThat(exemptPdf.text()).contains("Client exonéré de TVA", "100,00")
			.doesNotContain("Non assujetti", "Détail de la TVA");

		companySettings(ifu, "taxRegime", "IFU");
		long normal = customer(ifu, "N1");
		JsonNode ifuInvoice = validatedSale(ifu.owner(), salesDoc("INVOICE", ifu, normal, List.of(sale(p, "1")),
				"paymentMethod", "TERM"));
		PdfDoc ifuPdf = pdf(ifu.owner(), SALES + "/" + ifuInvoice.at("/id").asLong() + "/pdf").assertPdf();
		save("invoice-ifu.pdf", ifuPdf);
		assertThat(ifuPdf.text()).contains("Non assujetti à la TVA – régime de l'impôt forfaitaire unique (IFU)")
			.doesNotContain("Client exonéré", "Droit de timbre");
		assertThat(pdf(ifu.owner(), SALES + "/" + ifuInvoice.at("/id").asLong() + "/pdf?lang=ar").assertPdf().text())
			.contains("IFU");
		// back to NORMAL: the validated invoice keeps its IFU snapshot (mention still printed)
		companySettings(ifu, "taxRegime", "NORMAL");
		assertThat(pdf(ifu.owner(), SALES + "/" + ifuInvoice.at("/id").asLong() + "/pdf").assertPdf().text())
			.contains("Non assujetti à la TVA");
	}

	private static byte[] image(String format) {
		java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(120, 60,
				java.awt.image.BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D g = img.createGraphics();
		g.setColor(new java.awt.Color(31, 58, 95));
		g.fillRect(0, 0, 120, 60);
		g.setColor(java.awt.Color.WHITE);
		g.fillOval(30, 10, 60, 40);
		g.dispose();
		java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
		try {
			javax.imageio.ImageIO.write(img, format, out);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		return out.toByteArray();
	}

	/** A PNG signature followed by filler bytes: {@code size} bytes in all (the server only reads the signature). */
	private static byte[] fakePng(int size) {
		byte[] bytes = new byte[size];
		byte[] signature = { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A };
		System.arraycopy(signature, 0, bytes, 0, signature.length);
		return bytes;
	}

	@Test
	void companyLogoUploadLimitsAndPrint() {
		Shop shop = shop("Impression Logo");
		Api owner = shop.owner();
		String logoUrl = "/api/settings/company/logo";
		assertThat(owner.get("/api/settings/company").at("/hasLogo").asBoolean()).isFalse();
		assertThat(owner.get(logoUrl).code()).isEqualTo("NOT_FOUND");

		// refused: not an image, GIF, empty, above 500 KB (512 000 bytes)
		assertThat(owner.upload(logoUrl, "logo.png", "pas une image".getBytes()).code()).isEqualTo("UNSUPPORTED_FORMAT");
		assertThat(owner.upload(logoUrl, "logo.gif", "GIF89a-------".getBytes()).code()).isEqualTo("UNSUPPORTED_FORMAT");
		assertThat(owner.upload(logoUrl, "logo.png", new byte[0]).code()).isEqualTo("EMPTY_FILE");
		Res tooBig = owner.upload(logoUrl, "logo.png", fakePng(512_001));
		assertThat(tooBig.status()).isEqualTo(413);
		assertThat(tooBig.code()).isEqualTo("FILE_TOO_LARGE");
		assertThat(tooBig.at("/details/maxBytes").asInt()).isEqualTo(512_000);
		Res limit = owner.upload(logoUrl, "logo.png", fakePng(512_000));
		assertThat(limit.status()).as("exactly 500 KB: accepted").isEqualTo(200);

		// a real PNG, then a JPEG (the file name does not matter, the first bytes do)
		byte[] png = image("png");
		Res uploaded = owner.upload(logoUrl, "nimporte.bin", png);
		assertThat(uploaded.status()).as("%s", uploaded.body()).isEqualTo(200);
		assertThat(uploaded.at("/contentType").asString()).isEqualTo("image/png");
		assertThat(uploaded.at("/size").asInt()).isEqualTo(png.length);
		var read = owner.raw(logoUrl).getResponse();
		assertThat(read.getStatus()).isEqualTo(200);
		assertThat(read.getContentType()).isEqualTo("image/png");
		assertThat(read.getContentAsByteArray()).isEqualTo(png);
		assertThat(owner.get("/api/settings/company").at("/hasLogo").asBoolean()).isTrue();
		// the settings PUT (whole object) does not touch the logo
		companySettings(shop, "tradeName", "Logo Gros");
		assertThat(owner.get("/api/settings/company").at("/hasLogo").asBoolean()).isTrue();

		// printed on the documents
		long p = product(shop, "P", shop.tva19());
		price(shop, p, "10");
		long c = customer(shop, "C");
		JsonNode pf = validatedSale(owner, salesDoc("PROFORMA", shop, c, List.of(sale(p, "1"))));
		PdfDoc withLogo = pdf(owner, SALES + "/" + pf.at("/id").asLong() + "/pdf").assertPdf();
		save("proforma-logo.pdf", withLogo);
		assertThat(withLogo.images()).as("the logo is in the PDF").isPositive();
		byte[] jpeg = image("jpg");
		assertThat(owner.upload(logoUrl, "logo.jpg", jpeg).at("/contentType").asString()).isEqualTo("image/jpeg");
		assertThat(pdf(owner, SALES + "/" + pf.at("/id").asLong() + "/pdf?lang=ar").assertPdf().images()).isPositive();

		// changing it: platform.settings.edit only (the Gérant has not); reading it: platform.settings.view (V22)
		Api manager = login(createUser(shop.tenant(), shop.companyId(), SystemRole.MANAGER), PASSWORD);
		assertThat(manager.upload(logoUrl, "logo.png", png).status()).isEqualTo(403);
		assertThat(manager.get(logoUrl).status()).isEqualTo(200);
		assertThat(manager.delete(logoUrl).status()).isEqualTo(403);

		assertThat(owner.delete(logoUrl).status()).isEqualTo(204);
		assertThat(owner.get(logoUrl).code()).isEqualTo("NOT_FOUND");
		assertThat(owner.get("/api/settings/company").at("/hasLogo").asBoolean()).isFalse();
		assertThat(pdf(owner, SALES + "/" + pf.at("/id").asLong() + "/pdf").assertPdf().images()).isZero();
	}

	@Test
	void permissionsDepotAccessAndCompanyIsolation() {
		JsonNode invoice = validatedSale(s.owner(), salesDoc("INVOICE", s, c1, List.of(sale(a, "1")),
				"paymentMethod", "TERM"));
		String url = SALES + "/" + invoice.at("/id").asLong() + "/pdf";
		Res order = createDoc(s.owner(), doc("ORDER", s, List.of(line(a, "1", "90"))));
		String orderUrl = "/api/purchases/documents/" + order.id() + "/pdf";

		// sales.view is what counts (Magasinier has it); purchases.view for the order (the cashier has not)
		Api keeper = login(createUser(s.tenant(), s.companyId(), SystemRole.WAREHOUSE_KEEPER), PASSWORD);
		pdf(keeper, url).assertPdf();
		pdf(keeper, orderUrl).assertPdf();
		Api cashier = login(createUser(s.tenant(), s.companyId(), SystemRole.CASHIER), PASSWORD);
		assertThat(pdf(cashier, orderUrl).status()).isEqualTo(403);
		Api buyer = login(customRoleUser(s, "Acheteur seul", Set.of("purchases.view")), s.tenant().password());
		assertThat(pdf(buyer, url).status()).isEqualTo(403);
		assertThat(pdf(buyer, SALES + "/" + invoice.at("/id").asLong() + "/ticket").status()).isEqualTo(403);
		assertThat(new dz.erp.backend.platform.ApiClient(mvc, json).get(url).getResponse().getStatus())
			.as("not logged in").isEqualTo(401);

		// a user limited to another depot: the document does not exist for him
		long d2 = db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'IMP2', 'Dépôt 2') RETURNING id")
			.params(s.tenant().tenantId(), s.companyId()).query(Long.class).single();
		Api limited = login(createUser(s.tenant(), s.companyId(), SystemRole.MANAGER, d2), PASSWORD);
		assertThat(pdf(limited, url).code()).isEqualTo("NOT_FOUND");
		assertThat(pdf(limited, orderUrl).code()).isEqualTo("NOT_FOUND");
		assertThat(pdf(s.owner(), SALES + "/999999999/pdf").code()).isEqualTo("NOT_FOUND");

		// another company of the same tenant: not found
		long company2 = db.sql("INSERT INTO company (tenant_id, legal_name) VALUES (?, 'Impression 2 SARL') RETURNING id")
			.param(s.tenant().tenantId()).query(Long.class).single();
		assertThat(s.owner().selectCompany(company2).status()).isEqualTo(200);
		assertThat(pdf(s.owner(), url).code()).isEqualTo("NOT_FOUND");
		assertThat(pdf(s.owner(), orderUrl).code()).isEqualTo("NOT_FOUND");
		assertThat(s.owner().selectCompany(s.companyId()).status()).isEqualTo(200);
		pdf(s.owner(), url).assertPdf();
	}

}
