package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * "Below cost" check, at validation of a DELIVERY or a direct INVOICE (the documents whose goods leave), line by
 * line: net unit price per base unit = (line total HT - its share of the global discount) / qty_base, compared with
 * the product's CURRENT CMUP. A product whose CMUP is 0 (never received) is not checked.
 * <ul>
 *   <li>user with masterdata.cost.view: 409 BELOW_COST_CONFIRMATION_REQUIRED listing the lines (net unit price, cost,
 *       margin per unit), unless the request says acceptBelowCost = true;</li>
 *   <li>user without it: 409 BELOW_COST_NOT_ALLOWED listing only the products (never the cost: he may not see it).</li>
 * </ul>
 */
@Component
class SalesBelowCost {

	private final ProductCatalog catalog;

	SalesBelowCost(ProductCatalog catalog) {
		this.catalog = catalog;
	}

	static boolean applies(SalesDocument doc) {
		return doc.is(SalesDocument.DELIVERY) || (doc.is(SalesDocument.INVOICE) && doc.isMovesStock());
	}

	/** After the totals were computed (line totals and global discount amount are stored on the entities). */
	void check(SalesDocument doc, List<SalesDocumentLine> lines, boolean acceptBelowCost) {
		if (!applies(doc)) {
			return;
		}
		Map<Long, ProductInfo> products = catalog.products(lines.stream().map(SalesDocumentLine::getProductId).toList());
		List<BigDecimal> net = SalesCalculations.netHt(lines, doc.getGlobalDiscountAmount());
		List<Map<String, Object>> below = new ArrayList<>();
		Map<Long, Map<String, Object>> belowProducts = new LinkedHashMap<>();
		for (int i = 0; i < lines.size(); i++) {
			SalesDocumentLine line = lines.get(i);
			ProductInfo product = products.get(line.getProductId());
			BigDecimal cmup = product.costPrice();
			if (cmup == null || cmup.signum() <= 0) {
				continue;                                // never received: no cost to compare with
			}
			// exact comparison (no rounding): net HT < CMUP x qty_base
			if (net.get(i).compareTo(cmup.multiply(line.getQtyBase())) >= 0) {
				continue;
			}
			BigDecimal netUnit = SalesCalculations.perBaseUnit(net.get(i), line.getQtyBase());
			Map<String, Object> item = new LinkedHashMap<>();
			item.put("lineNo", line.getLineNo());
			item.put("productId", product.id());
			item.put("productCode", product.code());
			item.put("netUnitPriceHt", netUnit);
			item.put("unitCost", cmup);
			item.put("marginPerUnit", netUnit.subtract(cmup));
			below.add(item);
			belowProducts.putIfAbsent(product.id(), Map.of("productId", product.id(), "productCode", product.code()));
		}
		if (below.isEmpty()) {
			return;
		}
		if (!SalesAccess.canSeeCost()) {
			throw new ApiException(HttpStatus.CONFLICT, "BELOW_COST_NOT_ALLOWED",
					"Vente à perte refusée : le prix de certains produits est inférieur à leur coût.",
					Map.of("products", List.copyOf(belowProducts.values())));
		}
		if (!acceptBelowCost) {
			throw new ApiException(HttpStatus.CONFLICT, "BELOW_COST_CONFIRMATION_REQUIRED",
					"Certaines lignes sont vendues sous le coût de revient : confirmez pour valider.",
					Map.of("lines", below));
		}
	}

}
