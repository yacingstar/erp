package dz.erp.backend.purchases;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.SupplierDirectory;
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
 * Read-only purchase figures for the purchase report and the accountant exports (public API of the purchases module,
 * the mirror of {@code sales.SalesReports}).
 * <pre>
 * purchases  = VALIDATED supplier invoices - VALIDATED supplier credit notes, by document date (receptions and orders
 *              never count: a reception becomes a purchase with its invoice)
 * net HT / TVA of a line: same spreading as the sales report; TTC = HT + TVA (stamp duty and landed costs: journal)
 * TVA per rate of a document (journal, TVA summary) = round(base of the rate after global discount x rate, 2): a
 *              supplier's TVA is always on its bill (BLUEPRINT Group 3 "purchases: no TVA exemption")
 * deductible TVA = only documents of a company that was NORMAL when they were validated (company_tax_regime)
 * </pre>
 * Filtered by the current company and the user's depots ({@link DepotScope}).
 */
@Service
@Transactional(readOnly = true)
public class PurchaseReports {

	public enum Dimension {
		DAY, MONTH, SUPPLIER, PRODUCT
	}

	/** @param depotId / supplierId optional filters */
	public record Filter(Period period, Long depotId, Long supplierId) {
	}

	/** One row; {@code quantity} / {@code unit} only by product (base unit). */
	public record PurchaseRow(String key, String code, String label, String labelAr, BigDecimal quantity, String unit,
			long documents, BigDecimal ht, BigDecimal tva, BigDecimal ttc) {
	}

	/** TVA of one rate (signed: a credit note is negative). */
	public record RateAmount(BigDecimal ratePct, BigDecimal baseHt, BigDecimal tva) {
	}

	/**
	 * One line of the purchase journal, amounts SIGNED, supplier data = the snapshot of the document.
	 *
	 * @param companyTaxRegime our regime when it was validated: NORMAL = its TVA is deductible
	 */
	public record JournalDocument(long id, String docType, String number, LocalDate docDate, String sourceNumber,
			String supplierInvoiceNumber, LocalDate supplierInvoiceDate, String supplierName, String supplierNif,
			String supplierRc, String supplierAi, String paymentMethod, String companyTaxRegime, List<RateAmount> rates,
			BigDecimal totalHt, BigDecimal totalTva, BigDecimal stampDuty, BigDecimal totalTtc, String currency) {
	}

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private static final BigDecimal ZERO = BigDecimal.ZERO.setScale(2);

	private static final int CHUNK = 500;

	private static final String LINES = """
			WITH d AS (SELECT d.id AS doc_id, CASE WHEN d.doc_type = 'CREDIT_NOTE' THEN -1 ELSE 1 END AS sgn,
			                  d.doc_date, d.supplier_id, d.total_ht, d.subtotal_ht, d.total_tva
			             FROM purchase_document d
			            WHERE d.company_id = :company AND d.status = 'VALIDATED'
			              AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE') AND d.doc_date BETWEEN :from AND :to %s),
			     l AS (SELECT d.*, l.product_id, l.qty_base, l.line_total_ht, l.tax_rate_pct,
			                  SUM(l.line_total_ht * l.tax_rate_pct) OVER (PARTITION BY l.document_id) AS tva_weight
			             FROM d JOIN purchase_document_line l ON l.company_id = :company AND l.document_id = d.doc_id),
			     x AS (SELECT l.*,
			                  l.sgn * CASE WHEN l.subtotal_ht = 0 THEN 0
			                               ELSE l.line_total_ht * l.total_ht / l.subtotal_ht END AS net_ht,
			                  l.sgn * CASE WHEN l.tva_weight = 0 THEN 0
			                               ELSE l.total_tva * l.line_total_ht * l.tax_rate_pct / l.tva_weight END AS tva,
			                  l.sgn * l.qty_base AS qty
			             FROM l)
			""";

	private final JdbcClient jdbc;

	private final ProductCatalog catalog;

	private final SupplierDirectory suppliers;

