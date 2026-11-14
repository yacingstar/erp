package dz.erp.backend.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

import dz.erp.backend.DocumentTestBase;
import dz.erp.backend.shared.security.CurrentUser;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.IllegalTransactionStateException;

/** DocumentNumbering, called directly as the tenant owner (no HTTP), on real CLI tenants, as erp_app. */
class NumberingIntegrationTests extends DocumentTestBase {

	@Autowired
	private DocumentNumbering numbering;

	private static final LocalDate TODAY = dz.erp.backend.shared.time.AlgeriaTime.today();

	@Test
	void formatAndPrefixHelpers() {
		assertThat(DocumentNumbering.format("FA-2026-", 42, 5)).isEqualTo("FA-2026-00042");
		assertThat(DocumentNumbering.format("FA-2026-", 123456, 5)).as("more digits than padding").isEqualTo("FA-2026-123456");
		assertThat(DocumentNumbering.prefixForYear("FA-2026-", 2026, 2027)).isEqualTo("FA-2027-");
		assertThat(DocumentNumbering.prefixForYear("BLI/FA-2026-", 2026, 2027)).isEqualTo("BLI/FA-2027-");
		assertThat(DocumentNumbering.prefixForYear("FA/", 2026, 2027)).as("prefix without its year").isEqualTo("FA/2027-");
	}

	@Test
	void numbersFollowAndARolledBackValidationDoesNotBurnOne() {
		Shop s = shop("Num Gapless");
		CurrentUser owner = ownerUser(s);
		int year = TODAY.getYear();
		assertThat(next(owner, DocumentType.PURCHASE_RECEIPT, null)).isEqualTo("BR-" + year + "-00001");

		// a validation that fails after taking its number: the whole transaction rolls back, the number too
		assertThatThrownBy(() -> inTransaction(owner, () -> {
			assertThat(numbering.nextNumber(DocumentType.PURCHASE_RECEIPT, null, TODAY)).isEqualTo("BR-" + year + "-00002");
			throw new IllegalStateException("validation failed");
		})).hasMessage("validation failed");

		assertThat(next(owner, DocumentType.PURCHASE_RECEIPT, null)).as("00002 was given back").isEqualTo("BR-" + year + "-00002");
		assertThat(next(owner, DocumentType.PURCHASE_INVOICE, null)).as("each type has its series").isEqualTo("FF-" + year + "-00001");
	}

	@Test
	void outsideATransactionItRefusesToRun() {
		Shop s = shop("Num Mandatory");
		assertThatThrownBy(() -> dz.erp.backend.shared.security.CurrentUserContext.callAs(ownerUser(s),
				() -> numbering.nextNumber(DocumentType.STOCK_TRANSFER, null, TODAY)))
			.isInstanceOf(IllegalTransactionStateException.class);
	}

	@Test
	void twoConcurrentValidationsNeverGetTheSameNumber() throws Exception {
		Shop s = shop("Num Concurrency");
		CurrentUser owner = ownerUser(s);
		int year = TODAY.getYear();
		CountDownLatch firstHasNumber = new CountDownLatch(1);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			// thread 1 takes a number and keeps its transaction open for a while (holding the row lock)
			Future<String> first = pool.submit(() -> inTransaction(owner, () -> {
				String number = numbering.nextNumber(DocumentType.SALES_INVOICE, null, TODAY);
				firstHasNumber.countDown();
				Thread.sleep(1500);
				return number;
			}));
			assertThat(firstHasNumber.await(30, TimeUnit.SECONDS)).isTrue();
			long start = System.nanoTime();
			// thread 2 must wait for thread 1's COMMIT, then read the incremented value
			Future<String> second = pool.submit(() -> inTransaction(owner,
					() -> numbering.nextNumber(DocumentType.SALES_INVOICE, null, TODAY)));
			assertThat(List.of(first.get(30, TimeUnit.SECONDS), second.get(30, TimeUnit.SECONDS)))
				.containsExactly("FA-" + year + "-00001", "FA-" + year + "-00002");
			assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).as("second one waited for the lock")
				.isGreaterThan(500);
		}
		finally {
			pool.shutdownNow();
		}
	}

	@Test
	void aNewYearCreatesItsSeriesOnDemandFromTheLastPrefix() {
		Shop s = shop("Num New Year");
		CurrentUser owner = ownerUser(s);
		// the CLI created FA-2026- (current year); a custom prefix for 2027 is derived from it
		db.sql("UPDATE document_sequence SET prefix = 'FAC/' || year || '/', padding = 4 WHERE company_id = ? AND doc_type = 'SALES_INVOICE'")
			.param(s.companyId()).update();
		int nextYear = AlgeriaYear.current() + 1;
		assertThat(next(owner, DocumentType.SALES_INVOICE, null, LocalDate.of(nextYear, 1, 2)))
			.isEqualTo("FAC/" + nextYear + "/0001");
		assertThat(next(owner, DocumentType.SALES_INVOICE, null, LocalDate.of(nextYear, 6, 30)))
			.isEqualTo("FAC/" + nextYear + "/0002");
		assertThat(db.sql("SELECT COUNT(*) FROM document_sequence WHERE company_id = ? AND doc_type = 'SALES_INVOICE'")
			.param(s.companyId()).query(Long.class).single()).isEqualTo(2);

		// a series that never existed (a company created without the CLI): default prefix
		db.sql("DELETE FROM document_sequence WHERE company_id = ? AND doc_type = 'PAYMENT_OUT'").param(s.companyId()).update();
		assertThat(next(owner, DocumentType.PAYMENT_OUT, null, LocalDate.of(2031, 3, 1))).isEqualTo("DC-2031-00001");
	}

	@Test
	void aDepotWithItsOwnSeriesUsesIt() {
		Shop s = shop("Num Depot");
		CurrentUser owner = ownerUser(s);
		int year = TODAY.getYear();
		long depot2 = db.sql("INSERT INTO depot (tenant_id, company_id, code, name) VALUES (?, ?, 'BLI', 'Blida') RETURNING id")
			.params(s.tenant().tenantId(), s.companyId()).query(Long.class).single();
		db.sql("""
				INSERT INTO document_sequence (tenant_id, company_id, depot_id, doc_type, year, prefix)
				VALUES (?, ?, ?, 'STOCK_TRANSFER', ?, ?)""")
			.params(s.tenant().tenantId(), s.companyId(), depot2, year, "TR-BLI-" + year + "-").update();

		assertThat(next(owner, DocumentType.STOCK_TRANSFER, depot2)).isEqualTo("TR-BLI-" + year + "-00001");
		assertThat(next(owner, DocumentType.STOCK_TRANSFER, s.depotId())).as("PRIN has no series: company one")
			.isEqualTo("TR-" + year + "-00001");
		assertThat(next(owner, DocumentType.STOCK_TRANSFER, depot2, LocalDate.of(year + 1, 1, 1)))
			.as("next year of the depot series").isEqualTo("TR-BLI-" + (year + 1) + "-00001");
	}

	private String next(CurrentUser user, DocumentType type, Long depotId) {
		return next(user, type, depotId, TODAY);
	}

	private String next(CurrentUser user, DocumentType type, Long depotId, LocalDate date) {
		return inTransaction(user, () -> numbering.nextNumber(type, depotId, date));
	}

	/** The CLI creates the series of the CURRENT year (Algiers): tests use that year. */
	private static final class AlgeriaYear {

		static int current() {
			return dz.erp.backend.shared.time.AlgeriaTime.today().getYear();
		}

	}

}
