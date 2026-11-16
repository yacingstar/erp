package dz.erp.backend.purchases.document;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.totals.DocumentTotals;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The STORED TVA breakdown of validated purchase documents (purchase_document_tax, V21): one row per TVA rate, written once
 * at validation from the shared calculator's result ({@link DocumentTotals.Result#taxes()}), never changed. PDFs,
 * the purchase journal and the TVA summary (deductible TVA) read these rows instead of recomputing (report 23 remark 2).
 * Σ base = total HT and Σ TVA = total TVA of the document, by construction.
 */
@Component
@Transactional
public class PurchaseTaxes {

	/** One rate of one document. */
	public record Row(long documentId, BigDecimal ratePct, BigDecimal baseHt, BigDecimal tva) {
	}

	private final JdbcClient jdbc;

	PurchaseTaxes(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** At validation, in the validating transaction. */
	void store(PurchaseDocument doc, List<DocumentTotals.TaxLine> taxes) {
		CompanyScope scope = CompanyScope.current();
		Long userId = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		for (DocumentTotals.TaxLine t : taxes) {
			jdbc.sql("""
					INSERT INTO purchase_document_tax (tenant_id, company_id, document_id, tax_rate_pct, base_ht, tva,
					                                created_by, updated_by)
					VALUES (?, ?, ?, ?, ?, ?, ?, ?)""")
				.params(scope.tenantId().value(), scope.companyId(), doc.getId(), t.ratePct(), t.baseHt(), t.tva(),
						userId, userId)
				.update();
		}
	}

	/** The rows of one document, by rate ascending (empty for a draft). */
	@Transactional(readOnly = true)
	public List<Row> of(long documentId) {
		return of(List.of(documentId)).getOrDefault(documentId, List.of());
	}

	/** document id → its rows by rate ascending; documents without rows (drafts) are absent. */
	@Transactional(readOnly = true)
	public Map<Long, List<Row>> of(Collection<Long> documentIds) {
		Map<Long, List<Row>> out = new HashMap<>();
		if (documentIds.isEmpty()) {
			return out;
		}
		jdbc.sql("""
				SELECT document_id, tax_rate_pct, base_ht, tva FROM purchase_document_tax
				 WHERE company_id = :company AND document_id IN (:ids)
				 ORDER BY document_id, tax_rate_pct""")
			.param("company", CompanyScope.current().companyId())
			.param("ids", List.copyOf(documentIds))
			.query(rs -> {
				out.computeIfAbsent(rs.getLong("document_id"), k -> new ArrayList<>())
					.add(new Row(rs.getLong("document_id"), rs.getBigDecimal("tax_rate_pct"), rs.getBigDecimal("base_ht"),
							rs.getBigDecimal("tva")));
			});
		return out;
	}

}