	PurchaseReports(JdbcClient jdbc, ProductCatalog catalog, SupplierDirectory suppliers) {
		this.jdbc = jdbc;
		this.catalog = catalog;
		this.suppliers = suppliers;
	}

	// ---------- purchase report ----------

	public ReportPage<PurchaseRow> purchases(Filter filter, Dimension dimension, Paging paging) {
		Map<String, Object> params = params(filter);
		String sql = LINES.formatted(conditions(filter, params));
		PurchaseRow totals = totals(sql, params);
		long count = jdbc.sql(sql + "SELECT COUNT(DISTINCT " + key(dimension) + ") FROM x").params(params)
			.query(Long.class).single();
		params.put("limit", paging.size());
		params.put("offset", paging.offset());
		return ReportPage.of(rows(sql, params, dimension, " LIMIT :limit OFFSET :offset"), paging, count, totals);
	}

	public List<PurchaseRow> allPurchases(Filter filter, Dimension dimension) {
		Map<String, Object> params = params(filter);
		return rows(LINES.formatted(conditions(filter, params)), params, dimension, "");
	}

	public PurchaseRow purchaseTotals(Filter filter) {
		Map<String, Object> params = params(filter);
		return totals(LINES.formatted(conditions(filter, params)), params);
	}

	private PurchaseRow totals(String sql, Map<String, Object> params) {
		return jdbc.sql(sql + """
				SELECT COUNT(DISTINCT doc_id) AS docs, COALESCE(ROUND(SUM(net_ht), 2), 0) AS ht,
				       COALESCE(ROUND(SUM(tva), 2), 0) AS tva FROM x""")
			.params(params)
			.query((rs, i) -> row(null, null, null, null, null, null, rs.getLong("docs"), rs.getBigDecimal("ht"),
					rs.getBigDecimal("tva")))
			.single();
	}

	private List<PurchaseRow> rows(String sql, Map<String, Object> params, Dimension dimension, String limit) {
		String order = dimension == Dimension.DAY || dimension == Dimension.MONTH ? "k" : "ht DESC, k";
		record Raw(String key, BigDecimal qty, long docs, BigDecimal ht, BigDecimal tva) {
		}
		List<Raw> raw = jdbc.sql(sql + """
				SELECT %s AS k, ROUND(SUM(qty), 3) AS qty, COUNT(DISTINCT doc_id) AS docs, ROUND(SUM(net_ht), 2) AS ht,
				       ROUND(SUM(tva), 2) AS tva
				  FROM x GROUP BY 1 ORDER BY %s%s""".formatted(key(dimension), order, limit))
			.params(params)
			.query((rs, i) -> new Raw(rs.getString("k"), rs.getBigDecimal("qty"), rs.getLong("docs"),
					rs.getBigDecimal("ht"), rs.getBigDecimal("tva")))
			.list();
		List<Long> ids = dimension == Dimension.SUPPLIER || dimension == Dimension.PRODUCT
				? raw.stream().map(r -> Long.valueOf(r.key())).toList() : List.of();
		var supplierInfos = dimension == Dimension.SUPPLIER ? suppliers.suppliers(ids) : Map.<Long, SupplierDirectory.SupplierInfo>of();
		var productInfos = dimension == Dimension.PRODUCT ? catalog.products(ids) : Map.<Long, ProductCatalog.ProductInfo>of();
		return raw.stream().map(r -> switch (dimension) {
			case DAY, MONTH -> row(r.key(), null, r.key(), null, null, null, r.docs(), r.ht(), r.tva());
			case SUPPLIER -> {
				var s = supplierInfos.get(Long.valueOf(r.key()));
				yield row(r.key(), s.code(), s.name(), null, null, null, r.docs(), r.ht(), r.tva());
			}
			case PRODUCT -> {
				var p = productInfos.get(Long.valueOf(r.key()));
				yield row(r.key(), p.code(), p.nameFr(), p.nameAr(), r.qty(), p.baseUnitCode(), r.docs(), r.ht(), r.tva());
			}
		}).toList();
	}

