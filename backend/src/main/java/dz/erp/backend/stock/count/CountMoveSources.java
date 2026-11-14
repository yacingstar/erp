package dz.erp.backend.stock.count;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import dz.erp.backend.platform.DocumentType;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.stock.MoveSource;
import dz.erp.backend.stock.StockMoveSourceResolver;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Stock card: inventory line → its count (number). */
@Component
@Transactional(readOnly = true)
class CountMoveSources implements StockMoveSourceResolver {

	private final JdbcClient jdbc;

	CountMoveSources(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public MoveSource source() {
		return MoveSource.INVENTORY_LINE;
	}

	@Override
	public Map<Long, SourceDocument> resolve(Collection<Long> lineIds) {
		Map<Long, SourceDocument> result = new HashMap<>();
		if (lineIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
				SELECT l.id AS line_id, c.id, c.number FROM inventory_count_line l
				  JOIN inventory_count c ON c.company_id = l.company_id AND c.id = l.count_id
				 WHERE l.company_id = :company AND l.id IN (:lines)""")
			.param("company", CompanyScope.current().companyId())
			.param("lines", List.copyOf(lineIds))
			.query(rs -> {
				result.put(rs.getLong("line_id"),
						new SourceDocument(DocumentType.INVENTORY_COUNT.name(), rs.getLong("id"), rs.getString("number")));
			});
		return result;
	}

}
