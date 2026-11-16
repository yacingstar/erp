package dz.erp.backend.stock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.shared.persistence.SqlArrays;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.Period;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.ReportPage;
import dz.erp.backend.shared.web.ReportPage.Paging;
import dz.erp.backend.stock.query.StockQueries;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only stock figures for the dashboard and the stock movements report (public API of the stock module).
 * <p>
 * Like every stock VIEW (BLUEPRINT Group 5 "Depot access": levels, stock card, valuation), it shows every depot of
 * the company on purpose; a depot filter must be a depot of the company. Quantities are in the product base unit,
 * signed in the ledger (+ in, - out); the value of a move = quantity x its unit cost (the CMUP carried by the move).
 */
@Service
@Transactional(readOnly = true)
public class StockReports {

	public enum Dimension {
		PRODUCT, DEPOT, TYPE, DAY, MONTH
	}

	/**
	 * @param depotId  one depot, or null
	 * @param moveType one {@link MoveType} name, or null
	 * @param familyId products of this family (and its sub-families), or null
	 */
	public record Filter(Period period, Long depotId, String moveType, Long familyId) {
	}

	/**
	 * One row of the movements report: quantities in / out (both positive) and the net, the same for the values.
	 * Values are null when the caller asked without them (no masterdata.cost.view). {@code unit}: only by product.
	 */
	public record MoveRow(String key, String code, String label, String labelAr, String unit, long moves,
			BigDecimal qtyIn, BigDecimal qtyOut, BigDecimal qtyNet, BigDecimal valueIn, BigDecimal valueOut,
			BigDecimal valueNet) {
	}

	/** Lots with stock (any depot) whose expiry date is in a period: how many, and the earliest date. */
	public record ExpiringLots(long lots, LocalDate firstExpiry) {
	}

	private static final String MOVES = """
			WITH x AS (SELECT m.depot_id, m.product_id, m.move_type, m.quantity, m.quantity * m.unit_cost AS value,
			                  (m.move_date AT TIME ZONE 'Africa/Algiers')::date AS day
			             FROM stock_move m
			            WHERE m.company_id = :company AND m.move_date >= :start AND m.move_date < :end %s)
			""";

	private final JdbcClient jdbc;

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final StockQueries queries;

