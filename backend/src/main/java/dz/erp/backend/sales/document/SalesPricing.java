package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
 * at validation (by the user validating it: the check that counts).
 * <p>
 * Proforma prices are honoured: a line of a delivery / direct invoice whose source is a line of a VALIDATED proforma
 * may keep that line's unit price AND discount (both unchanged), even if they differ from today's level price or
 * exceed the maximum discount — the customer was promised them. Changing either one = the normal rules again. The
 * same for the document's GLOBAL discount: a delivery / direct invoice made from a validated proforma may keep the
 * proforma's global discount (unchanged). Proformas, deliveries and direct invoices are
 * checked line by line; an invoice from deliveries only for its global discount (its lines were checked on the
 * deliveries); credit notes are not price-controlled (sales.credit_note is the permission that matters there).
 */
@Component
class SalesPricing {

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final SalesDocumentLineRepository lines;

	private final SalesDocumentRepository documents;

	SalesPricing(ProductCatalog catalog, CompanyDirectory companies, SalesDocumentLineRepository lines,
			SalesDocumentRepository documents) {
		this.catalog = catalog;
		this.companies = companies;
		this.lines = lines;
		this.documents = documents;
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

	/**
	 * The global discount of a (non credit-note) document. A delivery / direct invoice from a validated proforma may
	 * keep the proforma's global discount unchanged (the customer was promised it).
	 */
	void checkGlobal(SalesDocument doc) {
		if (doc.is(SalesDocument.CREDIT_NOTE) || SalesAccess.canOverridePrice() || keepsProformaGlobal(doc)) {
			return;
		}
		requireDiscountAllowed("globalDiscountPct", doc.getGlobalDiscountPct(), companies.currentMaxDiscountPct());
	}

	/**
	 * One line typed on a controlled document; {@code levelPrice} may be null (no price for the level).
	 *
	 * @param proformaLine the line of the validated proforma this line comes from, or null
	 */
	void checkLine(String field, ProductInfo product, Long packagingId, long priceLevelId, BigDecimal levelPrice,
			BigDecimal unitPriceHt, BigDecimal discountPct, SalesDocumentLine proformaLine) {
		if (SalesAccess.canOverridePrice() || keepsProformaPrice(proformaLine, unitPriceHt, discountPct)) {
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
	void checkDocument(SalesDocument doc, List<SalesDocumentLine> docLines) {
		if (doc.is(SalesDocument.CREDIT_NOTE) || SalesAccess.canOverridePrice()) {
			return;
		}
		checkGlobal(doc);
		if (!linesControlled(doc)) {
			return;
		}
		Map<Long, ProductInfo> products = catalog.products(docLines.stream().map(SalesDocumentLine::getProductId).toList());
		Map<Long, SalesDocumentLine> proformaLines = proformaLines(doc, docLines);
		for (int i = 0; i < docLines.size(); i++) {
			SalesDocumentLine line = docLines.get(i);
			ProductInfo product = products.get(line.getProductId());
			checkLine("lines[" + i + "].", product, line.getPackagingId(), doc.getPriceLevelId(),
					levelPrice(doc, line.getProductId(), line.getPackagingId()).orElse(null), line.getUnitPriceHt(),
					line.getDiscountPct(), line.getSourceLineId() == null ? null : proformaLines.get(line.getSourceLineId()));
		}
	}

	/**
	 * The source lines of a delivery / direct invoice made from a proforma, by id (only lines of that proforma; the
	 * caller has checked that the proforma is still validated).
	 */
	private Map<Long, SalesDocumentLine> proformaLines(SalesDocument doc, List<SalesDocumentLine> docLines) {
		List<Long> ids = docLines.stream().map(SalesDocumentLine::getSourceLineId).filter(Objects::nonNull)
			.distinct().toList();
		if (doc.getSourceDocumentId() == null || ids.isEmpty()) {
			return Map.of();
		}
		Map<Long, SalesDocumentLine> result = new HashMap<>();
		for (SalesDocumentLine l : lines.findByCompanyIdAndIdIn(doc.getCompanyId(), ids)) {
			if (l.getDocumentId() == doc.getSourceDocumentId()) {
				result.put(l.getId(), l);
			}
		}
		return result;
	}

	/** A delivery / direct invoice whose global discount is the one of the validated proforma it comes from. */
	private boolean keepsProformaGlobal(SalesDocument doc) {
		if (doc.getSourceDocumentId() == null || !linesControlled(doc) || doc.is(SalesDocument.PROFORMA)) {
			return false;
		}
		return documents.findByIdAndCompanyId(doc.getSourceDocumentId(), doc.getCompanyId())
			.filter(p -> p.is(SalesDocument.PROFORMA) && p.isValidated())
			.map(p -> p.getGlobalDiscountPct().compareTo(doc.getGlobalDiscountPct()) == 0)
			.orElse(false);
	}

	/** The line keeps the proforma line's unit price AND discount, both unchanged. */
	private static boolean keepsProformaPrice(SalesDocumentLine proformaLine, BigDecimal unitPriceHt,
			BigDecimal discountPct) {
		return proformaLine != null && unitPriceHt.compareTo(proformaLine.getUnitPriceHt()) == 0
				&& discountPct.compareTo(proformaLine.getDiscountPct()) == 0;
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
