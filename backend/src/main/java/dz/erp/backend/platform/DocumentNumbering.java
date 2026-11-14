package dz.erp.backend.platform;

import java.time.LocalDate;
import java.util.Optional;

import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gapless legal numbering (BLUEPRINT Group 1), from the document_sequence table. Public API of the platform module.
 * <p>
 * {@link #nextNumber} MUST run inside the transaction that validates the document ({@code MANDATORY}: it fails
 * without one). It locks the series row ({@code SELECT ... FOR UPDATE}) and increments it in that transaction:
 * <ul>
 *   <li>if the validation rolls back, the increment rolls back too: the number is not burnt (gapless);</li>
 *   <li>a second validation of the same series waits on the row lock until the first one commits or rolls back,
 *       then reads the new value: two documents can never get the same number.</li>
 * </ul>
 * Which series: per depot if the depot has a series for this document type (a document_sequence row with that
 * depot_id, any year), otherwise the company-wide series (depot_id NULL). The company comes from the logged-in
 * user ({@link CompanyScope}), never from the caller.
 * <p>
 * New year: the row of the document's year is created on demand. Its prefix comes from the latest earlier row of
 * the same series with the year replaced ({@code FA-2026-} → {@code FA-2027-}, {@code BLI/FA-2026-} →
 * {@code BLI/FA-2027-}), or the default {@code FA-2027-} when the series has no row at all; numbering restarts at 1.
 * Two transactions creating the same row at the same moment: {@code INSERT ... ON CONFLICT DO NOTHING} lets only one
 * insert it, the other one then waits on its lock like for any other number.
 */
@Service
public class DocumentNumbering {

	private static final int DEFAULT_PADDING = 5;

	private final JdbcClient jdbc;

	DocumentNumbering(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private record Series(long id, String prefix, long nextNumber, int padding) {
	}

	private record Template(String prefix, int year, int padding) {
	}

	/**
	 * The next legal number of the series, e.g. {@code BR-2026-00042}.
	 *
	 * @param depotId the document's depot (decides a per-depot series if one exists), or null
	 * @param date    the document date: its year picks the yearly series
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public String nextNumber(DocumentType type, Long depotId, LocalDate date) {
		CompanyScope scope = CompanyScope.current();
		long companyId = scope.companyId();
		int year = date.getYear();
		Long seriesDepot = depotId != null && hasDepotSeries(companyId, depotId, type) ? depotId : null;

		Series series = lock(companyId, seriesDepot, type, year).orElseGet(() -> {
			create(scope, seriesDepot, type, year);
			return lock(companyId, seriesDepot, type, year)
				.orElseThrow(() -> new IllegalStateException("document_sequence row missing after insert"));
		});
		jdbc.sql("UPDATE document_sequence SET next_number = next_number + 1 WHERE id = ?")
			.param(series.id())
			.update();
		return format(series.prefix(), series.nextNumber(), series.padding());
	}

	static String format(String prefix, long number, int padding) {
		String digits = padding < 1 ? Long.toString(number) : String.format("%0" + padding + "d", number);
		return prefix + digits;
	}

	/** "BLI/FA-2026-" with year 2026 → 2027: "BLI/FA-2027-". A prefix without its year gets the new year appended. */
	static String prefixForYear(String previousPrefix, int previousYear, int year) {
		String old = Integer.toString(previousYear);
		int at = previousPrefix.lastIndexOf(old);
		if (at < 0) {
			return previousPrefix + year + "-";
		}
		return previousPrefix.substring(0, at) + year + previousPrefix.substring(at + old.length());
	}

	private boolean hasDepotSeries(long companyId, long depotId, DocumentType type) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM document_sequence
				                WHERE company_id = ? AND depot_id = ? AND doc_type = ?)""")
			.params(companyId, depotId, type.name())
			.query(Boolean.class)
			.single();
	}

	private Optional<Series> lock(long companyId, Long depotId, DocumentType type, int year) {
		return jdbc.sql("""
				SELECT id, prefix, next_number, padding FROM document_sequence
				 WHERE company_id = ? AND depot_id IS NOT DISTINCT FROM ? AND doc_type = ? AND year = ?
				   FOR UPDATE""")
			.params(companyId, depotId, type.name(), year)
			.query((rs, i) -> new Series(rs.getLong("id"), rs.getString("prefix"), rs.getLong("next_number"),
					rs.getInt("padding")))
			.optional();
	}

	private void create(CompanyScope scope, Long depotId, DocumentType type, int year) {
		Optional<Template> previous = jdbc.sql("""
				SELECT prefix, year, padding FROM document_sequence
				 WHERE company_id = ? AND depot_id IS NOT DISTINCT FROM ? AND doc_type = ? AND year < ?
				 ORDER BY year DESC LIMIT 1""")
			.params(scope.companyId(), depotId, type.name(), year)
			.query((rs, i) -> new Template(rs.getString("prefix"), rs.getInt("year"), rs.getInt("padding")))
			.optional();
		String prefix = previous.map(p -> prefixForYear(p.prefix(), p.year(), year)).orElse(type.defaultPrefix(year));
		int padding = previous.map(Template::padding).orElse(DEFAULT_PADDING);
		jdbc.sql("""
				INSERT INTO document_sequence (tenant_id, company_id, depot_id, doc_type, year, prefix, next_number, padding)
				VALUES (?, ?, ?, ?, ?, ?, 1, ?)
				ON CONFLICT DO NOTHING""")
			.params(scope.tenantId().value(), scope.companyId(), depotId, type.name(), year, prefix, padding)
			.update();
	}

}
