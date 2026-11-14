package dz.erp.backend.purchases.document;

import java.time.LocalDate;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * "Last purchase price" of a product in a packaging (or the base unit): the unit price HT of the most recent line of
 * a VALIDATED reception or supplier invoice (a cancelled reception does not count). The given supplier's documents
 * come first; if that supplier never delivered the product, any supplier's (fallback). Used by the purchase editor
 * as the default price of a new line.
 * <p>
 * "Most recent" = latest document date, then latest validation, then latest line. Only the same packaging counts
 * (a carton price is not a piece price).
 */
@Component
@Transactional(readOnly = true)
class PurchaseLastPrices {

	private final JdbcClient jdbc;

	private final ProductCatalog catalog;

	PurchaseLastPrices(JdbcClient jdbc, ProductCatalog catalog) {
		this.jdbc = jdbc;
		this.catalog = catalog;
	}

	PurchaseDto.LastPrice lastPrice(long productId, Long packagingId, Long supplierId) {
		catalog.product(productId).orElseThrow(() -> Errors.invalidReference("productId", productId));
		if (packagingId != null) {
			catalog.packaging(productId, packagingId).orElseThrow(() -> Errors.invalidReference("packagingId", packagingId));
		}
		return jdbc.sql("""
				SELECT l.unit_price_ht, l.discount_pct, d.id, d.doc_type, d.number, d.doc_date, d.supplier_id,
				       d.supplier_name
				  FROM purchase_document_line l
				  JOIN purchase_document d ON d.company_id = l.company_id AND d.id = l.document_id
				 WHERE l.company_id = :company AND l.product_id = :product
				   AND l.packaging_id IS NOT DISTINCT FROM CAST(:packaging AS bigint)
				   AND d.doc_type IN ('RECEIPT', 'INVOICE') AND d.status = 'VALIDATED'
				 ORDER BY (d.supplier_id = CAST(:supplier AS bigint)) IS TRUE DESC, d.doc_date DESC, d.validated_at DESC, l.id DESC
				 LIMIT 1""")
			.param("company", CompanyScope.current().companyId())
			.param("product", productId)
			.param("packaging", packagingId)
			.param("supplier", supplierId)
			.query((rs, i) -> {
				long foundSupplier = rs.getLong("supplier_id");
				return new PurchaseDto.LastPrice(true, productId, packagingId, rs.getBigDecimal("unit_price_ht"),
						rs.getBigDecimal("discount_pct"), foundSupplier, rs.getString("supplier_name"),
						supplierId != null && supplierId == foundSupplier, rs.getLong("id"), rs.getString("doc_type"),
						rs.getString("number"), rs.getObject("doc_date", LocalDate.class));
			})
			.optional()
			.orElseGet(() -> new PurchaseDto.LastPrice(false, productId, packagingId, null, null, null, null, false,
					null, null, null, null));
	}

}
