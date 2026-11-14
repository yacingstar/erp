package dz.erp.backend.stock.query;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.masterdata.ProductCatalog.StockKey;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.CompanyDirectory.DepotInfo;
import dz.erp.backend.shared.persistence.SqlArrays;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.AlgeriaTime;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;
import dz.erp.backend.stock.MoveSource;
import dz.erp.backend.stock.StockLots;
import dz.erp.backend.stock.StockLots.LotInfo;
import dz.erp.backend.stock.StockMoveSourceResolver;
import dz.erp.backend.stock.StockMoveSourceResolver.SourceDocument;
import dz.erp.backend.stock.common.StockAccess;
import dz.erp.backend.stock.query.StockQueryDto.CardMove;
import dz.erp.backend.stock.query.StockQueryDto.DepotQuantity;
import dz.erp.backend.stock.query.StockQueryDto.Fefo;
import dz.erp.backend.stock.query.StockQueryDto.FefoLot;
import dz.erp.backend.stock.query.StockQueryDto.LevelItem;
import dz.erp.backend.stock.query.StockQueryDto.LotQuantity;
import dz.erp.backend.stock.query.StockQueryDto.Source;
import dz.erp.backend.stock.query.StockQueryDto.StockCard;
import dz.erp.backend.stock.query.StockQueryDto.Valuation;
import dz.erp.backend.stock.query.StockQueryDto.ValuationItem;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only stock views (JdbcClient, reports). Product names, codes, minimum stock and CMUP come from the master-data
 * module's public API ({@link ProductCatalog}), depots from the platform's ({@link CompanyDirectory}): this module
 * only reads its own tables (stock_level, stock_move, stock_lot).
 */
@Service
@Transactional(readOnly = true)
public class StockQueries {

	public record LevelFilter(Long depotId, Long familyId, boolean belowMin, String q) {
	}

	private final JdbcClient jdbc;

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final StockLots lots;

	private final Map<MoveSource, StockMoveSourceResolver> resolvers;

