package dz.erp.backend.sales;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;

import dz.erp.backend.masterdata.CustomerDirectory;
import dz.erp.backend.masterdata.CustomerDirectory.CustomerInfo;
import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.UserDirectory;
import dz.erp.backend.shared.persistence.SqlArrays;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.DepotScope;
import dz.erp.backend.shared.time.Period;
import dz.erp.backend.shared.totals.Allocation;
import dz.erp.backend.shared.web.ReportPage;
import dz.erp.backend.shared.web.ReportPage.Paging;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read-only sales figures for the dashboard, the reports and the accountant exports (public API of the sales module;
 * the {@code reports} module shows them, checks the permissions and writes the Excel files). Only this module reads
 * the sales tables; names come from the master-data / platform public APIs.
 * <p>
 * What counts as a sale (to be confirmed by the accountant, report 23):
 * <pre>
 * sales      = VALIDATED invoices - VALIDATED credit notes (both kinds), by document date; BLs and proformas never
 *              count (a BL becomes a sale with its invoice: counting both would count it twice)
 * net HT of a line   = line total HT x document total HT / document subtotal HT  (its share of the global discount
 *                      removed; the lines of a document add up to its total HT exactly)
 * TVA of a line      = document TVA x (line total HT x rate) / sum of (line total HT x rate) of the document
 *                      (the lines add up to the document TVA exactly; 0 for an exempt / IFU document)
 * TTC        = HT + TVA (the stamp duty belongs to an invoice, not to a product: it is in the sales journal)
 * cost of a line     = round(qty_base x unit_cost, 2)  (the CMUP kept at validation; a financial credit note has no
 *                      cost: it lowers the sales, not the cost)
 * margin     = net HT - cost; margin % = margin / net HT x 100
 * </pre>
 * Credit notes subtract everywhere (sign -1). Every query is filtered by the current company AND the user's depots
 * ({@link DepotScope}); a depot filter must be one of the user's depots.
 */
@Service
@Transactional(readOnly = true)
public class SalesReports {

	/** How the sales report groups its rows. */
	public enum Dimension {
		DAY, MONTH, CUSTOMER, PRODUCT, FAMILY, DEPOT, CREATED_BY, VALIDATED_BY
	}

	/** How the margin report groups its rows. */
	public enum MarginDimension {
		PRODUCT, FAMILY, CUSTOMER
	}

	/**
	 * @param depotId    one depot (must be the user's), or null = all the user's depots
	 * @param customerId one customer, or null
	 * @param familyId   only the lines of products of this family (and its sub-families), or null
	 */
	public record Filter(Period period, Long depotId, Long customerId, Long familyId) {

		public static Filter of(Period period) {
			return new Filter(period, null, null, null);
		}

	}

	/**
	 * One row of the sales report. {@code key}: the date (DAY yyyy-MM-dd, MONTH yyyy-MM) or the id of the customer,
	 * product, family ("none" = products without family), depot or user ("none" = unknown user). {@code quantity} /
	 * {@code unit}: only by product (base unit). {@code labelAr}: the Arabic name of a product when it has one.
	 */
	public record SalesRow(String key, String code, String label, String labelAr, BigDecimal quantity, String unit,
			long documents, BigDecimal ht, BigDecimal tva, BigDecimal ttc) {
	}

	/** One row of the margin report; {@code marginPct} null when the sales HT is 0. */
	public record MarginRow(String key, String code, String label, String labelAr, BigDecimal quantity, String unit,
			BigDecimal salesHt, BigDecimal cost, BigDecimal margin, BigDecimal marginPct) {
	}

	/** @param documents number of invoices (credit notes not counted) */
	public record Summary(BigDecimal ht, BigDecimal ttc, long documents) {
	}

	public record DayAmount(LocalDate day, BigDecimal ht) {
	}

	/** A top-5 row: a product (quantity in its base unit) or a customer (quantity null). */
	public record Top(long id, String code, String label, String labelAr, BigDecimal ht, BigDecimal quantity,
			String unit) {
	}

	/** TVA of one rate: HT base after global discount and TVA (signed: a credit note is negative). */
	public record RateAmount(BigDecimal ratePct, BigDecimal baseHt, BigDecimal tva) {
	}

