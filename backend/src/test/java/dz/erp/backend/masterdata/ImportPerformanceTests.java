package dz.erp.backend.masterdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import dz.erp.backend.IntegrationTestBase;
import dz.erp.backend.platform.onboarding.OnboardingTestSupport.Onboarded;

/**
 * Prompt 24 item 7, only with {@code -Dperf=true} (it adds ~1-2 minutes):
 * {@code .\mvnw test -Dtest=ImportPerformanceTests -Dperf=true}.
 * <p>
 * 20 000 products (the file limit), each with 3 prices (Gros, Demi-gros, Détail) and 1 packaging with its barcode, in 20
 * families, as ONE CSV file through the real HTTP chain (RLS on): preview, then commit (all or nothing). Checks the
 * rows written (20 000 products, 60 000 prices, 20 000 packagings, the audit columns filled, one audit_log row) and
 * prints the times; they are also written to target/import-samples/performance.txt. The goal: commit under 60 s.
 */
@EnabledIfSystemProperty(named = "perf", matches = "true")
class ImportPerformanceTests extends IntegrationTestBase {

	static final int ROWS = 20_000;

	@Test
	void twentyThousandProductsWithPricesAndPackaging() throws IOException {
		Onboarded t = onboard("Import performance");
		Api owner = owner(t);
		StringBuilder csv = new StringBuilder(
				"Code;Code-barres;Désignation FR;Désignation AR;Famille;Unité;TVA;Stock minimum;Prix Gros;"
						+ "Prix Demi-gros;Prix Détail;Conditionnement;Qté par conditionnement;Code-barres conditionnement\n");
		for (int i = 1; i <= ROWS; i++) {
			csv.append("PERF").append(String.format("%05d", i)).append(';')
				.append(String.format("61%011d", i)).append(';')
				.append("Produit performance ").append(i).append(';')
				.append("منتج ").append(i).append(';')
				.append("Famille ").append(i % 20).append(';')
				.append("PCS;TVA19;").append(i % 7).append(';')
				.append(100 + i % 50).append(",50;").append(110 + i % 50).append(";").append(120 + i % 50).append(",25;")
				.append("Carton 12;12;").append(String.format("62%011d", i)).append('\n');
		}
		byte[] file = csv.toString().getBytes(StandardCharsets.UTF_8);

		long t0 = System.nanoTime();
		Res preview = owner.upload("/api/masterdata/import/products", "perf.csv", file);
		long previewMs = (System.nanoTime() - t0) / 1_000_000;
		assertThat(preview.status()).as("%s", preview.body()).isEqualTo(200);
		assertThat(preview.at("/toCreate").asInt()).isEqualTo(ROWS);
		assertThat(preview.at("/rowsWithErrors").asInt()).isZero();

		long t1 = System.nanoTime();
		Res commit = owner.upload("/api/masterdata/import/products?mode=commit", "perf.csv", file);
		long commitMs = (System.nanoTime() - t1) / 1_000_000;
		assertThat(commit.status()).as("%s", commit.body()).isEqualTo(200);
		assertThat(commit.at("/committed").asBoolean()).isTrue();

		long company = t.companyId();
		assertThat(count("product", company)).isEqualTo(ROWS);
		assertThat(count("product_price", company)).isEqualTo(3L * ROWS);
		assertThat(count("product_packaging", company)).isEqualTo(ROWS);
		assertThat(count("product_family", company)).isEqualTo(20);
		// the audit columns are filled like a save through the screen (author = the owner who imported)
		assertThat(db.sql("""
				SELECT COUNT(*) FROM product WHERE company_id = ? AND (created_by IS NULL OR updated_by IS NULL
				   OR created_at IS NULL OR updated_at IS NULL)""").param(company).query(Long.class).single()).isZero();
		assertThat(db.sql("SELECT COUNT(*) FROM product_price WHERE company_id = ? AND created_by IS NULL")
			.param(company).query(Long.class).single()).isZero();
		assertThat(db.sql("SELECT COUNT(*) FROM product_packaging WHERE company_id = ? AND created_by IS NULL")
			.param(company).query(Long.class).single()).isZero();
		assertThat(db.sql("""
				SELECT COUNT(*) FROM audit_log WHERE tenant_id = ? AND action = 'IMPORT_PRODUCTS'
				   AND (new_values ->> 'created')::int = ?""").params(t.tenantId(), ROWS).query(Long.class).single())
			.isEqualTo(1);

		// a second commit with onExisting=update (prices and packagings changed in place)
		long t2 = System.nanoTime();
		Res update = owner.upload("/api/masterdata/import/products?mode=commit&onExisting=update", "perf.csv", file);
		long updateMs = (System.nanoTime() - t2) / 1_000_000;
		assertThat(update.status()).as("%s", update.body()).isEqualTo(200);
		assertThat(update.at("/toUpdate").asInt()).isEqualTo(ROWS);
		assertThat(count("product_price", company)).isEqualTo(3L * ROWS);

		List<String> lines = new ArrayList<>();
		lines.add("Import of " + ROWS + " products (3 prices + 1 packaging each), file " + file.length / 1024 + " KB");
		lines.add("preview: " + previewMs + " ms");
		lines.add("commit (create): " + commitMs + " ms");
		lines.add("commit (update): " + updateMs + " ms");
		lines.forEach(System.out::println);
		Path out = Path.of("target", "import-samples");
		Files.createDirectories(out);
		Files.write(out.resolve("performance.txt"), lines);
	}

	private long count(String table, long companyId) {
		return db.sql("SELECT COUNT(*) FROM " + table + " WHERE company_id = ?").param(companyId).query(Long.class)
			.single();
	}

}