	private static String key(Dimension dimension) {
		return switch (dimension) {
			case DAY -> "to_char(doc_date, 'YYYY-MM-DD')";
			case MONTH -> "to_char(doc_date, 'YYYY-MM')";
			case SUPPLIER -> "supplier_id::text";
			case PRODUCT -> "product_id::text";
		};
	}

	private static PurchaseRow row(String key, String code, String label, String labelAr, BigDecimal qty, String unit,
			long docs, BigDecimal ht, BigDecimal tva) {
		return new PurchaseRow(key, code, label, labelAr, qty, unit, docs, ht, tva, ht.add(tva));
	}

	private Map<String, Object> params(Filter filter) {
		Map<String, Object> params = new HashMap<>();
		params.put("company", CompanyScope.current().companyId());
		params.put("from", filter.period().from());
		params.put("to", filter.period().to());
		return params;
	}

	private static String conditions(Filter filter, Map<String, Object> params) {
		String sql = DepotScope.condition("d.depot_id", filter.depotId(), params);
		if (filter.supplierId() != null) {
			params.put("supplier", filter.supplierId());
			sql += " AND d.supplier_id = :supplier";
		}
		return sql;
	}

	// ---------- accountant exports ----------

	/** The TVA rates of the lines of the period's documents, ascending. */
	public List<BigDecimal> taxRates(Period period) {
		Map<String, Object> params = params(new Filter(period, null, null));
		String depots = DepotScope.condition("d.depot_id", null, params);
		return jdbc.sql("""
				SELECT DISTINCT l.tax_rate_pct FROM purchase_document d
				  JOIN purchase_document_line l ON l.company_id = d.company_id AND l.document_id = d.id
				 WHERE d.company_id = :company AND d.status = 'VALIDATED' AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE')
				   AND d.doc_date BETWEEN :from AND :to""" + depots + " ORDER BY 1")
			.params(params)
			.query(BigDecimal.class)
			.list();
	}