	StockReports(JdbcClient jdbc, ProductCatalog catalog, CompanyDirectory companies, StockQueries queries) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.companies = companies;
		this.queries = queries;
	}

	// ---------- movements report ----------

	/** One page of the movements report (dates in order, the rest by code / name); totals of every page. */
	public ReportPage<MoveRow> moves(Filter filter, Dimension dimension, boolean withValues, Paging paging) {
		Map<String, Object> params = new HashMap<>();
		String sql = MOVES.formatted(conditions(filter, params));
		MoveRow totals = jdbc.sql(sql + "SELECT 'total' AS k, " + AGGREGATES + " FROM x").params(params)
			.query((rs, i) -> moveRow(rs, null, null, null, null, withValues))
			.single();
		long count = jdbc.sql(sql + "SELECT COUNT(DISTINCT " + key(dimension) + ") FROM x").params(params)
			.query(Long.class).single();
		params.put("limit", paging.size());
		params.put("offset", paging.offset());
		return ReportPage.of(rows(sql, params, dimension, withValues, " LIMIT :limit OFFSET :offset"), paging, count,
				totals);
	}

	public List<MoveRow> allMoves(Filter filter, Dimension dimension, boolean withValues) {
		Map<String, Object> params = new HashMap<>();
		return rows(MOVES.formatted(conditions(filter, params)), params, dimension, withValues, "");
	}

	public MoveRow moveTotals(Filter filter, boolean withValues) {
		Map<String, Object> params = new HashMap<>();
		return jdbc.sql(MOVES.formatted(conditions(filter, params)) + "SELECT 'total' AS k, " + AGGREGATES + " FROM x")
			.params(params)
			.query((rs, i) -> moveRow(rs, null, null, null, null, withValues))
			.single();
	}

	private static final String AGGREGATES = """
			COUNT(*) AS moves,
			COALESCE(SUM(quantity) FILTER (WHERE quantity > 0), 0) AS qty_in,
			COALESCE(-SUM(quantity) FILTER (WHERE quantity < 0), 0) AS qty_out,
			COALESCE(SUM(quantity), 0) AS qty_net,
			COALESCE(ROUND(SUM(value) FILTER (WHERE quantity > 0), 2), 0) AS value_in,
			COALESCE(ROUND(-SUM(value) FILTER (WHERE quantity < 0), 2), 0) AS value_out""";

	private List<MoveRow> rows(String sql, Map<String, Object> params, Dimension dimension, boolean withValues,
			String limit) {
		String order = switch (dimension) {
			case DAY, MONTH, TYPE -> "k";
			case PRODUCT, DEPOT -> "COUNT(*) DESC, k";
		};
		Map<String, MoveRow> raw = new java.util.LinkedHashMap<>();
		jdbc.sql(sql + "SELECT " + key(dimension) + " AS k, " + AGGREGATES + " FROM x GROUP BY 1 ORDER BY " + order + limit)
			.params(params)
			.query(rs -> {
				raw.put(rs.getString("k"), moveRow(rs, rs.getString("k"), null, null, null, withValues));
			});
		if (raw.isEmpty()) {
			return List.of();
		}
		List<Long> ids = dimension == Dimension.PRODUCT || dimension == Dimension.DEPOT
				? raw.keySet().stream().map(Long::valueOf).toList() : List.of();
		return switch (dimension) {
			case PRODUCT -> {
				var products = catalog.products(ids);
				yield raw.values().stream().map(r -> {
					var p = products.get(Long.valueOf(r.key()));
					return relabel(r, p.code(), p.nameFr(), p.nameAr(), p.baseUnitCode());
				}).toList();
			}
			case DEPOT -> {
				var depots = companies.depots(ids);
				yield raw.values().stream().map(r -> {
					var d = depots.get(Long.valueOf(r.key()));
					return relabel(r, d.code(), d.name(), null, null);
				}).toList();
			}
			case TYPE, DAY, MONTH -> raw.values().stream().map(r -> relabel(r, null, r.key(), null, null)).toList();
		};
	}

	private static String key(Dimension dimension) {
		return switch (dimension) {
			case PRODUCT -> "product_id::text";
			case DEPOT -> "depot_id::text";
			case TYPE -> "move_type";
			case DAY -> "to_char(day, 'YYYY-MM-DD')";
			case MONTH -> "to_char(day, 'YYYY-MM')";
		};
	}

	private String conditions(Filter filter, Map<String, Object> params) {
		params.put("company", CompanyScope.current().companyId());
		params.put("start", filter.period().startInstant());
		params.put("end", filter.period().endInstant());
		StringBuilder sql = new StringBuilder();
		if (filter.depotId() != null) {
			if (companies.depots(Set.of(filter.depotId())).isEmpty()) {
				throw Errors.invalidReference("depotId", filter.depotId());
			}
			sql.append(" AND m.depot_id = :depot");
			params.put("depot", filter.depotId());
		}
		if (filter.moveType() != null) {
			if (Arrays.stream(MoveType.values()).noneMatch(t -> t.name().equals(filter.moveType()))) {
				throw Errors.validation("moveType", "valeurs possibles : " + Arrays.toString(MoveType.values()));
			}
			sql.append(" AND m.move_type = :moveType");
			params.put("moveType", filter.moveType());
		}
		if (filter.familyId() != null) {
			sql.append(" AND m.product_id = ANY(:products)");
			params.put("products", SqlArrays.bigint(catalog.productIdsOfFamily(filter.familyId())));
		}
		return sql.toString();
	}

	private static MoveRow moveRow(java.sql.ResultSet rs, String key, String code, String label, String unit,
			boolean withValues) throws java.sql.SQLException {
		BigDecimal valueIn = withValues ? rs.getBigDecimal("value_in") : null;
		BigDecimal valueOut = withValues ? rs.getBigDecimal("value_out") : null;
		return new MoveRow(key, code, label, null, unit, rs.getLong("moves"), rs.getBigDecimal("qty_in"),
				rs.getBigDecimal("qty_out"), rs.getBigDecimal("qty_net"), valueIn, valueOut,
				withValues ? valueIn.subtract(valueOut) : null);
	}

	private static MoveRow relabel(MoveRow r, String code, String label, String labelAr, String unit) {
		return new MoveRow(r.key(), code, label, labelAr, unit, r.moves(), r.qtyIn(), r.qtyOut(), r.qtyNet(),
				r.valueIn(), r.valueOut(), r.valueNet());
	}

	// ---------- dashboard ----------

	/**
	 * How many depot + product pairs are below the product's minimum stock: exactly the number of rows of the stock
	 * levels screen filtered "sous le minimum" (same query), so the tile and the screen always agree.
	 */
	public long belowMinimumCount() {
		return queries.levels(new StockQueries.LevelFilter(null, null, true, null), 0, 1).totalItems();
	}

	/** Lots with a positive quantity in some depot of the company and an expiry date in {@code period}. */
	public ExpiringLots expiringLots(Period period) {
		return jdbc.sql("""
				SELECT COUNT(*) AS lots, MIN(l.expiry_date) AS first_expiry
				  FROM stock_lot l
				 WHERE l.company_id = :company AND l.expiry_date BETWEEN :from AND :to
				   AND EXISTS (SELECT 1 FROM stock_level s
				                WHERE s.company_id = l.company_id AND s.product_id = l.product_id AND s.lot_id = l.id
				                  AND s.quantity > 0)""")
			.param("company", CompanyScope.current().companyId())
			.param("from", period.from())
			.param("to", period.to())
			.query((rs, i) -> new ExpiringLots(rs.getLong("lots"), rs.getObject("first_expiry", LocalDate.class)))
			.single();
	}

}
