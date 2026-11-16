package dz.erp.backend.purchases.document;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Component;

/**
 * Rules checked twice: when a draft is saved (early, friendly error) and again at validation (the one that counts,
 * under the lock of the source document, so two drafts can't both use the same remaining quantity).
 */
@Component
class PurchaseRules {

	private final PurchaseDocumentRepository documents;

	private final PurchaseDocumentLineRepository lines;

	private final PurchaseQuantities quantities;

	PurchaseRules(PurchaseDocumentRepository documents, PurchaseDocumentLineRepository lines,
			PurchaseQuantities quantities) {
		this.documents = documents;
		this.lines = lines;
		this.quantities = quantities;
	}

	/**
	 * RECEIPT from an order: received (validated receptions) + this reception &lt;= ordered, per order line
	 * (QUANTITY_EXCEEDS_REMAINING). CREDIT_NOTE returning goods: returned (validated credit notes) + this one
	 * &lt;= invoiced, per invoice line (RETURN_EXCEEDS_INVOICED). Base units.
	 */
	void checkSourceQuantities(PurchaseDocument doc, List<PurchaseDocumentLine> docLines) {
		boolean receipt = doc.is(PurchaseDocument.RECEIPT);
		boolean returns = doc.is(PurchaseDocument.CREDIT_NOTE) && doc.isMovesStock();
		if (!receipt && !returns) {
			return;
		}
		Map<Long, BigDecimal> requested = docLines.stream().filter(l -> l.getSourceLineId() != null)
			.collect(Collectors.toMap(PurchaseDocumentLine::getSourceLineId, PurchaseDocumentLine::getQtyBase,
					BigDecimal::add, LinkedHashMap::new));
		if (requested.isEmpty()) {
			return;
		}
		Map<Long, PurchaseDocumentLine> sources = lines.findByCompanyIdAndIdIn(doc.getCompanyId(), requested.keySet())
			.stream().collect(Collectors.toMap(PurchaseDocumentLine::getId, l -> l));
		Map<Long, BigDecimal> done = receipt ? quantities.receivedByOrderLine(requested.keySet())
				: quantities.returnedByInvoiceLine(requested.keySet());
		requested.forEach((sourceLineId, qty) -> {
			PurchaseDocumentLine source = Objects.requireNonNull(sources.get(sourceLineId), "source line");
			BigDecimal already = done.getOrDefault(sourceLineId, BigDecimal.ZERO);
			BigDecimal left = source.getQtyBase().subtract(already).max(BigDecimal.ZERO);
			if (qty.compareTo(left) > 0) {
				throw Errors.conflict(receipt ? "QUANTITY_EXCEEDS_REMAINING" : "RETURN_EXCEEDS_INVOICED",
						receipt ? "La quantité dépasse le reste à recevoir de la commande."
								: "La quantité retournée dépasse la quantité facturée (moins les retours déjà faits).",
						Map.of("sourceLineId", sourceLineId, "productId", source.getProductId(),
								receipt ? "orderedQtyBase" : "invoicedQtyBase", source.getQtyBase(),
								receipt ? "receivedQtyBase" : "returnedQtyBase", already, "remainingQtyBase", left,
								"requestedQtyBase", qty));
			}
		});
	}

	/** A reception can't use an order whose remaining quantity was closed (« soldée », V22): 409 ORDER_CLOSED. */
	static void requireOrderOpen(PurchaseDocument source) {
		if (source.is(PurchaseDocument.ORDER) && source.isClosed()) {
			throw Errors.conflict("ORDER_CLOSED", "Cette commande est soldée : plus aucune réception n'est possible.",
					Map.of("id", source.getId(), "number", source.getNumber()));
		}
	}

	/** The same supplier bill can't be entered twice (per supplier and document type): DUPLICATE_SUPPLIER_INVOICE. */
	void checkSupplierInvoiceUnique(PurchaseDocument doc) {
		if (doc.getSupplierInvoiceNumber() == null) {
			return;
		}
		boolean taken = doc.getId() == null
				? documents.existsByCompanyIdAndSupplierIdAndDocTypeAndSupplierInvoiceNumber(doc.getCompanyId(),
						doc.getSupplierId(), doc.getDocType(), doc.getSupplierInvoiceNumber())
				: documents.existsByCompanyIdAndSupplierIdAndDocTypeAndSupplierInvoiceNumberAndIdNot(doc.getCompanyId(),
						doc.getSupplierId(), doc.getDocType(), doc.getSupplierInvoiceNumber(), doc.getId());
		if (taken) {
			throw Errors.conflict("DUPLICATE_SUPPLIER_INVOICE",
					"Ce numéro de facture du fournisseur est déjà saisi pour ce fournisseur.",
					Map.of("field", "supplierInvoiceNumber", "value", doc.getSupplierInvoiceNumber()));
		}
	}

}