	/** The purchase journal of the period (date, number order), by chunks of 500 documents (keyset). */
	public void journal(Period period, Consumer<JournalDocument> sink) {
		Map<String, Object> base = params(new Filter(period, null, null));
		String depots = DepotScope.condition("d.depot_id", null, base);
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
			record Head(long id, String docType, String number, LocalDate docDate, String sourceNumber,
					String supplierInvoiceNumber, LocalDate supplierInvoiceDate, String name, String nif, String rc,
					String ai, String paymentMethod, String regime, BigDecimal globalDiscount, BigDecimal ht,
					BigDecimal tva, BigDecimal stamp, BigDecimal ttc, String currency) {
			}
			List<Head> heads = jdbc.sql("""
					SELECT d.id, d.doc_type, d.number, d.doc_date, s.number AS source_number, d.supplier_invoice_number,
					       d.supplier_invoice_date, d.supplier_name, d.supplier_nif, d.supplier_rc, d.supplier_ai,
					       d.payment_method, d.company_tax_regime, d.global_discount_amount, d.total_ht, d.total_tva,
					       d.stamp_duty, d.total_ttc, d.currency
					  FROM purchase_document d
					  LEFT JOIN purchase_document s ON s.company_id = d.company_id AND s.id = d.source_document_id
					 WHERE d.company_id = :company AND d.status = 'VALIDATED' AND d.doc_type IN ('INVOICE', 'CREDIT_NOTE')
					   AND d.doc_date BETWEEN :from AND :to""" + depots + after + """

					 ORDER BY d.doc_date, d.number, d.id LIMIT :chunk""")
				.params(params)
				.query((rs, i) -> new Head(rs.getLong("id"), rs.getString("doc_type"), rs.getString("number"),
						rs.getObject("doc_date", LocalDate.class), rs.getString("source_number"),
						rs.getString("supplier_invoice_number"), rs.getObject("supplier_invoice_date", LocalDate.class),
						rs.getString("supplier_name"), rs.getString("supplier_nif"), rs.getString("supplier_rc"),
						rs.getString("supplier_ai"), rs.getString("payment_method"), rs.getString("company_tax_regime"),
						rs.getBigDecimal("global_discount_amount"), rs.getBigDecimal("total_ht"),
						rs.getBigDecimal("total_tva"), rs.getBigDecimal("stamp_duty"), rs.getBigDecimal("total_ttc"),
						rs.getString("currency")))
				.list();
			if (heads.isEmpty()) {
				return;
			}
			Map<Long, TreeMap<BigDecimal, BigDecimal>> rateTotals = new HashMap<>();
			jdbc.sql("""
					SELECT document_id, tax_rate_pct, SUM(line_total_ht) AS total FROM purchase_document_line
					 WHERE company_id = :company AND document_id IN (:ids) GROUP BY document_id, tax_rate_pct""")
				.param("company", base.get("company"))
				.param("ids", heads.stream().map(Head::id).toList())
				.query(rs -> {
					rateTotals.computeIfAbsent(rs.getLong("document_id"), k -> new TreeMap<>())
						.put(rs.getBigDecimal("tax_rate_pct").setScale(2), rs.getBigDecimal("total"));
				});
			for (Head h : heads) {
				BigDecimal sign = "CREDIT_NOTE".equals(h.docType()) ? BigDecimal.ONE.negate() : BigDecimal.ONE;
				sink.accept(new JournalDocument(h.id(), h.docType(), h.number(), h.docDate(), h.sourceNumber(),
						h.supplierInvoiceNumber(), h.supplierInvoiceDate(), h.name(), h.nif(), h.rc(), h.ai(),
						h.paymentMethod(), h.regime(),
						rateAmounts(rateTotals.getOrDefault(h.id(), new TreeMap<>()), h.globalDiscount(), sign),
						h.ht().multiply(sign), h.tva().multiply(sign), h.stamp().multiply(sign), h.ttc().multiply(sign),
						h.currency()));
			}
			Head last = heads.getLast();
			lastDate = last.docDate();
			lastNumber = last.number();
			lastId = last.id();
		}
	}

	private static List<RateAmount> rateAmounts(TreeMap<BigDecimal, BigDecimal> totalsByRate, BigDecimal globalDiscount,
			BigDecimal sign) {
		List<BigDecimal> rates = new ArrayList<>(totalsByRate.keySet());
		List<BigDecimal> sums = rates.stream().map(totalsByRate::get).toList();
		boolean nothing = sums.stream().allMatch(v -> v.signum() == 0) || globalDiscount.signum() == 0;
		List<BigDecimal> shares = nothing ? sums.stream().map(v -> ZERO).toList() : Allocation.spread(globalDiscount, sums);
		List<RateAmount> out = new ArrayList<>(rates.size());
		for (int i = 0; i < rates.size(); i++) {
			BigDecimal baseHt = sums.get(i).subtract(shares.get(i));
			BigDecimal tva = baseHt.multiply(rates.get(i)).divide(HUNDRED).setScale(2, RoundingMode.HALF_UP);
			out.add(new RateAmount(rates.get(i), baseHt.multiply(sign), tva.multiply(sign)));
		}
		return out;
	}

	/**
	 * TVA deductible in the period, per rate: the journal's documents validated while the company was NORMAL
	 * (invoices - credit notes). An IFU company's purchase TVA is a cost, never deductible.
	 */
	public List<RateAmount> vatDeductible(Period period) {
		Map<BigDecimal, BigDecimal[]> byRate = new TreeMap<>();
		journal(period, doc -> {
			if (!"NORMAL".equals(doc.companyTaxRegime())) {
				return;
			}
			doc.rates().forEach(r -> byRate.merge(r.ratePct(), new BigDecimal[] { r.baseHt(), r.tva() },
					(a, b) -> new BigDecimal[] { a[0].add(b[0]), a[1].add(b[1]) }));
		});
		return byRate.entrySet().stream()
			.map(e -> new RateAmount(e.getKey(), e.getValue()[0], e.getValue()[1]))
			.toList();
	}

}