	/**
	 * One line of the sales journal: a VALIDATED invoice or credit note, amounts SIGNED (a credit note is negative),
	 * customer data = the snapshot printed on the document.
	 *
	 * @param sourceNumber a credit note: the number of the invoice it corrects
	 */
	public record JournalDocument(long id, String docType, String number, LocalDate docDate, String sourceNumber,
			String customerName, String customerNif, String customerRc, String customerAi, String paymentMethod,
			List<RateAmount> rates, BigDecimal totalHt, BigDecimal totalTva, BigDecimal stampDuty,
			BigDecimal totalTtc, String currency) {
	}

	/** TVA collected in a period, per rate (invoices - credit notes), plus the stamp duty collected. */
	public record VatCollected(List<RateAmount> rates, BigDecimal stampDuty, long documents) {
	}

	/** One customer of the annual statement: current master data + what was invoiced in the year (net of credit notes). */
	public record CustomerYear(long customerId, String code, String name, String nif, String rc, String ai,
			String address, BigDecimal ht, BigDecimal tva, BigDecimal stampDuty, BigDecimal ttc, long documents) {
	}

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

	private static final int CHUNK = 500;

	private static final String NONE = "none";

	/** Validated invoices / credit notes of the period; {@code %s} = more conditions (depot, customer). */
	private static final String DOCS = """
			SELECT d.id AS doc_id, CASE WHEN d.doc_type = 'CREDIT_NOTE' THEN -1 ELSE 1 END AS sgn, d.doc_type,
			       d.doc_date, d.customer_id, d.depot_id, d.created_by, d.validated_by, d.total_ht, d.subtotal_ht,
			       d.total_tva, d.stamp_duty, d.total_ttc
			  FROM sales_document d
			 WHERE d.company_id = :company AND d.status = 'VALIDATED' AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE')
			   AND d.doc_date BETWEEN :from AND :to %s""";

	/**
	 * The lines of those documents with their signed net HT, TVA, cost and quantity (rules in the class comment).
	 * The TVA weights are computed over ALL the lines of a document, before the product filter ({@code %s} of x).
	 */
	private static final String LINES = """
			WITH d AS (%s),
			     l AS (SELECT d.*, l.product_id, l.qty_base, l.line_total_ht, l.tax_rate_pct, l.unit_cost,
			                  SUM(l.line_total_ht * l.tax_rate_pct) OVER (PARTITION BY l.document_id) AS tva_weight
			             FROM d JOIN sales_document_line l ON l.company_id = :company AND l.document_id = d.doc_id),
			     x AS (SELECT l.*,
			                  l.sgn * CASE WHEN l.subtotal_ht = 0 THEN 0
			                               ELSE l.line_total_ht * l.total_ht / l.subtotal_ht END AS net_ht,
			                  l.sgn * CASE WHEN l.tva_weight = 0 THEN 0
			                               ELSE l.total_tva * l.line_total_ht * l.tax_rate_pct / l.tva_weight END AS tva,
			                  l.sgn * ROUND(l.qty_base * COALESCE(l.unit_cost, 0), 2) AS cost,
			                  l.sgn * l.qty_base AS qty
			             FROM l WHERE TRUE %s)
			""";

	private final JdbcClient jdbc;

	private final ProductCatalog catalog;

	private final CustomerDirectory customers;

	private final CompanyDirectory companies;

	private final UserDirectory users;

