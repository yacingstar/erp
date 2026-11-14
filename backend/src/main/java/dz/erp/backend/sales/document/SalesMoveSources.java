package dz.erp.backend.sales.document;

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
 * Stock card: sales line → its document ("SALES_DELIVERY", number). The stock module asks this bean through its
 * {@link StockMoveSourceResolver} interface: sales depends on stock, never the other way round.
 */
@Component
@Transactional(readOnly = true)
class SalesMoveSources implements StockMoveSourceResolver {

	private final JdbcClient jdbc;

	SalesMoveSources(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public MoveSource source() {
		return MoveSource.SALES_LINE;
	}

	@Override
	public Map<Long, SourceDocument> resolve(Collection<Long> lineIds) {
		Map<Long, SourceDocument> result = new HashMap<>();
		if (lineIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
				SELECT l.id AS line_id, d.id, d.doc_type, d.number FROM sales_document_line l
				  JOIN sales_document d ON d.company_id = l.company_id AND d.id = l.document_id
				 WHERE l.company_id = :company AND l.id IN (:lines)""")
			.param("company", CompanyScope.current().companyId())
			.param("lines", List.copyOf(lineIds))
			.query(rs -> {
				result.put(rs.getLong("line_id"), new SourceDocument("SALES_" + rs.getString("doc_type"),
						rs.getLong("id"), rs.getString("number")));
			});
		return result;
	}

}
