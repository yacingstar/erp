package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/**
 * Price control of sales documents. A user WITHOUT sales.price_override:
 * <ul>
 *   <li>must sell at the price of the customer's price level (PRICE_CHANGE_NOT_ALLOWED, details: level price and
 *       typed price); a product without a price for that level can't be sold by him (PRICE_NOT_DEFINED);</li>
 *   <li>may give each line discount and the global discount up to company.max_discount_pct
 *       (DISCOUNT_EXCEEDS_MAX, details: the maximum).</li>
 * </ul>
 * With the permission, prices and discounts are free. Checked when a draft is saved (by the user saving it) and again
 * at validation (by the user validating it: the check that counts). Proformas, deliveries and direct invoices are
 * checked line by line; an invoice from deliveries only for its global discount (its lines were checked on the
 * deliveries); credit notes are not price-controlled (sales.credit_note is the permission that matters there).
 */
@Component
class SalesPricing {

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	SalesPricing(ProductCatalog catalog, CompanyDirectory companies) {
		this.catalog = catalog;
		this.companies = companies;
	}

	/** Documents whose lines are sold at the price level (not a credit note, not an invoice from deliveries). */
	static boolean linesControlled(SalesDocument doc) {
		return doc.is(SalesDocument.PROFORMA) || doc.is(SalesDocument.DELIVERY)
				|| (doc.is(SalesDocument.INVOICE) && doc.isMovesStock());
	}

	/** The level price of a line, if any. */
	Optional<BigDecimal> levelPrice(SalesDocument doc, long productId, Long packagingId) {
		return catalog.levelPrice(productId, packagingId, doc.getPriceLevelId());
	}

	/** The global discount of a (non credit-note) document. */
	void checkGlobal(SalesDocument doc) {
		if (doc.is(SalesDocument.CREDIT_NOTE) || SalesAccess.canOverridePrice()) {
			return;
		}
		requireDiscountAllowed("globalDiscountPct", doc.getGlobalDiscountPct(), companies.currentMaxDiscountPct());
	}

	/** One line typed on a controlled document; {@code levelPrice} may be null (no price for the level). */
	void checkLine(String field, ProductInfo product, Long packagingId, long priceLevelId, BigDecimal levelPrice,
			BigDecimal unitPriceHt, BigDecimal discountPct) {
		if (SalesAccess.canOverridePrice()) {
			return;
		}
		if (levelPrice == null) {
			throw priceNotDefined(field + "unitPriceHt", product, packagingId, priceLevelId);
		}
		if (unitPriceHt.compareTo(levelPrice) != 0) {
			throw priceChangeNotAllowed(field + "unitPriceHt", product.id(), product.code(), levelPrice, unitPriceHt);
		}
		requireDiscountAllowed(field + "discountPct", discountPct, companies.currentMaxDiscountPct());
	}

	/** At validation, with the validating user's permissions: the whole document again. */
	void checkDocument(SalesDocument doc, List<SalesDocumentLine> lines) {
		if (doc.is(SalesDocument.CREDIT_NOTE) || SalesAccess.canOverridePrice()) {
			return;
		}
		checkGlobal(doc);
		if (!linesControlled(doc)) {
			return;
		}
		Map<Long, ProductInfo> products = catalog.products(lines.stream().map(SalesDocumentLine::getProductId).toList());
		for (int i = 0; i < lines.size(); i++) {
			SalesDocumentLine line = lines.get(i);
			ProductInfo product = products.get(line.getProductId());
			checkLine("lines[" + i + "].", product, line.getPackagingId(), doc.getPriceLevelId(),
					levelPrice(doc, line.getProductId(), line.getPackagingId()).orElse(null), line.getUnitPriceHt(),
					line.getDiscountPct());
		}
	}

	private static void requireDiscountAllowed(String field, BigDecimal discountPct, BigDecimal max) {
		if (discountPct != null && discountPct.compareTo(max) > 0) {
			throw new ApiException(HttpStatus.FORBIDDEN, "DISCOUNT_EXCEEDS_MAX",
					"La remise dépasse le maximum autorisé (" + max.toPlainString() + " %).",
					Map.of("field", field, "maxDiscountPct", max, "discountPct", discountPct));
		}
	}

	static ApiException priceChangeNotAllowed(String field, long productId, String productCode, BigDecimal expected,
			BigDecimal typed) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("field", field);
		details.put("productId", productId);
		details.put("productCode", productCode);
		details.put("levelPrice", expected);
		details.put("unitPriceHt", typed);
		return new ApiException(HttpStatus.FORBIDDEN, "PRICE_CHANGE_NOT_ALLOWED",
				"Vous ne pouvez pas changer le prix de vente (prix du niveau : " + expected.toPlainString() + ").",
				details);
	}

	static ApiException priceNotDefined(String field, ProductInfo product, Long packagingId, long priceLevelId) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("field", field);
		details.put("productId", product.id());
		details.put("productCode", product.code());
		if (packagingId != null) {
			details.put("packagingId", packagingId);
		}
		details.put("priceLevelId", priceLevelId);
		return new ApiException(HttpStatus.CONFLICT, "PRICE_NOT_DEFINED",
				"Ce produit n'a pas de prix pour le niveau de prix du client.", details);
	}

}