	SalesReports(JdbcClient jdbc, ProductCatalog catalog, CustomerDirectory customers, CompanyDirectory companies,
			UserDirectory users) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.customers = customers;
		this.companies = companies;
		this.users = users;
	}

	// ---------- sales report ----------

	/** One page of the sales report, sorted by date (DAY, MONTH) or by HT, largest first; totals of every page. */
	public ReportPage<SalesRow> sales(Filter filter, Dimension dimension, Paging paging) {
		Query q = lines(filter);
		SalesRow totals = salesTotals(q);
		if (dimension == Dimension.FAMILY) {
			return ReportPage.slice(salesByFamily(q), paging, totals);
		}
		String key = salesKey(dimension);
		long count = jdbc.sql(q.sql + "SELECT COUNT(DISTINCT " + key + ") FROM x").params(q.params).query(Long.class)
			.single();
		q.params.put("limit", paging.size());
		q.params.put("offset", paging.offset());
		List<SalesRow> rows = salesRows(q, dimension, key, " LIMIT :limit OFFSET :offset");
		return ReportPage.of(rows, paging, count, totals);
	}

	/** Every row of the sales report (Excel export), same order as the screen, then the totals row. */
	public List<SalesRow> allSales(Filter filter, Dimension dimension) {
		Query q = lines(filter);
		return dimension == Dimension.FAMILY ? salesByFamily(q) : salesRows(q, dimension, salesKey(dimension), "");
	}

	/** The totals row of the sales report. */
	public SalesRow salesTotals(Filter filter) {
		return salesTotals(lines(filter));
	}

	private SalesRow salesTotals(Query q) {
		return jdbc.sql(q.sql + """
				SELECT COUNT(DISTINCT doc_id) AS docs, COALESCE(ROUND(SUM(net_ht), 2), 0) AS ht,
				       COALESCE(ROUND(SUM(tva), 2), 0) AS tva FROM x""")
			.params(q.params)
			.query((rs, i) -> salesRow(null, null, null, null, null, null, rs.getLong("docs"), rs.getBigDecimal("ht"),
					rs.getBigDecimal("tva")))
			.single();
	}

	private List<SalesRow> salesRows(Query q, Dimension dimension, String key, String limit) {
		String order = dimension == Dimension.DAY || dimension == Dimension.MONTH ? "k" : "ht DESC, k";
		record Raw(String key, BigDecimal qty, long docs, BigDecimal ht, BigDecimal tva) {
		}
		List<Raw> raw = jdbc.sql(q.sql + """
				SELECT %s AS k, ROUND(SUM(qty), 3) AS qty, COUNT(DISTINCT doc_id) AS docs, ROUND(SUM(net_ht), 2) AS ht,
				       ROUND(SUM(tva), 2) AS tva
				  FROM x GROUP BY 1 ORDER BY %s%s""".formatted(key, order, limit))
			.params(q.params)
			.query((rs, i) -> new Raw(rs.getString("k"), rs.getBigDecimal("qty"), rs.getLong("docs"),
					rs.getBigDecimal("ht"), rs.getBigDecimal("tva")))
			.list();
		Labels labels = labels(dimension.name(), raw.stream().map(Raw::key).toList());
		return raw.stream()
			.map(r -> {
				Label label = labels.of(r.key());
				boolean product = dimension == Dimension.PRODUCT;
				return salesRow(r.key(), label.code(), label.name(), label.nameAr(), product ? r.qty() : null,
						product ? label.unit() : null, r.docs(), r.ht(), r.tva());
			})
			.toList();
	}

	/** By family: grouped by product in SQL, then added up per family here (master data owns the families). */
	private List<SalesRow> salesByFamily(Query q) {
		record Raw(long productId, BigDecimal ht, BigDecimal tva, Set<Long> docs) {
		}
		Map<Long, Raw> byProduct = new LinkedHashMap<>();
		jdbc.sql(q.sql + """
				SELECT product_id, ROUND(SUM(net_ht), 6) AS ht, ROUND(SUM(tva), 6) AS tva,
				       array_agg(DISTINCT doc_id) AS docs
				  FROM x GROUP BY product_id""")
			.params(q.params)
			.query(rs -> {
				Long[] docs = (Long[]) rs.getArray("docs").getArray();
				byProduct.put(rs.getLong("product_id"), new Raw(rs.getLong("product_id"), rs.getBigDecimal("ht"),
						rs.getBigDecimal("tva"), Set.of(docs)));
			});
		Map<Long, ProductInfo> products = catalog.products(byProduct.keySet());
		record Acc(BigDecimal ht, BigDecimal tva, Set<Long> docs) {
		}
		Map<String, Acc> byFamily = new HashMap<>();
		byProduct.values().forEach(r -> {
			Long family = products.get(r.productId()).familyId();
			String key = family == null ? NONE : family.toString();
			byFamily.merge(key, new Acc(r.ht(), r.tva(), new java.util.HashSet<>(r.docs())), (a, b) -> {
				a.docs().addAll(b.docs());
				return new Acc(a.ht().add(b.ht()), a.tva().add(b.tva()), a.docs());
			});
		});
		Labels labels = labels("FAMILY", byFamily.keySet());
		return byFamily.entrySet().stream()
			.map(e -> salesRow(e.getKey(), null, labels.of(e.getKey()).name(), null, null, null,
					e.getValue().docs().size(), round2(e.getValue().ht()), round2(e.getValue().tva())))
			.sorted(Comparator.comparing(SalesRow::ht).reversed().thenComparing(SalesRow::key))
			.toList();
	}

	private static String salesKey(Dimension dimension) {
		return switch (dimension) {
			case DAY -> "to_char(doc_date, 'YYYY-MM-DD')";
			case MONTH -> "to_char(doc_date, 'YYYY-MM')";
			case CUSTOMER -> "customer_id::text";
			case PRODUCT, FAMILY -> "product_id::text";
			case DEPOT -> "depot_id::text";
			case CREATED_BY -> "COALESCE(created_by::text, 'none')";
			case VALIDATED_BY -> "COALESCE(validated_by::text, 'none')";
		};
	}

	private static SalesRow salesRow(String key, String code, String label, String labelAr, BigDecimal qty,
			String unit, long docs, BigDecimal ht, BigDecimal tva) {
		return new SalesRow(key, code, label, labelAr, qty, unit, docs, ht, tva, ht.add(tva));
	}

	// ---------- margin report ----------

	/** One page of the margin report, by sales HT (largest first); totals of every page. */
	public ReportPage<MarginRow> margins(Filter filter, MarginDimension dimension, Paging paging) {
		Query q = lines(filter);
		MarginRow totals = marginTotals(q);
		if (dimension == MarginDimension.FAMILY) {
			return ReportPage.slice(marginsByFamily(q), paging, totals);
		}
		String key = marginKey(dimension);
		long count = jdbc.sql(q.sql + "SELECT COUNT(DISTINCT " + key + ") FROM x").params(q.params).query(Long.class)
			.single();
		q.params.put("limit", paging.size());
		q.params.put("offset", paging.offset());
		return ReportPage.of(marginRows(q, dimension, key, " LIMIT :limit OFFSET :offset"), paging, count, totals);
	}

	public List<MarginRow> allMargins(Filter filter, MarginDimension dimension) {
		Query q = lines(filter);
		return dimension == MarginDimension.FAMILY ? marginsByFamily(q) : marginRows(q, dimension, marginKey(dimension), "");
	}

	public MarginRow marginTotals(Filter filter) {
		return marginTotals(lines(filter));
	}

	private MarginRow marginTotals(Query q) {
		return jdbc.sql(q.sql + """
				SELECT COALESCE(ROUND(SUM(net_ht), 2), 0) AS ht, COALESCE(SUM(cost), 0) AS cost FROM x""")
			.params(q.params)
			.query((rs, i) -> marginRow(null, null, null, null, null, null, rs.getBigDecimal("ht"),
					rs.getBigDecimal("cost")))
			.single();
	}

	private List<MarginRow> marginRows(Query q, MarginDimension dimension, String key, String limit) {
		record Raw(String key, BigDecimal qty, BigDecimal ht, BigDecimal cost) {
		}
		List<Raw> raw = jdbc.sql(q.sql + """
				SELECT %s AS k, ROUND(SUM(qty), 3) AS qty, ROUND(SUM(net_ht), 2) AS ht, SUM(cost) AS cost
				  FROM x GROUP BY 1 ORDER BY ht DESC, k%s""".formatted(key, limit))
			.params(q.params)
			.query((rs, i) -> new Raw(rs.getString("k"), rs.getBigDecimal("qty"), rs.getBigDecimal("ht"),
					rs.getBigDecimal("cost")))
			.list();
		Labels labels = labels(dimension.name(), raw.stream().map(Raw::key).toList());
		boolean product = dimension == MarginDimension.PRODUCT;
		return raw.stream()
			.map(r -> {
				Label label = labels.of(r.key());
				return marginRow(r.key(), label.code(), label.name(), label.nameAr(), product ? r.qty() : null,
						product ? label.unit() : null, r.ht(), r.cost());
			})
			.toList();
	}

	private List<MarginRow> marginsByFamily(Query q) {
		Map<Long, BigDecimal[]> byProduct = new LinkedHashMap<>();
		jdbc.sql(q.sql + "SELECT product_id, ROUND(SUM(net_ht), 6) AS ht, SUM(cost) AS cost FROM x GROUP BY product_id")
			.params(q.params)
			.query(rs -> {
				byProduct.put(rs.getLong("product_id"), new BigDecimal[] { rs.getBigDecimal("ht"), rs.getBigDecimal("cost") });
			});
		Map<Long, ProductInfo> products = catalog.products(byProduct.keySet());
		Map<String, BigDecimal[]> byFamily = new HashMap<>();
		byProduct.forEach((id, v) -> {
			Long family = products.get(id).familyId();
			byFamily.merge(family == null ? NONE : family.toString(), v.clone(),
					(a, b) -> new BigDecimal[] { a[0].add(b[0]), a[1].add(b[1]) });
		});
		Labels labels = labels("FAMILY", byFamily.keySet());
		return byFamily.entrySet().stream()
			.map(e -> marginRow(e.getKey(), null, labels.of(e.getKey()).name(), null, null, null,
					round2(e.getValue()[0]), e.getValue()[1]))
			.sorted(Comparator.comparing(MarginRow::salesHt).reversed().thenComparing(MarginRow::key))
			.toList();
	}

	private static String marginKey(MarginDimension dimension) {
		return switch (dimension) {
			case PRODUCT, FAMILY -> "product_id::text";
			case CUSTOMER -> "customer_id::text";
		};
	}

	private static MarginRow marginRow(String key, String code, String label, String labelAr, BigDecimal qty,
			String unit, BigDecimal ht, BigDecimal cost) {
		BigDecimal margin = ht.subtract(cost);
		BigDecimal pct = ht.signum() == 0 ? null : margin.multiply(HUNDRED).divide(ht, 2, RoundingMode.HALF_UP);
		return new MarginRow(key, code, label, labelAr, qty, unit, ht, cost, margin, pct);
	}

	// ---------- dashboard ----------

	/** Net sales of the period (documents of the user's depots): HT, TTC (stamp duty included), invoices counted. */
	public Summary summary(Period period) {
		Query q = docs(Filter.of(period));
		return jdbc.sql("WITH d AS (" + q.sql + ")" + """
				SELECT COALESCE(SUM(sgn * total_ht), 0) AS ht, COALESCE(SUM(sgn * total_ttc), 0) AS ttc,
				       COUNT(*) FILTER (WHERE doc_type = 'INVOICE') AS docs FROM d""")
			.params(q.params)
			.query((rs, i) -> new Summary(rs.getBigDecimal("ht"), rs.getBigDecimal("ttc"), rs.getLong("docs")))
			.single();
	}

	/** Net sales HT per day of the period, every day listed (0 when nothing was sold). */
	public List<DayAmount> perDay(Period period) {
		Query q = docs(Filter.of(period));
		Map<LocalDate, BigDecimal> byDay = new HashMap<>();
		jdbc.sql("WITH d AS (" + q.sql + ") SELECT doc_date, SUM(sgn * total_ht) AS ht FROM d GROUP BY doc_date")
			.params(q.params)
			.query(rs -> {
				byDay.put(rs.getObject("doc_date", LocalDate.class), rs.getBigDecimal("ht"));
			});
		List<DayAmount> days = new ArrayList<>();
		for (LocalDate day = period.from(); !day.isAfter(period.to()); day = day.plusDays(1)) {
			days.add(new DayAmount(day, byDay.getOrDefault(day, ZERO)));
		}
		return days;
	}

	/** The {@code limit} products with the largest net sales HT in the period. */
	public List<Top> topProducts(Period period, int limit) {
		return allSales(Filter.of(period), Dimension.PRODUCT).stream()
			.limit(limit)
			.map(r -> new Top(Long.parseLong(r.key()), r.code(), r.label(), r.labelAr(), r.ht(), r.quantity(), r.unit()))
			.toList();
	}

	/** The {@code limit} customers with the largest net sales HT in the period. */
	public List<Top> topCustomers(Period period, int limit) {
		Query q = docs(Filter.of(period));
		q.params.put("limit", limit);
		List<Map.Entry<Long, BigDecimal>> rows = jdbc.sql("WITH d AS (" + q.sql + ")" + """
				SELECT customer_id, SUM(sgn * total_ht) AS ht FROM d GROUP BY customer_id
				 ORDER BY ht DESC, customer_id LIMIT :limit""")
			.params(q.params)
			.query((rs, i) -> Map.entry(rs.getLong("customer_id"), rs.getBigDecimal("ht")))
			.list();
		Map<Long, CustomerInfo> infos = customers.customers(rows.stream().map(Map.Entry::getKey).toList());
		return rows.stream()
			.map(e -> new Top(e.getKey(), infos.get(e.getKey()).code(), infos.get(e.getKey()).name(), null, e.getValue(),
					null, null))
			.toList();
	}

	// ---------- accountant exports ----------

	/** The TVA rates of the lines of the period's documents (the journal's per-rate columns), ascending. */
	public List<BigDecimal> taxRates(Period period) {
		Query q = docs(Filter.of(period));
		return jdbc.sql("WITH d AS (" + q.sql + ")" + """
				SELECT DISTINCT l.tax_rate_pct FROM d
				  JOIN sales_document_line l ON l.company_id = :company AND l.document_id = d.doc_id
				 ORDER BY 1""")
			.params(q.params)
			.query(BigDecimal.class)
			.list();
	}

	/**
	 * The sales journal of the period, in date then number order, given to {@code sink} one document at a time. Read
	 * by chunks of 500 documents (keyset on date, number, id), so a long period never sits in memory.
	 * TVA per rate as on the invoice (BLUEPRINT Group 3): base = line totals of the rate - their share of the global
	 * discount (largest remainder, to the cent), TVA = round(base x rate, 2); 0 when the document had no TVA.
	 */
	public void journal(Period period, Consumer<JournalDocument> sink) {
		Map<String, Object> base = new HashMap<>();
		String depots = DepotScope.condition("d.depot_id", null, base);
		base.put("company", CompanyScope.current().companyId());
		base.put("from", period.from());
		base.put("to", period.to());
		LocalDate lastDate = null;
		String lastNumber = null;
		long lastId = 0;
		while (true) {
			Map<String, Object> params = new HashMap<>(base);
			String after = "";
			if (lastDate != null) {
				after = " AND (d.doc_date, d.number, d.id) > (:lastDate, :lastNumber, :lastId)";
				params.put("lastDate", lastDate);
				params.put("lastNumber", lastNumber);
				params.put("lastId", lastId);
			}
			params.put("chunk", CHUNK);
			record Head(long id, String docType, String number, LocalDate docDate, String sourceNumber, String name,
					String nif, String rc, String ai, String paymentMethod, boolean noTva, BigDecimal globalDiscount,
					BigDecimal ht, BigDecimal tva, BigDecimal stamp, BigDecimal ttc, String currency) {
			}
			List<Head> heads = jdbc.sql("""
					SELECT d.id, d.doc_type, d.number, d.doc_date, s.number AS source_number, d.customer_name,
					       d.customer_nif, d.customer_rc, d.customer_ai, d.payment_method,
					       (d.customer_tva_exempt OR d.customer_tax_regime = 'IFU' OR d.company_tax_regime = 'IFU') AS no_tva,
					       d.global_discount_amount, d.total_ht, d.total_tva, d.stamp_duty, d.total_ttc, d.currency
					  FROM sales_document d
					  LEFT JOIN sales_document s ON s.company_id = d.company_id AND s.id = d.source_document_id
					 WHERE d.company_id = :company AND d.status = 'VALIDATED' AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE')
					   AND d.doc_date BETWEEN :from AND :to""" + depots + after + """

					 ORDER BY d.doc_date, d.number, d.id LIMIT :chunk""")
				.params(params)
				.query((rs, i) -> new Head(rs.getLong("id"), rs.getString("doc_type"), rs.getString("number"),
						rs.getObject("doc_date", LocalDate.class), rs.getString("source_number"),
						rs.getString("customer_name"), rs.getString("customer_nif"), rs.getString("customer_rc"),
						rs.getString("customer_ai"), rs.getString("payment_method"), rs.getBoolean("no_tva"),
						rs.getBigDecimal("global_discount_amount"), rs.getBigDecimal("total_ht"),
						rs.getBigDecimal("total_tva"), rs.getBigDecimal("stamp_duty"), rs.getBigDecimal("total_ttc"),
						rs.getString("currency")))
				.list();
			if (heads.isEmpty()) {
				return;
			}
			Map<Long, TreeMap<BigDecimal, BigDecimal>> rateTotals = new HashMap<>();
			jdbc.sql("""
					SELECT document_id, tax_rate_pct, SUM(line_total_ht) AS total FROM sales_document_line
					 WHERE company_id = :company AND document_id IN (:ids) GROUP BY document_id, tax_rate_pct""")
				.param("company", base.get("company"))
				.param("ids", heads.stream().map(Head::id).toList())
				.query(rs -> {
					rateTotals.computeIfAbsent(rs.getLong("document_id"), k -> new TreeMap<>())
						.put(rs.getBigDecimal("tax_rate_pct").setScale(2), rs.getBigDecimal("total"));
				});
			for (Head h : heads) {
				BigDecimal sign = "CREDIT_NOTE".equals(h.docType()) ? BigDecimal.ONE.negate() : BigDecimal.ONE;
				List<RateAmount> rates = rateAmounts(rateTotals.getOrDefault(h.id(), new TreeMap<>()), h.globalDiscount(),
						h.noTva(), sign);
				sink.accept(new JournalDocument(h.id(), h.docType(), h.number(), h.docDate(), h.sourceNumber(), h.name(),
						h.nif(), h.rc(), h.ai(), h.paymentMethod(), rates, h.ht().multiply(sign), h.tva().multiply(sign),
						h.stamp().multiply(sign), h.ttc().multiply(sign), h.currency()));
			}
			Head last = heads.getLast();
			lastDate = last.docDate();
			lastNumber = last.number();
			lastId = last.id();
		}
	}

	/** Per-rate bases and TVA of one document (same rule as {@code DocumentTotals}), multiplied by {@code sign}. */
	static List<RateAmount> rateAmounts(TreeMap<BigDecimal, BigDecimal> totalsByRate, BigDecimal globalDiscount,
			boolean noTva, BigDecimal sign) {
		List<BigDecimal> rates = new ArrayList<>(totalsByRate.keySet());
		List<BigDecimal> sums = rates.stream().map(totalsByRate::get).toList();
		boolean nothing = sums.stream().allMatch(v -> v.signum() == 0) || globalDiscount.signum() == 0;
		List<BigDecimal> shares = nothing ? sums.stream().map(v -> ZERO).toList() : Allocation.spread(globalDiscount, sums);
		List<RateAmount> out = new ArrayList<>(rates.size());
		for (int i = 0; i < rates.size(); i++) {
			BigDecimal baseHt = sums.get(i).subtract(shares.get(i));
			BigDecimal tva = noTva ? ZERO : round2(baseHt.multiply(rates.get(i)).divide(HUNDRED));
			out.add(new RateAmount(rates.get(i), baseHt.multiply(sign), tva.multiply(sign)));
		}
		return out;
	}

	/** TVA collected in the period per rate (the sales journal added up: invoices - credit notes). */
	public VatCollected vatCollected(Period period) {
		Map<BigDecimal, BigDecimal[]> byRate = new TreeMap<>();
		BigDecimal[] stamp = { ZERO };
		long[] documents = { 0 };
		journal(period, doc -> {
			documents[0]++;
			stamp[0] = stamp[0].add(doc.stampDuty());
			doc.rates().forEach(r -> byRate.merge(r.ratePct(), new BigDecimal[] { r.baseHt(), r.tva() },
					(a, b) -> new BigDecimal[] { a[0].add(b[0]), a[1].add(b[1]) }));
		});
		List<RateAmount> rates = byRate.entrySet().stream()
			.map(e -> new RateAmount(e.getKey(), e.getValue()[0], e.getValue()[1]))
			.toList();
		return new VatCollected(rates, stamp[0], documents[0]);
	}

	/**
	 * Per customer, what was invoiced in the period (invoices - credit notes: HT, TVA, stamp duty, TTC), with the
	 * customer's CURRENT name, fiscal ids and address (master data). Sorted by customer name.
	 */
	public List<CustomerYear> customerTotals(Period period) {
		Query q = docs(Filter.of(period));
		record Raw(long customerId, BigDecimal ht, BigDecimal tva, BigDecimal stamp, BigDecimal ttc, long docs) {
		}
		List<Raw> raw = jdbc.sql("WITH d AS (" + q.sql + ")" + """
				SELECT customer_id, SUM(sgn * total_ht) AS ht, SUM(sgn * total_tva) AS tva,
				       SUM(sgn * stamp_duty) AS stamp, SUM(sgn * total_ttc) AS ttc, COUNT(*) AS docs
				  FROM d GROUP BY customer_id""")
			.params(q.params)
			.query((rs, i) -> new Raw(rs.getLong("customer_id"), rs.getBigDecimal("ht"), rs.getBigDecimal("tva"),
					rs.getBigDecimal("stamp"), rs.getBigDecimal("ttc"), rs.getLong("docs")))
			.list();
		Map<Long, CustomerInfo> infos = customers.customers(raw.stream().map(Raw::customerId).toList());
		return raw.stream()
			.map(r -> {
				CustomerInfo c = infos.get(r.customerId());
				String address = c.address() == null ? c.wilaya()
						: c.wilaya() == null ? c.address() : c.address() + ", " + c.wilaya();
				return new CustomerYear(r.customerId(), c.code(), c.name(), c.nif(), c.rc(), c.ai(), address, r.ht(),
						r.tva(), r.stamp(), r.ttc(), r.docs());
			})
			.sorted(Comparator.comparing(CustomerYear::name, String.CASE_INSENSITIVE_ORDER)
				.thenComparing(CustomerYear::customerId))
			.toList();
	}

	// ---------- SQL building ----------

	/** A query text (one or more CTEs, ready for the final SELECT) and its parameters. */
	private record Query(String sql, Map<String, Object> params) {
	}

	private Query docs(Filter filter) {
		Map<String, Object> params = new HashMap<>();
		params.put("company", CompanyScope.current().companyId());
		params.put("from", filter.period().from());
		params.put("to", filter.period().to());
		StringBuilder more = new StringBuilder(DepotScope.condition("d.depot_id", filter.depotId(), params));
		if (filter.customerId() != null) {
			more.append(" AND d.customer_id = :customer");
			params.put("customer", filter.customerId());
		}
		return new Query(DOCS.formatted(more), params);
	}

	private Query lines(Filter filter) {
		Query docs = docs(filter);
		String products = "";
		if (filter.familyId() != null) {
			products = "AND l.product_id = ANY(:products)";
			docs.params.put("products", SqlArrays.bigint(catalog.productIdsOfFamily(filter.familyId())));
		}
		return new Query(LINES.formatted(docs.sql, products), docs.params);
	}

	// ---------- labels ----------

	private record Label(String code, String name, String nameAr, String unit) {

		static final Label EMPTY = new Label(null, null, null, null);

	}

	private record Labels(Map<String, Label> byKey) {

		Label of(String key) {
			return byKey.getOrDefault(key, Label.EMPTY);
		}

	}

	/** Codes and names of the keys of a dimension (customers, products, families, depots, users; dates: the key). */
	private Labels labels(String dimension, java.util.Collection<String> keys) {
		List<Long> ids = keys.stream().filter(k -> !NONE.equals(k) && !k.contains("-")).map(Long::valueOf).toList();
		Map<String, Label> out = new HashMap<>();
		switch (dimension) {
			case "DAY", "MONTH" -> keys.forEach(k -> out.put(k, new Label(null, k, null, null)));
			case "CUSTOMER" -> customers.customers(ids)
				.forEach((id, c) -> out.put(id.toString(), new Label(c.code(), c.name(), null, null)));
			case "PRODUCT" -> catalog.products(ids)
				.forEach((id, p) -> out.put(id.toString(), new Label(p.code(), p.nameFr(), p.nameAr(), p.baseUnitCode())));
			case "FAMILY" -> catalog.familyNames(ids)
				.forEach((id, name) -> out.put(id.toString(), new Label(null, name, null, null)));
			case "DEPOT" -> companies.depots(ids)
				.forEach((id, d) -> out.put(id.toString(), new Label(d.code(), d.name(), null, null)));
			case "CREATED_BY", "VALIDATED_BY" -> users.names(ids)
				.forEach((id, name) -> out.put(id.toString(), new Label(null, name, null, null)));
			default -> throw new IllegalArgumentException(dimension);
		}
		return new Labels(out);
	}

	private static BigDecimal round2(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}

}
