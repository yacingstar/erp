package dz.erp.backend.masterdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.platform.access.SystemRole;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Excel / CSV import: templates, preview with every error and its row number, commit all-or-nothing,
 * onExisting=update, xlsx and CSV (UTF-8 with / without BOM, Windows-1252, ";" and ","), Arabic, families created,
 * file limits, and the price permission.
 */
class ImportIntegrationTests extends IntegrationTestBase {

	private static final String PRODUCTS = "/api/masterdata/import/products";

	private static final List<String> PRODUCT_HEADERS = List.of("Code", "Code-barres", "Désignation FR",
			"Désignation AR", "Famille", "Unité", "TVA", "Stock minimum", "Prix Gros", "Prix Détail", "Conditionnement",
			"Qté par conditionnement", "Code-barres conditionnement");

	// ---------- file builders ----------

	/** An .xlsx file: first row = headers; a value may be a String (text cell), a Number, or null (empty cell). */
	private static byte[] xlsx(List<String> headers, List<List<Object>> rows) {
		try (XSSFWorkbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
			Sheet sheet = workbook.createSheet("Feuil1");
			Row header = sheet.createRow(0);
			for (int i = 0; i < headers.size(); i++) {
				header.createCell(i).setCellValue(headers.get(i));
			}
			for (int r = 0; r < rows.size(); r++) {
				List<Object> values = rows.get(r);
				if (values == null) {
					continue;                                      // an empty row in the middle of the sheet
				}
				Row row = sheet.createRow(r + 1);
				for (int c = 0; c < values.size(); c++) {
					Object value = values.get(c);
					if (value instanceof Number n) {
						row.createCell(c).setCellValue(n.doubleValue());
					}
					else if (value != null) {
						row.createCell(c).setCellValue(value.toString());
					}
				}
			}
			workbook.write(out);
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static List<Object> row(Object... values) {
		return Arrays.asList(values);
	}

	private static byte[] csv(String text, Charset charset, boolean bom) {
		byte[] body = text.getBytes(charset);
		if (!bom) {
			return body;
		}
		byte[] withBom = new byte[body.length + 3];
		withBom[0] = (byte) 0xEF;
		withBom[1] = (byte) 0xBB;
		withBom[2] = (byte) 0xBF;
		System.arraycopy(body, 0, withBom, 3, body.length);
		return withBom;
	}

	private static List<String> errors(JsonNode report) {
		List<String> errors = new ArrayList<>();
		report.get("errors").forEach(e -> errors.add(e.get("row").asInt() + ":" + e.get("column").asString() + ":"
				+ e.get("code").asString()));
		return errors;
	}

	private long products(Onboarded t) {
		return db.sql("SELECT count(*) FROM product WHERE company_id = ?").param(t.companyId()).query(Long.class).single();
	}

	private String productName(Onboarded t, String code, String column) {
		return db.sql("SELECT " + column + " FROM product WHERE company_id = ? AND code = ?")
			.params(t.companyId(), code).query(String.class).single();
	}

	private BigDecimal basePrice(Onboarded t, String code, String level) {
		return db.sql("""
				SELECT pp.price_ht FROM product_price pp
				  JOIN product p ON p.id = pp.product_id
				  JOIN price_level l ON l.id = pp.price_level_id
				 WHERE p.company_id = ? AND p.code = ? AND l.name = ? AND pp.packaging_id IS NULL""")
			.params(t.companyId(), code, level).query(BigDecimal.class).optional().orElse(null);
	}

	// ---------- templates ----------

	@Test
	void templatesHaveFrenchHeadersAndOnePriceColumnPerLevel() throws IOException {
		Onboarded t = onboard("Import Modèles");
		Api owner = owner(t);
		MvcResult file = owner.raw("/api/masterdata/import/templates/products.xlsx");
		assertThat(file.getResponse().getStatus()).isEqualTo(200);
		assertThat(file.getResponse().getContentType()).contains("spreadsheetml");
		assertThat(file.getResponse().getHeader("Content-Disposition")).contains("modele-produits.xlsx");
		byte[] template = file.getResponse().getContentAsByteArray();
		try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(template))) {
			Row header = workbook.getSheetAt(0).getRow(0);
			List<String> headers = new ArrayList<>();
			header.forEach(c -> headers.add(c.getStringCellValue()));
			assertThat(headers).containsExactly("Code *", "Code-barres", "Désignation FR *", "Désignation AR", "Famille",
					"Unité *", "TVA *", "Stock minimum", "Prix Gros", "Prix Demi-gros", "Prix Détail", "Conditionnement",
					"Qté par conditionnement", "Code-barres conditionnement");
			assertThat(workbook.getSheetAt(0).getRow(1).getCell(3).getStringCellValue()).as("Arabic example")
				.isEqualTo("مياه معدنية 1.5 لتر");
		}

		Res preview = owner.upload(PRODUCTS, "modele-produits.xlsx", template);
		assertThat(preview.status()).as("the template itself imports cleanly").isEqualTo(200);
		assertThat(preview.at("/toCreate").asInt()).isEqualTo(1);
		assertThat(preview.at("/errorCount").asInt()).isZero();
		assertThat(preview.at("/newFamilies/0").asString()).isEqualTo("Boissons");

		owner.post("/api/masterdata/price-levels/" + idOf("price_level", t.companyId(), "name", "Demi-gros") + "/archive");
		try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(
				owner.raw("/api/masterdata/import/templates/products.xlsx").getResponse().getContentAsByteArray()))) {
			List<String> headers = new ArrayList<>();
			workbook.getSheetAt(0).getRow(0).forEach(c -> headers.add(c.getStringCellValue()));
			assertThat(headers).contains("Prix Gros", "Prix Détail").doesNotContain("Prix Demi-gros");
		}
		try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(
				owner.raw("/api/masterdata/import/templates/customers.xlsx").getResponse().getContentAsByteArray()))) {
			List<String> headers = new ArrayList<>();
			workbook.getSheetAt(0).getRow(0).forEach(c -> headers.add(c.getStringCellValue()));
			assertThat(headers).startsWith("Code *", "Nom *").contains("Niveau de prix", "Plafond de crédit", "Exonéré TVA");
		}
		try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(
				owner.raw("/api/masterdata/import/templates/suppliers.xlsx").getResponse().getContentAsByteArray()))) {
			List<String> headers = new ArrayList<>();
			workbook.getSheetAt(0).getRow(0).forEach(c -> headers.add(c.getStringCellValue()));
			assertThat(headers).contains("NIF", "Délai de paiement (jours)").doesNotContain("Niveau de prix");
		}
		assertThat(owner.get("/api/masterdata/import/templates/invoices.xlsx").code()).isEqualTo("VALIDATION_ERROR");
		Api cashier = login(createUser(t, t.companyId(), SystemRole.CASHIER), PASSWORD);
		assertThat(cashier.raw("/api/masterdata/import/templates/products.xlsx").getResponse().getStatus())
			.isEqualTo(403);
		assertThat(cashier.upload(PRODUCTS, "modele.xlsx", template).status()).isEqualTo(403);
	}

	// ---------- preview ----------

	@Test
	void previewListsEveryErrorWithItsRowNumberAndWritesNothing() {
		Onboarded t = onboard("Import Aperçu");
		Api owner = owner(t);
		byte[] file = xlsx(PRODUCT_HEADERS, Arrays.asList(
				row("P1", "6130000000017", "Lait", "حليب", "Laitiers", "PCS", "TVA19", 10, 100, 120),   // row 2: OK
				row(null, null, "Sans code", null, null, "PCS", "TVA19"),                               // row 3
				row("P3", null, "Unité inconnue", null, null, "XX", "TVA19", null, "abc"),               // row 4
				row("P4", "6130000000017", "Même code-barres", null, null, "PCS", "TVA19"),              // row 5
				null,                                                                                    // row 6: empty
				row("P1", null, "Code en double", null, null, "PCS", "9"),                              // row 7
				row("P8", null, "Stock négatif", null, null, "kg", "tva9", -1, null, null, null, 6)));   // row 8

		Res preview = owner.upload(PRODUCTS, "produits.xlsx", file);

		assertThat(preview.status()).isEqualTo(200);
		JsonNode report = preview.body();
		assertThat(report.get("mode").asString()).isEqualTo("preview");
		assertThat(report.get("totalRows").asInt()).as("the empty row is skipped").isEqualTo(6);
		assertThat(report.get("toCreate").asInt()).isEqualTo(1);
		assertThat(report.get("rowsWithErrors").asInt()).isEqualTo(5);
		assertThat(errors(report)).containsExactly(
				"3:Code:REQUIRED",
				"4:Unité:UNKNOWN_REFERENCE",
				"4:Prix Gros:INVALID_NUMBER",
				"5:Code-barres:DUPLICATE_IN_FILE",
				"7:Code:DUPLICATE_IN_FILE",
				"8:Stock minimum:OUT_OF_RANGE",
				"8:Conditionnement:PACKAGING_INCOMPLETE");
		assertThat(report.at("/errors/3/params/firstRow").asInt()).isEqualTo(2);
		assertThat(report.at("/errors/1/params/value").asString()).isEqualTo("XX");
		assertThat(report.get("newFamilies").get(0).asString()).isEqualTo("Laitiers");
		assertThat(report.get("committed").asBoolean()).isFalse();
		assertThat(products(t)).as("preview never writes").isZero();
		assertThat(db.sql("SELECT count(*) FROM product_family WHERE company_id = ?").param(t.companyId())
			.query(Long.class).single()).isZero();
	}

	// ---------- commit ----------

	@Test
	void commitIsAllOrNothing() {
		Onboarded t = onboard("Import Commit");
		Api owner = owner(t);
		List<List<Object>> rows = new ArrayList<>(List.of(
				row("E1", "6130000000101", "Huile 5 L", "زيت 5 لتر", "Épicerie", "L", "TVA19", 5, 900, 1000,
						"Carton de 4", 4, "6130000000118"),
				row("E2", null, "Sucre 1 kg", "سكر", "épicerie", "KG", "TVA9", null, "95,5"),
				row("E3", null, "Erreur", null, null, "PCS", "TVA77")));                 // unknown TVA
		Res refused = owner.upload(PRODUCTS + "?mode=commit", "produits.xlsx", xlsx(PRODUCT_HEADERS, rows));
		assertThat(refused.status()).isEqualTo(400);
		assertThat(refused.code()).isEqualTo("IMPORT_HAS_ERRORS");
		assertThat(refused.at("/details/report/errorCount").asInt()).isEqualTo(1);
		assertThat(refused.at("/details/report/errors/0/row").asInt()).isEqualTo(4);
		assertThat(refused.at("/details/report/committed").asBoolean()).isFalse();
		assertThat(products(t)).as("nothing imported, not even the valid rows").isZero();
		assertThat(db.sql("SELECT count(*) FROM product_family WHERE company_id = ?").param(t.companyId())
			.query(Long.class).single()).as("no family either").isZero();

		rows.set(2, row("E3", null, "Riz", null, null, "PCS", "19%"));
		Res done = owner.upload(PRODUCTS + "?mode=commit", "produits.xlsx", xlsx(PRODUCT_HEADERS, rows));
		assertThat(done.status()).isEqualTo(200);
		assertThat(done.at("/committed").asBoolean()).isTrue();
		assertThat(done.at("/toCreate").asInt()).isEqualTo(3);
		assertThat(done.at("/newFamilies").size()).as("'Épicerie' and 'épicerie' are one family").isEqualTo(1);
		assertThat(products(t)).isEqualTo(3);
		assertThat(productName(t, "E1", "name_ar")).isEqualTo("زيت 5 لتر");
		assertThat(basePrice(t, "E1", "Gros")).isEqualByComparingTo("900");
		assertThat(basePrice(t, "E2", "Gros")).isEqualByComparingTo("95.5");
		assertThat(basePrice(t, "E2", "Détail")).isNull();
		long family = idOf("product_family", t.companyId(), "name", "Épicerie");
		assertThat(db.sql("SELECT count(*) FROM product WHERE company_id = ? AND family_id = ?")
			.params(t.companyId(), family).query(Long.class).single()).isEqualTo(2);
		assertThat(db.sql("""
				SELECT pk.qty_per_package FROM product_packaging pk JOIN product p ON p.id = pk.product_id
				 WHERE p.company_id = ? AND p.code = 'E1' AND pk.barcode = '6130000000118'""")
			.param(t.companyId()).query(BigDecimal.class).single()).isEqualByComparingTo("4");
		assertThat(db.sql("SELECT created_by FROM product WHERE company_id = ? AND code = 'E1'").param(t.companyId())
			.query(Long.class).single()).as("audited like an API write").isNotNull();
		long tva19 = idOf("tax_rate", t.companyId(), "code", "TVA19");
		assertThat(db.sql("SELECT tax_rate_id FROM product WHERE company_id = ? AND code = 'E3'").param(t.companyId())
			.query(Long.class).single()).as("TVA given as a rate").isEqualTo(tva19);

		Res again = owner.upload(PRODUCTS + "?mode=commit", "produits.xlsx", xlsx(PRODUCT_HEADERS, rows));
		assertThat(again.code()).as("onExisting=error by default").isEqualTo("IMPORT_HAS_ERRORS");
		assertThat(again.at("/details/report/errors/0/code").asString()).isEqualTo("DUPLICATE_CODE");
	}

	@Test
	void onExistingUpdateChangesOnlyTheGivenCells() {
		Onboarded t = onboard("Import MAJ");
		Api owner = owner(t);
		long pcs = idOf("unit", t.companyId(), "code", "PCS");
		long tva = idOf("tax_rate", t.companyId(), "code", "TVA19");
		long gros = idOf("price_level", t.companyId(), "name", "Gros");
		long id = owner.post("/api/masterdata/products", body("code", "U1", "nameFr", "Ancien nom", "nameAr", "قديم",
				"barcode", "5550001", "baseUnitId", pcs, "taxRateId", tva, "minStock", 3)).id();
		owner.putCurrent("/api/masterdata/products/" + id + "/prices", java.util.Map.of("prices", List.of(
				body("priceLevelId", gros, "priceHt", 10))));

		byte[] file = xlsx(PRODUCT_HEADERS, List.of(
				row("U1", null, "Nouveau nom", null, null, null, null, null, 12, null, "Carton", 12, "5550002"),
				row("U2", null, "Nouveau produit", null, null, "PCS", "TVA19")));
		Res errorMode = owner.upload(PRODUCTS, "maj.xlsx", file);
		assertThat(errors(errorMode.body())).containsExactly("2:Code:DUPLICATE_CODE");

		Res preview = owner.upload(PRODUCTS + "?onExisting=update", "maj.xlsx", file);
		assertThat(preview.at("/toUpdate").asInt()).isEqualTo(1);
		assertThat(preview.at("/toCreate").asInt()).isEqualTo(1);
		assertThat(preview.at("/errorCount").asInt()).as("unit / TVA may be empty on update").isZero();

		Res committed = owner.upload(PRODUCTS + "?mode=commit&onExisting=update", "maj.xlsx", file);
		assertThat(committed.at("/committed").asBoolean()).isTrue();
		JsonNode product = owner.get("/api/masterdata/products/" + id).body();
		assertThat(product.get("nameFr").asString()).isEqualTo("Nouveau nom");
		assertThat(product.get("nameAr").asString()).as("empty cell = unchanged").isEqualTo("قديم");
		assertThat(product.get("barcode").asString()).isEqualTo("5550001");
		assertThat(product.get("minStock").decimalValue()).isEqualByComparingTo("3");
		assertThat(product.get("packagings").size()).isEqualTo(1);
		assertThat(basePrice(t, "U1", "Gros")).isEqualByComparingTo("12");

		byte[] second = xlsx(PRODUCT_HEADERS, List.of(row("U1", null, null, null, null, null, null, null, null, null,
				"carton", 24)));
		assertThat(owner.upload(PRODUCTS + "?mode=commit&onExisting=update", "maj2.xlsx", second).status()).isEqualTo(200);
		JsonNode packs = owner.get("/api/masterdata/products/" + id).body().get("packagings");
		assertThat(packs.size()).as("same name = same packaging, updated").isEqualTo(1);
		assertThat(packs.get(0).get("qtyPerPackage").decimalValue()).isEqualByComparingTo("24");
		assertThat(packs.get(0).get("barcode").asString()).isEqualTo("5550002");

		byte[] clash = xlsx(PRODUCT_HEADERS, List.of(row("U3", "5550002", "Conflit", null, null, "PCS", "TVA19")));
		assertThat(errors(owner.upload(PRODUCTS, "clash.xlsx", clash).body()))
			.as("barcode of an existing packaging").containsExactly("2:Code-barres:DUPLICATE_BARCODE");
	}

	// ---------- CSV ----------

	@Test
	void csvEncodingsAndSeparatorsAreDetected() {
		Onboarded t = onboard("Import CSV");
		Api owner = owner(t);

		String utf8 = "Code;Désignation FR;Désignation AR;Unité;TVA;Prix Gros\n"
				+ "A1;Dattes Deglet Nour;تمر دقلة نور;KG;TVA9;\"450,50\"\n";
		Res withBom = owner.upload(PRODUCTS + "?mode=commit", "excel-utf8.csv", csv(utf8, StandardCharsets.UTF_8, true));
		assertThat(withBom.status()).isEqualTo(200);
		assertThat(productName(t, "A1", "name_ar")).isEqualTo("تمر دقلة نور");
		assertThat(productName(t, "A1", "name_fr")).as("BOM not glued to the first header").isEqualTo("Dattes Deglet Nour");
		assertThat(basePrice(t, "A1", "Gros")).isEqualByComparingTo("450.50");

		String comma = "code,designation fr,designation ar,unite,tva,prix gros\r\n"
				+ "A2,\"Couscous, moyen\",كسكس,KG,TVA19,120.25\r\n";
		Res noBom = owner.upload(PRODUCTS + "?mode=commit", "export.csv", csv(comma, StandardCharsets.UTF_8, false));
		assertThat(noBom.status()).isEqualTo(200);
		assertThat(productName(t, "A2", "name_fr")).isEqualTo("Couscous, moyen");
		assertThat(productName(t, "A2", "name_ar")).isEqualTo("كسكس");
		assertThat(basePrice(t, "A2", "Gros")).isEqualByComparingTo("120.25");

		String latin = "Code;Désignation FR;Unité;TVA;Prix Détail\n"
				+ "A3;Crème brûlée à l'œuf;PCS;TVA19;1 250,00\n";
		Res windows = owner.upload(PRODUCTS + "?mode=commit", "excel-ancien.csv",
				csv(latin, Charset.forName("windows-1252"), false));
		assertThat(windows.status()).isEqualTo(200);
		assertThat(productName(t, "A3", "name_fr")).isEqualTo("Crème brûlée à l'œuf");
		assertThat(basePrice(t, "A3", "Détail")).isEqualByComparingTo("1250");
	}

	@Test
	void customersAndSuppliers() {
		Onboarded t = onboard("Import Partenaires");
		Api owner = owner(t);
		long gros = idOf("price_level", t.companyId(), "name", "Gros");
		long detail = idOf("price_level", t.companyId(), "name", "Détail");
		String customers = "Code;Nom;Téléphone;Wilaya;Email;Régime fiscal;Exonéré TVA;Niveau de prix;Plafond de crédit;"
				+ "Délai de paiement (jours)\n"
				+ "K1;Alimentation Nour;0550 11 22 33;Sétif;nour@example.dz;ifu;oui;détail;150 000,00;30\n"
				+ "K2;مؤسسة الأمل;0661 00 00 01;وهران;;;;;;\n";
		Res committed = owner.upload("/api/masterdata/import/customers?mode=commit", "clients.csv",
				csv(customers, StandardCharsets.UTF_8, true));
		assertThat(committed.status()).isEqualTo(200);
		assertThat(committed.at("/toCreate").asInt()).isEqualTo(2);
		long k1 = idOf("customer", t.companyId(), "code", "K1");
		JsonNode c1 = owner.get("/api/masterdata/customers/" + k1).body();
		assertThat(c1.get("priceLevelId").asLong()).isEqualTo(detail);
		assertThat(c1.get("creditLimit").decimalValue()).isEqualByComparingTo("150000");
		assertThat(c1.get("taxRegime").asString()).isEqualTo("IFU");
		assertThat(c1.get("tvaExempt").asBoolean()).isTrue();
		assertThat(c1.get("paymentTermsDays").asInt()).isEqualTo(30);
		JsonNode c2 = owner.get("/api/masterdata/customers/" + idOf("customer", t.companyId(), "code", "K2")).body();
		assertThat(c2.get("name").asString()).isEqualTo("مؤسسة الأمل");
		assertThat(c2.get("wilaya").asString()).isEqualTo("وهران");
		assertThat(c2.get("priceLevelId").asLong()).as("default level").isEqualTo(gros);
		assertThat(c2.get("creditLimit").isNull()).isTrue();

		String bad = "Code;Nom;Email;Niveau de prix;Exonéré TVA\nK3;X;pas-un-email;Platine;peut-être\nCOMPTOIR;Y;;;\n";
		assertThat(errors(owner.upload("/api/masterdata/import/customers", "clients.csv",
				csv(bad, StandardCharsets.UTF_8, false)).body())).containsExactly("2:Email:INVALID_EMAIL",
						"2:Exonéré TVA:INVALID_VALUE", "2:Niveau de prix:UNKNOWN_REFERENCE", "3:Code:DUPLICATE_CODE");

		byte[] suppliers = xlsx(List.of("Code", "Nom", "NIF", "RC", "Délai de paiement (jours)"), List.of(
				row("F1", "Cevital", "000016001234567", 16001234567L, 60), row("F2", "Ifri", null, null, null)));
		Res sup = owner.upload("/api/masterdata/import/suppliers?mode=commit", "fournisseurs.xlsx", suppliers);
		assertThat(sup.at("/toCreate").asInt()).isEqualTo(2);
		JsonNode f1 = owner.get("/api/masterdata/suppliers/" + idOf("supplier", t.companyId(), "code", "F1")).body();
		assertThat(f1.get("nif").asString()).as("text cell: leading zeros kept").isEqualTo("000016001234567");
		assertThat(f1.get("rc").asString()).as("number cell: plain digits, not 1.6E10").isEqualTo("16001234567");
		assertThat(f1.get("paymentTermsDays").asInt()).isEqualTo(60);
	}

	// ---------- limits ----------

	@Test
	void fileLimitsAndFormats() {
		Onboarded t = onboard("Import Limites");
		Api owner = owner(t);

		Res tooLarge = owner.upload(PRODUCTS, "gros.csv", new byte[10 * 1024 * 1024 + 1]);
		assertThat(tooLarge.status()).isEqualTo(413);
		assertThat(tooLarge.code()).isEqualTo("FILE_TOO_LARGE");

		StringBuilder many = new StringBuilder("Code;Désignation FR;Unité;TVA\n");
		for (int i = 1; i <= 20_001; i++) {
			many.append('P').append(i).append(";Produit;PCS;TVA19\n");
		}
		Res tooMany = owner.upload(PRODUCTS, "beaucoup.csv", csv(many.toString(), StandardCharsets.UTF_8, false));
		assertThat(tooMany.code()).isEqualTo("TOO_MANY_ROWS");
		assertThat(tooMany.at("/details/maxRows").asInt()).isEqualTo(20_000);
		List<List<Object>> rows = new ArrayList<>();
		for (int i = 1; i <= 20_001; i++) {
			rows.add(row("X" + i, null, "Produit", null, null, "PCS", "TVA19"));
		}
		assertThat(owner.upload(PRODUCTS, "beaucoup.xlsx", xlsx(PRODUCT_HEADERS, rows)).code()).isEqualTo("TOO_MANY_ROWS");

		assertThat(owner.upload(PRODUCTS, "ancien.xls", new byte[] { (byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0 })
			.code()).isEqualTo("UNSUPPORTED_FORMAT");
		assertThat(owner.upload(PRODUCTS, "faux.xlsx", "pas un tableur".getBytes(StandardCharsets.UTF_8)).code())
			.isEqualTo("UNSUPPORTED_FORMAT");
		assertThat(owner.upload(PRODUCTS, "corrompu.xlsx", new byte[] { 'P', 'K', 3, 4, 1, 2, 3 }).code())
			.isEqualTo("UNSUPPORTED_FORMAT");
		assertThat(owner.upload(PRODUCTS, "vide.csv", new byte[0]).code()).isEqualTo("EMPTY_FILE");

		Res missing = owner.upload(PRODUCTS, "sans-tva.csv",
				csv("Code;Désignation FR;Unité\nP1;Produit;PCS\n", StandardCharsets.UTF_8, false));
		assertThat(missing.code()).isEqualTo("MISSING_COLUMN");
		assertThat(missing.at("/details/columns/0").asString()).isEqualTo("TVA");
		assertThat(owner.upload(PRODUCTS, "niveau.csv",
				csv("Code;Désignation FR;Unité;TVA;Prix Platine\nP1;Produit;PCS;TVA19;10\n", StandardCharsets.UTF_8,
						false)).code()).isEqualTo("UNKNOWN_PRICE_LEVEL");
		assertThat(owner.upload(PRODUCTS + "?mode=maybe", "p.csv", csv("Code\n", StandardCharsets.UTF_8, false)).code())
			.isEqualTo("VALIDATION_ERROR");
		assertThat(products(t)).isZero();
	}

	@Test
	void pricesNeedThePricePermission() {
		Onboarded t = onboard("Import Droits Prix");
		long role = db.sql("INSERT INTO role (tenant_id, name) VALUES (?, 'Saisie catalogue') RETURNING id")
			.param(t.tenantId()).query(Long.class).single();
		for (String code : List.of("masterdata.view", "masterdata.edit")) {
			db.sql("INSERT INTO role_permission (tenant_id, role_id, permission) VALUES (?, ?, ?)")
				.params(t.tenantId(), role, code).update();
		}
		String phone = "+213" + nextPhone().substring(1);
		long user = db.sql("INSERT INTO app_user (tenant_id, full_name, phone, password_hash) VALUES (?, 'Saisie', ?, ?) RETURNING id")
			.params(t.tenantId(), phone, PasswordEncoderFactories.createDelegatingPasswordEncoder().encode(PASSWORD))
			.query(Long.class).single();
		db.sql("INSERT INTO user_access (tenant_id, user_id, company_id, depot_id, role_id) VALUES (?, ?, ?, NULL, ?)")
			.params(t.tenantId(), user, t.companyId(), role).update();
		Api catalogue = login(phone, PASSWORD);

		String withPrice = "Code;Désignation FR;Unité;TVA;Prix Gros\nZ1;Produit;PCS;TVA19;10\n";
		assertThat(errors(catalogue.upload(PRODUCTS, "p.csv", csv(withPrice, StandardCharsets.UTF_8, false)).body()))
			.containsExactly("2:Prix Gros:PERMISSION_REQUIRED");
		String withoutPrice = "Code;Désignation FR;Unité;TVA;Prix Gros\nZ1;Produit;PCS;TVA19;\n";
		Res ok = catalogue.upload(PRODUCTS + "?mode=commit", "p.csv", csv(withoutPrice, StandardCharsets.UTF_8, false));
		assertThat(ok.at("/committed").asBoolean()).isTrue();
	}

}
