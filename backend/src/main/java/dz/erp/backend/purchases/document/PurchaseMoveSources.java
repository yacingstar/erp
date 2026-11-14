package dz.erp.backend.purchases.document;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.stock.MoveSource;
import dz.erp.backend.stock.StockMoveSourceResolver;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stock card: purchase line → its document ("PURCHASE_RECEIPT", number). The stock module asks this bean through
 * its {@link StockMoveSourceResolver} interface: purchases depends on stock, never the other way round.
 */
@Component
@Transactional(readOnly = true)
class PurchaseMoveSources implements StockMoveSourceResolver {

	private final JdbcClient jdbc;

	PurchaseMoveSources(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public MoveSource source() {
		return MoveSource.PURCHASE_LINE;
	}

	@Override
	public Map<Long, SourceDocument> resolve(Collection<Long> lineIds) {
		Map<Long, SourceDocument> result = new HashMap<>();
		if (lineIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
				SELECT l.id AS line_id, d.id, d.doc_type, d.number FROM purchase_document_line l
				  JOIN purchase_document d ON d.company_id = l.company_id AND d.id = l.document_id
				 WHERE l.company_id = :company AND l.id IN (:lines)""")
			.param("company", CompanyScope.current().companyId())
			.param("lines", List.copyOf(lineIds))
			.query(rs -> {
				result.put(rs.getLong("line_id"), new SourceDocument("PURCHASE_" + rs.getString("doc_type"),
						rs.getLong("id"), rs.getString("number")));
			});
		return result;
	}

}
