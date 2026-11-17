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
 * Prompt 25 item 0c, only with {@code -Dperf=true} (it adds a few minutes):
 * {@code .\mvnw test -Dtest=PartnerImportPerformanceTests -Dperf=true}.
 * <p>
 * 20 000 customers (the file limit) with every column filled, an opening balance (« Solde initial ») on every second
 * row, as ONE CSV file through the real HTTP chain (RLS on): preview, commit (create), commit again with
 * onExisting=update; then 20 000 suppliers (create). Checks the rows written (customers, opening balances, the audit
 * columns, the version, one audit_log row) and prints the times; they are also written to
 * target/import-samples/partner-performance.txt.
 */
@EnabledIfSystemProperty(named = "perf", matches = "true")
class PartnerImportPerformanceTests extends IntegrationTestBase {

	static final int ROWS = 20_000;

	private static final String COMMON_HEADER = "Code;Nom;Contact;Adresse;Wilaya;Commune;Téléphone;Téléphone 2;Email;RC;"
			+ "NIF;NIS;AI;";

	@Test
	void twentyThousandCustomersThenSuppliers() throws IOException {
		Onboarded t = onboard("Partner import performance");
		Api owner = owner(t);
		long company = t.companyId();
		List<String> lines = new ArrayList<>();

		// ---------- customers ----------
		StringBuilder csv = new StringBuilder(COMMON_HEADER + "Régime fiscal;Exonéré TVA;Niveau de prix;"
				+ "Plafond de crédit;Délai de paiement (jours);Notes;Solde initial;Date solde initial\n");
		for (int i = 1; i <= ROWS; i++) {
			common(csv, "CLI", "Client performance ", i);
			csv.append(i % 11 == 0 ? "IFU" : "NORMAL").append(';')
				.append(i % 13 == 0 ? "oui" : "non").append(';')
				.append(i % 3 == 0 ? "Demi-gros" : "Gros").append(';')
				.append(i % 4 == 0 ? "" : String.valueOf(50_000 + i)).append(';')
				.append(i % 60).append(';')
				.append("Note ").append(i).append(';')
				.append(i % 2 == 0 ? (1000 + i) + ",50;01/01/2026" : ";").append('\n');
		}
		byte[] file = csv.toString().getBytes(StandardCharsets.UTF_8);
		long[] customerTimes = run(owner, "customers", file);
		assertThat(count("customer", company)).isEqualTo(ROWS + 1);            // + COMPTOIR
		assertThat(db.sql("SELECT COUNT(*) FROM opening_balance WHERE company_id = ? AND customer_id IS NOT NULL")
			.param(company).query(Long.class).single()).isEqualTo(ROWS / 2);
		assertThat(db.sql("""
				SELECT COUNT(*) FROM customer WHERE company_id = ? AND code LIKE 'CLI%' AND (created_by IS NULL
				   OR updated_by IS NULL OR created_at IS NULL OR updated_at IS NULL OR version <> 2)""")
			.param(company).query(Long.class).single()).as("audit columns filled, version 1 then +1").isZero();
		assertThat(db.sql("""
				SELECT COUNT(*) FROM audit_log WHERE tenant_id = ? AND action = 'IMPORT_CUSTOMERS'
				   AND (new_values ->> 'created')::int = ?""").params(t.tenantId(), ROWS).query(Long.class).single())
			.isEqualTo(1);
		lines.add("Import of " + ROWS + " customers (every column, opening balance on every 2nd row), file "
				+ file.length / 1024 + " KB");
		lines.add("preview: " + customerTimes[0] + " ms");
		lines.add("commit (create): " + customerTimes[1] + " ms");
		lines.add("commit (update): " + customerTimes[2] + " ms");

		// ---------- suppliers ----------
		StringBuilder suppliersCsv = new StringBuilder(COMMON_HEADER
				+ "Délai de paiement (jours);Notes;Solde initial;Date solde initial\n");
		for (int i = 1; i <= ROWS; i++) {
			common(suppliersCsv, "FRS", "Fournisseur performance ", i);
			suppliersCsv.append(i % 90).append(';').append("Note ").append(i).append(';')
				.append(i % 2 == 0 ? (2000 + i) + ";2026-01-01" : ";").append('\n');
		}
		byte[] suppliersFile = suppliersCsv.toString().getBytes(StandardCharsets.UTF_8);
		long t0 = System.nanoTime();
		Res commit = owner.upload("/api/masterdata/import/suppliers?mode=commit", "perf.csv", suppliersFile);
		long supplierMs = (System.nanoTime() - t0) / 1_000_000;
		assertThat(commit.status()).as("%s", commit.body()).isEqualTo(200);
		assertThat(count("supplier", company)).isEqualTo(ROWS);
		assertThat(db.sql("SELECT COUNT(*) FROM opening_balance WHERE company_id = ? AND supplier_id IS NOT NULL")
			.param(company).query(Long.class).single()).isEqualTo(ROWS / 2);
		lines.add("Import of " + ROWS + " suppliers, commit (create): " + supplierMs + " ms");

		lines.forEach(System.out::println);
		Path out = Path.of("target", "import-samples");
		Files.createDirectories(out);
		Files.write(out.resolve("partner-performance.txt"), lines);
	}

	private static void common(StringBuilder csv, String prefix, String name, int i) {
		csv.append(prefix).append(String.format("%05d", i)).append(';')
			.append(name).append(i).append(';')
			.append("Contact ").append(i).append(';')
			.append(i).append(" rue de la Performance;")
			.append("Alger;Bab Ezzouar;")
			.append(String.format("0550%06d", i)).append(';')
			.append(String.format("0660%06d", i)).append(';')
			.append(prefix.toLowerCase()).append(i).append("@example.dz;")
			.append("RC").append(i).append(";NIF").append(i).append(";NIS").append(i).append(";AI").append(i).append(';');
	}

	/** preview, commit (create), commit (update): the three times in ms. */
	private long[] run(Api owner, String type, byte[] file) {
		long t0 = System.nanoTime();
		Res preview = owner.upload("/api/masterdata/import/" + type, "perf.csv", file);
		long previewMs = (System.nanoTime() - t0) / 1_000_000;
		assertThat(preview.status()).as("%s", preview.body()).isEqualTo(200);
		assertThat(preview.at("/toCreate").asInt()).isEqualTo(ROWS);
		assertThat(preview.at("/rowsWithErrors").asInt()).as("%s", preview.body()).isZero();

		long t1 = System.nanoTime();
		Res commit = owner.upload("/api/masterdata/import/" + type + "?mode=commit", "perf.csv", file);
		long commitMs = (System.nanoTime() - t1) / 1_000_000;
		assertThat(commit.status()).as("%s", commit.body()).isEqualTo(200);
		assertThat(commit.at("/committed").asBoolean()).isTrue();

		long t2 = System.nanoTime();
		Res update = owner.upload("/api/masterdata/import/" + type + "?mode=commit&onExisting=update", "perf.csv", file);
		long updateMs = (System.nanoTime() - t2) / 1_000_000;
		assertThat(update.status()).as("%s", update.body()).isEqualTo(200);
		assertThat(update.at("/toUpdate").asInt()).isEqualTo(ROWS);
		return new long[] { previewMs, commitMs, updateMs };
	}

	private long count(String table, long companyId) {
		return db.sql("SELECT COUNT(*) FROM " + table + " WHERE company_id = ?").param(companyId).query(Long.class)
			.single();
	}

}
