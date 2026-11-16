package dz.erp.backend.purchases.document;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import dz.erp.backend.masterdata.ProductCatalog;
import dz.erp.backend.masterdata.ProductCatalog.PackagingInfo;
import dz.erp.backend.masterdata.ProductCatalog.ProductInfo;
import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.purchases.PurchasePayables;
import dz.erp.backend.purchases.SupplierInvoicePayments;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.totals.DocumentTotals;
import dz.erp.backend.shared.totals.InvoiceSettlement;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;
import dz.erp.backend.stock.StockLots;
import dz.erp.backend.stock.StockLots.LotInfo;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lists and details of purchase documents (read only). */
@Service
@Transactional(readOnly = true)
public class PurchaseReadService {

	/** Reception status of an order whose remaining quantity was closed (« Soldée », V22). */
	static final String CLOSED = "CLOSED";

	public static final Map<String, String> SORTABLE = Map.of("docDate", "docDate", "number", "number",
			"totalTtc", "totalTtc", "createdAt", "createdAt");

	/** All optional. {@code q}: our number or the supplier's invoice number contains it. */
	public record Filter(String docType, String status, Long supplierId, LocalDate from, LocalDate to, String q) {
	}

	private final PurchaseDocumentRepository documents;

	private final PurchaseDocumentLineRepository lines;

	private final PurchaseLandedCostRepository landedCosts;

	private final PurchaseInvoiceReceiptRepository invoiceReceipts;

	private final PurchaseQuantities quantities;

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final StockLots lots;

	private final PurchasePayables payables;

	private final SupplierInvoicePayments payments;

	private final PurchaseTaxes taxes;

	PurchaseReadService(PurchaseDocumentRepository documents, PurchaseDocumentLineRepository lines,
			PurchaseLandedCostRepository landedCosts, PurchaseInvoiceReceiptRepository invoiceReceipts,
			PurchaseQuantities quantities, ProductCatalog catalog, CompanyDirectory companies, StockLots lots,
			PurchasePayables payables, SupplierInvoicePayments payments, PurchaseTaxes taxes) {
		this.taxes = taxes;
		this.payables = payables;
		this.payments = payments;
		this.documents = documents;
		this.lines = lines;
		this.landedCosts = landedCosts;
		this.invoiceReceipts = invoiceReceipts;
		this.quantities = quantities;
		this.catalog = catalog;
		this.companies = companies;
		this.lots = lots;
	}