	StockQueries(JdbcClient jdbc, ProductCatalog catalog, CompanyDirectory companies, StockLots lots,
			List<StockMoveSourceResolver> resolvers) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.companies = companies;
		this.lots = lots;
		this.resolvers = resolvers.stream()
			.collect(Collectors.toMap(StockMoveSourceResolver::source, r -> r));
	}

	// ---------- levels ----------

	/**
	 * Stock per depot + product (sum of its lots), with the lots. Listed: the depot + product pairs that have had at
	 * least one move. {@code belowMin}: those whose depot quantity &lt; product.min_stock, PLUS the active products
	 * with a minimum stock (&gt; 0) that have no stock row at all in a depot (shown with quantity 0): in the filtered
	 * depot, or in every active depot of the company when no depot is filtered. Sorted by product code, then depot.
	 * <p>
	 * The product filter (q, family) and the order come from master data: the matching product ids, codes order and
	 * minimum stocks are passed as arrays and joined with {@code unnest(...) WITH ORDINALITY}.
	 */
	public PageResponse<LevelItem> levels(LevelFilter filter, int page, int size) {
		long companyId = CompanyScope.current().companyId();
		if (filter.depotId() != null) {
			requireDepot(filter.depotId(), "depotId");
		}
		List<StockKey> keys = catalog.stockKeys(filter.q(), filter.familyId());
		if (keys.isEmpty()) {
			return new PageResponse<>(List.of(), page, size, 0, 0);
		}
		// lv = the existing levels (depot + product); with belowMin, the missing pairs are added as quantity 0
		String missingPairs = """
				 UNION ALL
				SELECT d.depot_id, p.product_id, 0::numeric(18,3), p.min_stock, p.ord
				  FROM p CROSS JOIN unnest(:missingDepots) AS d(depot_id)
				 WHERE p.active AND p.min_stock > 0
				   AND NOT EXISTS (SELECT 1 FROM lv WHERE lv.depot_id = d.depot_id AND lv.product_id = p.product_id)""";
		String grouped = """
				WITH p AS (SELECT * FROM unnest(:ids, :mins, :actives) WITH ORDINALITY
				                    AS p(product_id, min_stock, active, ord)),
				     lv AS (SELECT sl.depot_id, sl.product_id, SUM(sl.quantity) AS quantity, p.min_stock, p.ord
				              FROM stock_level sl
				              JOIN p ON p.product_id = sl.product_id
				             WHERE sl.company_id = :company %s
				             GROUP BY sl.depot_id, sl.product_id, p.min_stock, p.ord),
				     r AS (SELECT depot_id, product_id, quantity, min_stock, ord FROM lv %s %s)
				""".formatted(filter.depotId() == null ? "" : "AND sl.depot_id = :depot",
				filter.belowMin() ? "WHERE lv.quantity < lv.min_stock" : "", filter.belowMin() ? missingPairs : "");
		Map<String, Object> params = new HashMap<>();
		params.put("ids", SqlArrays.bigint(keys.stream().map(StockKey::id).toList()));
		params.put("mins", SqlArrays.numeric(keys.stream().map(StockKey::minStock).toList()));
		params.put("actives", SqlArrays.bool(keys.stream().map(StockKey::active).toList()));
		params.put("company", companyId);
		if (filter.belowMin()) {
			params.put("missingDepots", SqlArrays.bigint(filter.depotId() != null ? List.of(filter.depotId())
					: companies.allDepots().stream().filter(DepotInfo::active).map(DepotInfo::id).toList()));
		}
		if (filter.depotId() != null) {
			params.put("depot", filter.depotId());
		}
		long total = jdbc.sql(grouped + "SELECT COUNT(*) FROM r").params(params).query(Long.class).single();

		params.put("limit", size);
		params.put("offset", (long) page * size);
		record Row(long depotId, long productId, BigDecimal quantity, BigDecimal minStock) {
		}
		List<Row> rows = jdbc.sql(grouped + """
				SELECT depot_id, product_id, quantity, min_stock FROM r ORDER BY ord, depot_id LIMIT :limit OFFSET :offset""")
			.params(params)
			.query((rs, i) -> new Row(rs.getLong("depot_id"), rs.getLong("product_id"), rs.getBigDecimal("quantity"),
					rs.getBigDecimal("min_stock")))
			.list();

		Map<Long, ProductInfo> products = catalog.products(rows.stream().map(Row::productId).toList());
		Map<Long, DepotInfo> depots = companies.depots(rows.stream().map(Row::depotId).distinct().toList());
		Map<String, List<LotQuantity>> lotsByPair = lotQuantities(rows.stream().map(Row::depotId).toList(),
				rows.stream().map(Row::productId).toList());
		List<LevelItem> items = rows.stream().map(r -> {
			ProductInfo p = products.get(r.productId());
			return new LevelItem(r.depotId(), depots.get(r.depotId()).code(), r.productId(), p.code(), p.nameFr(),
					p.nameAr(), p.baseUnitCode(), r.quantity(), r.minStock(), r.quantity().compareTo(r.minStock()) < 0,
					lotsByPair.getOrDefault(r.depotId() + ":" + r.productId(), List.of()));
		}).toList();
		return new PageResponse<>(items, page, size, total, (int) ((total + size - 1) / size));
	}

	/** Non-zero lot quantities of these depots x products, earliest expiry first; key "depot:product". */
	private Map<String, List<LotQuantity>> lotQuantities(Collection<Long> depotIds, Collection<Long> productIds) {
		Map<String, List<LotQuantity>> result = new HashMap<>();
		if (productIds.isEmpty()) {
			return result;
		}
		jdbc.sql("""
				SELECT sl.depot_id, sl.product_id, sl.lot_id, sl.quantity, l.lot_number, l.expiry_date
				  FROM stock_level sl
				  JOIN stock_lot l ON l.company_id = sl.company_id AND l.id = sl.lot_id
				 WHERE sl.company_id = :company AND sl.depot_id IN (:depots) AND sl.product_id IN (:products)
				   AND sl.quantity <> 0
				 ORDER BY l.expiry_date NULLS LAST, l.lot_number, l.id""")
			.param("company", CompanyScope.current().companyId())
			.param("depots", depotIds.stream().distinct().toList())
			.param("products", productIds.stream().distinct().toList())
			.query(rs -> {
				String key = rs.getLong("depot_id") + ":" + rs.getLong("product_id");
				result.computeIfAbsent(key, k -> new ArrayList<>())
					.add(new LotQuantity(rs.getLong("lot_id"), rs.getString("lot_number"),
							rs.getObject("expiry_date", LocalDate.class), rs.getBigDecimal("quantity")));
			});
		return result;
	}

	// ---------- stock card ----------

	/**
	 * Moves of one product, oldest first, with the running balance of each move's depot. The balance counts every
	 * move before {@code from} too, so it is the real quantity of the depot after the move. Order = insertion order
	 * (move id).
	 */
	public StockCard card(long productId, Long depotId, LocalDate from, LocalDate to, int page, int size) {
		ProductInfo product = catalog.product(productId).orElseThrow(Errors::notFound);
		if (depotId != null) {
			requireDepot(depotId, "depotId");
		}
		if (from != null && to != null && from.isAfter(to)) {
			throw Errors.validation("from", "doit être avant to");
		}
		Map<String, Object> params = new HashMap<>();
		params.put("company", CompanyScope.current().companyId());
		params.put("product", productId);
		StringBuilder where = new StringBuilder("m.company_id = :company AND m.product_id = :product");
		if (depotId != null) {
			where.append(" AND m.depot_id = :depot");
			params.put("depot", depotId);
		}
		if (to != null) {
			where.append(" AND m.move_date < :toExclusive");
			params.put("toExclusive", startOfDay(to.plusDays(1)));
		}
		String fromFilter = "";
		if (from != null) {
			fromFilter = "WHERE x.move_date >= :from";
			params.put("from", startOfDay(from));
		}

		long total = jdbc.sql("SELECT COUNT(*) FROM stock_move m WHERE " + where
				+ (from == null ? "" : " AND m.move_date >= :from"))
			.params(params).query(Long.class).single();
		params.put("limit", size);
		params.put("offset", (long) page * size);
		record Row(long id, Instant moveDate, long depotId, Long lotId, String moveType, BigDecimal quantity,
				BigDecimal unitCost, BigDecimal balance, Long reversalOf, MoveSource source, long lineId) {
		}
		List<Row> rows = jdbc.sql("""
				SELECT * FROM (
				  SELECT m.id, m.move_date, m.depot_id, m.lot_id, m.move_type, m.quantity, m.unit_cost,
				         m.reversal_of_move_id, m.sales_line_id, m.purchase_line_id, m.transfer_line_id,
				         m.inventory_line_id,
				         SUM(m.quantity) OVER (PARTITION BY m.depot_id ORDER BY m.id) AS balance
				    FROM stock_move m
				   WHERE %s) x
				%s
				ORDER BY x.id LIMIT :limit OFFSET :offset""".formatted(where, fromFilter))
			.params(params)
			.query((rs, i) -> {
				MoveSource source;
				long lineId;
				if (rs.getObject("purchase_line_id") != null) {
					source = MoveSource.PURCHASE_LINE;
					lineId = rs.getLong("purchase_line_id");
				}
				else if (rs.getObject("sales_line_id") != null) {
					source = MoveSource.SALES_LINE;
					lineId = rs.getLong("sales_line_id");
				}
				else if (rs.getObject("transfer_line_id") != null) {
					source = MoveSource.TRANSFER_LINE;
					lineId = rs.getLong("transfer_line_id");
				}
				else {
					source = MoveSource.INVENTORY_LINE;
					lineId = rs.getLong("inventory_line_id");
				}
				return new Row(rs.getLong("id"), rs.getObject("move_date", OffsetDateTime.class).toInstant(),
						rs.getLong("depot_id"), rs.getObject("lot_id", Long.class), rs.getString("move_type"),
						rs.getBigDecimal("quantity"), rs.getBigDecimal("unit_cost"), rs.getBigDecimal("balance"),
						rs.getObject("reversal_of_move_id", Long.class), source, lineId);
			})
			.list();

		// names: depots, lots, source documents
		Map<Long, DepotInfo> depots = companies.allDepots().stream()
			.collect(Collectors.toMap(DepotInfo::id, d -> d));
		Map<Long, LotInfo> lotInfos = lots.lots(rows.stream().map(Row::lotId).toList());
		Map<MoveSource, Map<Long, SourceDocument>> documents = new HashMap<>();
		rows.stream().collect(Collectors.groupingBy(Row::source, Collectors.mapping(Row::lineId, Collectors.toSet())))
			.forEach((source, lineIds) -> {
				StockMoveSourceResolver resolver = resolvers.get(source);
				documents.put(source, resolver == null ? Map.of() : resolver.resolve(lineIds));
			});
		boolean showCost = StockAccess.canSeeCost();
		List<CardMove> moves = rows.stream().map(r -> {
			LotInfo lot = r.lotId() == null ? null : lotInfos.get(r.lotId());
			SourceDocument doc = documents.getOrDefault(r.source(), Map.of()).get(r.lineId());
			Source source = new Source(r.source().name(), r.lineId(), doc == null ? null : doc.type(),
					doc == null ? null : doc.id(), doc == null ? null : doc.number());
			return new CardMove(r.id(), r.moveDate(), r.depotId(), depots.get(r.depotId()).code(), r.moveType(),
					r.quantity(), r.balance(), r.lotId(), lot == null ? null : lot.lotNumber(),
					lot == null ? null : lot.expiryDate(), showCost ? r.unitCost() : null, source, r.reversalOf());
		}).toList();

		List<DepotQuantity> opening = from == null ? List.of()
				: balances(productId, depotId, "m.move_date < :before", startOfDay(from), depots);
		List<DepotQuantity> closing = to == null ? balances(productId, depotId, null, null, depots)
				: balances(productId, depotId, "m.move_date < :before", startOfDay(to.plusDays(1)), depots);
		return new StockCard(productId, product.code(), product.nameFr(), product.baseUnitCode(), from, to, opening,
				closing, new PageResponse<>(moves, page, size, total, (int) ((total + size - 1) / size)));
	}

	private List<DepotQuantity> balances(long productId, Long depotId, String condition, OffsetDateTime before,
			Map<Long, DepotInfo> depots) {
		Map<String, Object> params = new HashMap<>();
		params.put("company", CompanyScope.current().companyId());
		params.put("product", productId);
		StringBuilder sql = new StringBuilder("""
				SELECT m.depot_id, SUM(m.quantity) AS quantity FROM stock_move m
				 WHERE m.company_id = :company AND m.product_id = :product""");
		if (depotId != null) {
			sql.append(" AND m.depot_id = :depot");
			params.put("depot", depotId);
		}
		if (condition != null) {
			sql.append(" AND ").append(condition);
			params.put("before", before);
		}
		sql.append(" GROUP BY m.depot_id ORDER BY m.depot_id");
		return jdbc.sql(sql.toString()).params(params)
			.query((rs, i) -> new DepotQuantity(rs.getLong("depot_id"), depots.get(rs.getLong("depot_id")).code(),
					rs.getBigDecimal("quantity")))
			.list();
	}

	// ---------- valuation ----------

	/**
	 * Stock value per product: quantity (all depots, or one) x CMUP, rounded to 2 decimals. Products whose quantity
	 * is 0 are left out. Sorted by product code. {@code totalValue} = the sum of ALL products' values.
	 */
	public Valuation valuation(Long depotId, int page, int size) {
		if (depotId != null) {
			requireDepot(depotId, "depotId");
		}
		Map<String, Object> params = new HashMap<>();
		params.put("company", CompanyScope.current().companyId());
		String depotFilter = "";
		if (depotId != null) {
			depotFilter = " AND depot_id = :depot";
			params.put("depot", depotId);
		}
		Map<Long, BigDecimal> quantities = new LinkedHashMap<>();
		jdbc.sql("SELECT product_id, SUM(quantity) AS quantity FROM stock_level WHERE company_id = :company"
				+ depotFilter + " GROUP BY product_id HAVING SUM(quantity) <> 0")
			.params(params)
			.query(rs -> {
				quantities.put(rs.getLong("product_id"), rs.getBigDecimal("quantity"));
			});
		Map<Long, ProductInfo> products = catalog.products(quantities.keySet());
		List<ValuationItem> all = quantities.entrySet().stream().map(e -> {
			ProductInfo p = products.get(e.getKey());
			BigDecimal value = e.getValue().multiply(p.costPrice()).setScale(2, RoundingMode.HALF_UP);
			return new ValuationItem(p.id(), p.code(), p.nameFr(), p.baseUnitCode(), e.getValue(), p.costPrice(),
					value);
		}).sorted(Comparator.comparing(ValuationItem::productCode).thenComparing(ValuationItem::productId)).toList();
		BigDecimal totalValue = all.stream().map(ValuationItem::value).reduce(BigDecimal.ZERO, BigDecimal::add)
			.setScale(2, RoundingMode.UNNECESSARY);
		int fromIndex = (int) Math.min((long) page * size, all.size());
		int toIndex = Math.min(fromIndex + size, all.size());
		return new Valuation(all.subList(fromIndex, toIndex), page, size, all.size(),
				(all.size() + size - 1) / size, totalValue);
	}

	// ---------- FEFO ----------

	/**
	 * First Expired, First Out: which lots to take {@code quantity} from, earliest expiry first (lots without expiry
	 * last), split over several lots if needed. Lots already expired (expiry before today, Algiers) are never
	 * suggested; their stock is reported in {@code expiredQuantity}.
	 */
	public Fefo fefo(long productId, long depotId, BigDecimal quantity) {
		ProductInfo product = catalog.product(productId).orElseThrow(() -> Errors.invalidReference("productId", productId));
		requireDepot(depotId, "depotId");
		if (!product.needsLot()) {
			throw Errors.badRequest("LOT_NOT_TRACKED", "Ce produit n'est pas suivi par lot.",
					Map.of("field", "productId", "productId", productId, "productCode", product.code()));
		}
		record LotStock(long lotId, String lotNumber, LocalDate expiry, BigDecimal quantity) {
		}
		List<LotStock> available = jdbc.sql("""
				SELECT sl.lot_id, l.lot_number, l.expiry_date, sl.quantity
				  FROM stock_level sl
				  JOIN stock_lot l ON l.company_id = sl.company_id AND l.id = sl.lot_id
				 WHERE sl.company_id = ? AND sl.depot_id = ? AND sl.product_id = ? AND sl.quantity > 0
				 ORDER BY l.expiry_date NULLS LAST, l.lot_number, l.id""")
			.params(CompanyScope.current().companyId(), depotId, productId)
			.query((rs, i) -> new LotStock(rs.getLong("lot_id"), rs.getString("lot_number"),
					rs.getObject("expiry_date", LocalDate.class), rs.getBigDecimal("quantity")))
			.list();
		LocalDate today = AlgeriaTime.today();
		BigDecimal remaining = quantity;
		BigDecimal expired = BigDecimal.ZERO;
		List<FefoLot> suggestions = new ArrayList<>();
		for (LotStock lot : available) {
			if (lot.expiry() != null && lot.expiry().isBefore(today)) {
				expired = expired.add(lot.quantity());
				continue;
			}
			if (remaining.signum() <= 0) {
				continue;
			}
			BigDecimal take = lot.quantity().min(remaining);
			suggestions.add(new FefoLot(lot.lotId(), lot.lotNumber(), lot.expiry(), lot.quantity(), take));
			remaining = remaining.subtract(take);
		}
		BigDecimal covered = quantity.subtract(remaining);
		return new Fefo(productId, depotId, quantity, suggestions, covered, remaining, expired);
	}

	// ---------- helpers ----------

	private void requireDepot(long depotId, String field) {
		if (companies.depots(Set.of(depotId)).isEmpty()) {
			throw Errors.invalidReference(field, depotId);
		}
	}

	private static OffsetDateTime startOfDay(LocalDate date) {
		return date.atStartOfDay(AlgeriaTime.ZONE).toOffsetDateTime();
	}

}