	public PageResponse<PurchaseDto.ListItem> list(Filter filter, Pageable pageable) {
		Specification<PurchaseDocument> spec = inUserDepots(Specs.inCompany(CompanyScope.current().companyId()));
		if (filter.docType() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("docType"), filter.docType()));
		}
		if (filter.status() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), filter.status()));
		}
		if (filter.supplierId() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("supplierId"), filter.supplierId()));
		}
		if (filter.from() != null) {
			spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("docDate"), filter.from()));
		}
		if (filter.to() != null) {
			spec = spec.and((root, query, cb) -> cb.lessThanOrEqualTo(root.get("docDate"), filter.to()));
		}
		if (filter.q() != null) {
			spec = spec.and((root, query, cb) -> cb.or(Specs.containsIgnoreCase(cb, root.get("number"), filter.q()),
					Specs.containsIgnoreCase(cb, root.get("supplierInvoiceNumber"), filter.q())));
		}
		Page<PurchaseDocument> page = documents.findAll(spec, pageable);
		return PageResponse.of(page, listMapper(page.getContent()));
	}

	/** Validated receptions of the supplier that are in no invoice yet (not even a draft one), oldest first. */
	public List<PurchaseDto.ListItem> receiptsNotInvoiced(long supplierId) {
		Specification<PurchaseDocument> spec = inUserDepots(
				Specs.<PurchaseDocument>inCompany(CompanyScope.current().companyId()))
			.and((root, query, cb) -> {
				Subquery<Long> linked = query.subquery(Long.class);
				Root<PurchaseInvoiceReceipt> link = linked.from(PurchaseInvoiceReceipt.class);
				linked.select(link.get("id")).where(cb.equal(link.get("receiptId"), root.get("id")));
				return cb.and(cb.equal(root.get("docType"), PurchaseDocument.RECEIPT),
						cb.equal(root.get("status"), PurchaseDocument.VALIDATED),
						cb.equal(root.get("supplierId"), supplierId), cb.not(cb.exists(linked)));
			});
		List<PurchaseDocument> receipts = documents.findAll(spec,
				PageRequest.of(0, 500, Sort.by("docDate", "id"))).getContent();
		return receipts.stream().map(listMapper(receipts)).toList();
	}

	public PurchaseDto.Detail get(long id) {
		PurchaseDocument doc = documents.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		DepotAccess.requireReadable(doc.getDepotId());
		return detail(doc);
	}

	/** Lists show only the documents of the user's depots (owner: all). */
	private static Specification<PurchaseDocument> inUserDepots(Specification<PurchaseDocument> spec) {
		return DepotAccess.restriction()
			.map(ids -> spec.and((root, query, cb) -> ids.isEmpty() ? cb.disjunction() : root.get("depotId").in(ids)))
			.orElse(spec);
	}

	private java.util.function.Function<PurchaseDocument, PurchaseDto.ListItem> listMapper(
			List<PurchaseDocument> docs) {
		Map<Long, String> receptionStatus = quantities.receptionStatus(docs.stream()
			.filter(d -> d.is(PurchaseDocument.ORDER) && d.isValidated()).map(PurchaseDocument::getId).toList());
		Map<Long, PurchaseDto.Settlement> paid = settlements(docs.stream()
			.filter(d -> d.is(PurchaseDocument.INVOICE) && d.isValidated()).map(PurchaseDocument::getId).toList());
		return d -> {
			PurchaseDto.Settlement s = paid.get(d.getId());
			return new PurchaseDto.ListItem(d.getId(), d.getDocType(), d.getStatus(), d.getNumber(), d.getDocDate(),
					d.getSupplierId(), d.getSupplierName(), d.getSupplierInvoiceNumber(), d.getDepotId(),
					d.isMovesStock(), d.getTotalHt(), d.getTotalTtc(), d.isClosed() ? CLOSED : receptionStatus.get(d.getId()),
					d.getCreatedAt(),
					s == null ? null : s.status(), s == null ? null : s.remainingTtc());
		};
	}

	/**
	 * The paid status of VALIDATED supplier invoices: credit notes from purchases ({@link PurchasePayables}), payments
	 * from the payments module ({@link SupplierInvoicePayments}, implemented there).
	 */
	private Map<Long, PurchaseDto.Settlement> settlements(List<Long> invoiceIds) {
		if (invoiceIds.isEmpty()) {
			return Map.of();
		}
		Map<Long, BigDecimal> paid = payments.paidAmounts(invoiceIds);
		Map<Long, PurchaseDto.Settlement> out = new HashMap<>();
		for (PurchasePayables.InvoiceInfo i : payables.invoices(invoiceIds)) {
			InvoiceSettlement s = new InvoiceSettlement(i.totalTtc(), i.creditedTtc(), paid.get(i.id()));
			out.put(i.id(), new PurchaseDto.Settlement(s.creditedTtc(), s.paid(), s.remaining(), s.status()));
		}
		return out;
	}

	/** The full document, as every endpoint answers it. */
	PurchaseDto.Detail detail(PurchaseDocument d) {
		long companyId = d.getCompanyId();
		List<PurchaseDocumentLine> docLines = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(companyId, d.getId());
		List<PurchaseLandedCost> costs = landedCosts.findByCompanyIdAndDocumentIdOrderByIdAsc(companyId, d.getId());
		Map<Long, ProductInfo> products = catalog.products(
				docLines.stream().map(PurchaseDocumentLine::getProductId).collect(Collectors.toSet()));
		Map<Long, LotInfo> lotInfos = lots.lots(docLines.stream().map(PurchaseDocumentLine::getLotId).toList());
		Map<Long, String> packagingNames = new HashMap<>();
		for (PurchaseDocumentLine l : docLines) {
			if (l.getPackagingId() != null && !packagingNames.containsKey(l.getPackagingId())) {
				packagingNames.put(l.getPackagingId(), catalog.packaging(l.getProductId(), l.getPackagingId())
					.map(PackagingInfo::name).orElse(null));
			}
		}
		List<Long> lineIds = docLines.stream().map(PurchaseDocumentLine::getId).toList();
		boolean order = d.is(PurchaseDocument.ORDER);
		boolean invoice = d.is(PurchaseDocument.INVOICE);
		Map<Long, BigDecimal> received = order ? quantities.receivedByOrderLine(lineIds) : Map.of();
		Map<Long, BigDecimal> returned = invoice ? quantities.returnedByInvoiceLine(lineIds) : Map.of();
		boolean showCost = PurchaseAccess.canSeeCost();

		List<PurchaseDto.Line> outLines = docLines.stream().map(l -> {
			ProductInfo p = products.get(l.getProductId());
			LotInfo lot = l.getLotId() == null ? null : lotInfos.get(l.getLotId());
			BigDecimal got = order ? received.getOrDefault(l.getId(), BigDecimal.ZERO) : null;
			// a closed order (« soldée ») has nothing left to receive
			BigDecimal remaining = !order ? null
					: d.isClosed() ? BigDecimal.ZERO : l.getQtyBase().subtract(got).max(BigDecimal.ZERO);
			BigDecimal back = invoice ? returned.getOrDefault(l.getId(), BigDecimal.ZERO) : null;
			return new PurchaseDto.Line(l.getId(), l.getLineNo(), l.getProductId(), p.code(), l.getDescription(),
					l.getDescriptionAr(), l.getPackagingId(), l.getPackagingId() == null ? null : packagingNames.get(l.getPackagingId()),
					l.getLotId(), lot == null ? null : lot.lotNumber(), lot == null ? null : lot.expiryDate(),
					l.getQuantity(), l.getQtyBase(), p.baseUnitCode(), l.getUnitPriceHt(), l.getDiscountPct(),
					l.getTaxRateId(), l.getTaxRatePct(), l.getLineTotalHt(), l.getLandedCostAmount(),
					showCost ? l.getUnitCost() : null, l.getSourceLineId(), got, remaining, back);
		}).toList();

		// TVA per rate: once validated, the breakdown STORED at validation (V21); a draft: computed from its lines
		List<PurchaseDto.TaxLine> taxLines = d.isDraft()
				? DocumentTotals.compute(DocumentTotals.Input.of(docLines.stream()
					.map(l -> new DocumentTotals.Line(l.getQuantity(), l.getUnitPriceHt(), l.getDiscountPct(),
							l.getTaxRatePct()))
					.toList(), d.getGlobalDiscountPct()))
					.taxes().stream().map(t -> new PurchaseDto.TaxLine(t.ratePct(), t.baseHt(), t.tva())).toList()
				: taxes.of(d.getId()).stream().map(t -> new PurchaseDto.TaxLine(t.ratePct(), t.baseHt(), t.tva()))
					.toList();

		// links: source document, receptions of an invoice, invoice of a reception
		String sourceNumber = d.getSourceDocumentId() == null ? null
				: documents.findByIdAndCompanyId(d.getSourceDocumentId(), companyId).map(PurchaseDocument::getNumber)
					.orElse(null);
		List<PurchaseDto.DocumentRef> receipts = null;
		if (invoice) {
			List<Long> receiptIds = invoiceReceipts.findByCompanyIdAndInvoiceIdOrderByReceiptIdAsc(companyId, d.getId())
				.stream().map(PurchaseInvoiceReceipt::getReceiptId).toList();
			receipts = receiptIds.isEmpty() ? List.of()
					: documents.findByCompanyIdAndIdIn(companyId, receiptIds).stream().map(PurchaseReadService::ref)
						.toList();
		}
		PurchaseDto.DocumentRef invoicedBy = null;
		if (d.is(PurchaseDocument.RECEIPT)) {
			invoicedBy = invoiceReceipts.findByCompanyIdAndReceiptIdIn(companyId, Set.of(d.getId())).stream()
				.findFirst()
				.flatMap(link -> documents.findByIdAndCompanyId(link.getInvoiceId(), companyId))
				.map(PurchaseReadService::ref)
				.orElse(null);
		}
		String receptionStatus = !order || !d.isValidated() ? null
				: d.isClosed() ? CLOSED : quantities.receptionStatus(List.of(d.getId())).get(d.getId());

		return new PurchaseDto.Detail(d.getId(), d.getDocType(), d.getStatus(), d.getNumber(), d.getDocDate(),
				d.getDueDate(), d.getCurrency(), d.getDepotId(),
				companies.depots(Set.of(d.getDepotId())).get(d.getDepotId()).code(),
				new PurchaseDto.Supplier(d.getSupplierId(), d.getSupplierName(), d.getSupplierAddress(),
						d.getSupplierWilaya(), d.getSupplierRc(), d.getSupplierNif(), d.getSupplierNis(),
						d.getSupplierAi()),
				d.getCompanyTaxRegime(), d.getSupplierInvoiceNumber(), d.getSupplierInvoiceDate(), d.isMovesStock(),
				d.getPaymentMethod(),
				new PurchaseDto.Totals(d.getGlobalDiscountPct(), d.getSubtotalHt(), d.getGlobalDiscountAmount(),
						d.getTotalHt(), d.getTotalTva(), d.getStampDuty(), d.getTotalTtc(), d.getLandedCostTotal()),
				invoice && d.isValidated() ? settlements(List.of(d.getId())).get(d.getId()) : null,
				taxLines, outLines,
				costs.stream().map(c -> new PurchaseDto.LandedCost(c.getId(), c.getDescription(), c.getAmountHt(),
						c.getSupplierId(), c.getAllocationMethod())).toList(),
				d.getSourceDocumentId(), sourceNumber, receipts, invoicedBy, receptionStatus, d.getNotes(),
				d.getValidatedAt(), d.getValidatedBy(), d.getCancelledAt(), d.getCancelledBy(), d.getCancelReason(),
				d.getCreatedAt(), d.getUpdatedAt(), d.getClosedAt(), d.getClosedBy(), d.getCloseReason(),
				d.getVersion());
	}

	private static PurchaseDto.DocumentRef ref(PurchaseDocument d) {
		return new PurchaseDto.DocumentRef(d.getId(), d.getDocType(), d.getStatus(), d.getNumber());
	}

}
