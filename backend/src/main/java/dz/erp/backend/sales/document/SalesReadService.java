package dz.erp.backend.sales.document;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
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
import dz.erp.backend.sales.stampduty.StampDutyRules;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.DepotAccess;
import dz.erp.backend.shared.totals.DocumentTotals;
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

/** Lists, details and margins of sales documents (read only). Only the documents of the user's depots. */
@Service
@Transactional(readOnly = true)
public class SalesReadService {

	public static final Map<String, String> SORTABLE = Map.of("docDate", "docDate", "number", "number",
			"totalTtc", "totalTtc", "createdAt", "createdAt", "customerName", "customerName");

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	/** All optional. {@code q}: our number or the customer's name contains it. */
	public record Filter(String docType, String status, Long customerId, Long depotId, LocalDate from, LocalDate to,
			String q, Boolean counterSale) {
	}

	private final SalesDocumentRepository documents;

	private final SalesDocumentLineRepository lines;

	private final SalesInvoiceDeliveryRepository links;

	private final SalesQuantities quantities;

	private final ProductCatalog catalog;

	private final CompanyDirectory companies;

	private final StockLots lots;

	private final StampDutyRules stampDuty;

	private final SalesSettlements settlements;

	private final SalesTaxes taxes;

	SalesReadService(SalesDocumentRepository documents, SalesDocumentLineRepository lines,
			SalesInvoiceDeliveryRepository links, SalesQuantities quantities, ProductCatalog catalog,
			CompanyDirectory companies, StockLots lots, StampDutyRules stampDuty, SalesSettlements settlements,
			SalesTaxes taxes) {
		this.settlements = settlements;
		this.taxes = taxes;
		this.documents = documents;
		this.lines = lines;
		this.links = links;
		this.quantities = quantities;
		this.catalog = catalog;
		this.companies = companies;
		this.lots = lots;
		this.stampDuty = stampDuty;
	}

	public PageResponse<SalesDto.ListItem> list(Filter filter, Pageable pageable) {
		Specification<SalesDocument> spec = inUserDepots(Specs.inCompany(CompanyScope.current().companyId()));
		if (filter.docType() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("docType"), filter.docType()));
		}
		if (filter.status() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("status"), filter.status()));
		}
		if (filter.customerId() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("customerId"), filter.customerId()));
		}
		if (filter.depotId() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("depotId"), filter.depotId()));
		}
		if (filter.from() != null) {
			spec = spec.and((root, query, cb) -> cb.greaterThanOrEqualTo(root.get("docDate"), filter.from()));
		}
		if (filter.to() != null) {
			spec = spec.and((root, query, cb) -> cb.lessThanOrEqualTo(root.get("docDate"), filter.to()));
		}
		if (filter.counterSale() != null) {
			spec = spec.and((root, query, cb) -> cb.equal(root.get("counterSale"), filter.counterSale()));
		}
		if (filter.q() != null) {
			spec = spec.and((root, query, cb) -> cb.or(Specs.containsIgnoreCase(cb, root.get("number"), filter.q()),
					Specs.containsIgnoreCase(cb, root.get("customerName"), filter.q())));
		}
		Page<SalesDocument> page = documents.findAll(spec, pageable);
		Map<Long, SalesDto.Settlement> paid = settlements.of(validatedInvoiceIds(page.getContent()));
		return PageResponse.of(page, d -> listItem(d, paid.get(d.getId())));
	}

	/** Validated deliveries of the customer that are on no invoice yet (not even a draft one), oldest first. */
	public List<SalesDto.ListItem> deliveriesNotInvoiced(long customerId) {
		Specification<SalesDocument> spec = inUserDepots(Specs.<SalesDocument>inCompany(CompanyScope.current().companyId()))
			.and((root, query, cb) -> {
				Subquery<Long> linked = query.subquery(Long.class);
				Root<SalesInvoiceDelivery> link = linked.from(SalesInvoiceDelivery.class);
				linked.select(link.get("id")).where(cb.equal(link.get("deliveryId"), root.get("id")));
				return cb.and(cb.equal(root.get("docType"), SalesDocument.DELIVERY),
						cb.equal(root.get("status"), SalesDocument.VALIDATED),
						cb.equal(root.get("customerId"), customerId), cb.not(cb.exists(linked)));
			});
		return documents.findAll(spec, PageRequest.of(0, 500, Sort.by("docDate", "id"))).getContent().stream()
			.map(d -> listItem(d, null))
			.toList();
	}

	public SalesDto.Detail get(long id) {
		return detail(find(id));
	}

	/**
	 * Margin of a document: per line net HT (after its share of the global discount) - qty_base x unit cost. The
	 * unit cost is the one stored at validation (the CMUP the goods left with); a line without one (draft, proforma,
	 * financial credit note) uses the product's current CMUP and the answer says {@code estimated}.
	 */
	public SalesDto.Margin margin(long id) {
		SalesDocument doc = find(id);
		List<SalesDocumentLine> docLines = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(doc.getCompanyId(),
				doc.getId());
		Map<Long, ProductInfo> products = catalog.products(docLines.stream().map(SalesDocumentLine::getProductId).toList());
		List<BigDecimal> net = SalesCalculations.netHt(docLines, doc.getGlobalDiscountAmount());
		List<SalesDto.MarginLine> out = new ArrayList<>();
		BigDecimal totalNet = amount(BigDecimal.ZERO);
		BigDecimal totalCost = amount(BigDecimal.ZERO);
		boolean estimated = false;
		for (int i = 0; i < docLines.size(); i++) {
			SalesDocumentLine l = docLines.get(i);
			ProductInfo p = products.get(l.getProductId());
			BigDecimal unitCost = l.getUnitCost();
			if (unitCost == null) {
				unitCost = p.costPrice();
				estimated = true;
			}
			BigDecimal cost = l.getQtyBase().multiply(unitCost).setScale(2, RoundingMode.HALF_UP);
			BigDecimal margin = net.get(i).subtract(cost);
			out.add(new SalesDto.MarginLine(l.getLineNo(), p.id(), p.code(), l.getQtyBase(), net.get(i), unitCost, cost,
					margin, pct(margin, net.get(i))));
			totalNet = totalNet.add(net.get(i));
			totalCost = totalCost.add(cost);
		}
		BigDecimal margin = totalNet.subtract(totalCost);
		return new SalesDto.Margin(doc.getId(), doc.getDocType(), doc.getNumber(), out, totalNet, totalCost, margin,
				pct(margin, totalNet), estimated);
	}

	/** The document if it is this company's and in a depot the user may use; otherwise 404 NOT_FOUND. */
	SalesDocument find(long id) {
		SalesDocument doc = documents.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		DepotAccess.requireReadable(doc.getDepotId());
		return doc;
	}

	/** Lists show only the documents of the user's depots (owner: all). */
	private static Specification<SalesDocument> inUserDepots(Specification<SalesDocument> spec) {
		return DepotAccess.restriction()
			.map(ids -> spec.and((root, query, cb) -> ids.isEmpty() ? cb.disjunction() : root.get("depotId").in(ids)))
			.orElse(spec);
	}

	/** @param paid the settlement of a VALIDATED invoice, else null */
	private static SalesDto.ListItem listItem(SalesDocument d, SalesDto.Settlement paid) {
		return new SalesDto.ListItem(d.getId(), d.getDocType(), d.getStatus(), d.getNumber(), d.getDocDate(),
				d.getDueDate(), d.getCustomerId(), d.getCustomerName(), d.getDepotId(), d.isMovesStock(),
				d.isCounterSale(), d.getPaymentMethod(), d.getTotalHt(), d.getTotalTtc(), d.getCreatedAt(),
				paid == null ? null : paid.status(), paid == null ? null : paid.remainingTtc());
	}

	private static List<Long> validatedInvoiceIds(List<SalesDocument> docs) {
		return docs.stream().filter(d -> d.is(SalesDocument.INVOICE) && d.isValidated()).map(SalesDocument::getId)
			.toList();
	}

	/** The full document, as every endpoint answers it. */
	SalesDto.Detail detail(SalesDocument d) {
		long companyId = d.getCompanyId();
		List<SalesDocumentLine> docLines = lines.findByCompanyIdAndDocumentIdOrderByLineNoAsc(companyId, d.getId());
		Map<Long, ProductInfo> products = catalog.products(
				docLines.stream().map(SalesDocumentLine::getProductId).collect(Collectors.toSet()));
		Map<Long, LotInfo> lotInfos = lots.lots(docLines.stream().map(SalesDocumentLine::getLotId).toList());
		Map<Long, String> packagingNames = new HashMap<>();
		for (SalesDocumentLine l : docLines) {
			if (l.getPackagingId() != null && !packagingNames.containsKey(l.getPackagingId())) {
				packagingNames.put(l.getPackagingId(), catalog.packaging(l.getProductId(), l.getPackagingId())
					.map(PackagingInfo::name).orElse(null));
			}
		}
		boolean invoice = d.is(SalesDocument.INVOICE);
		Map<Long, BigDecimal> returned = invoice
				? quantities.returnedByInvoiceLine(docLines.stream().map(SalesDocumentLine::getId).toList()) : Map.of();
		boolean showCost = SalesAccess.canSeeCost();

		List<SalesDto.Line> outLines = docLines.stream().map(l -> {
			ProductInfo p = products.get(l.getProductId());
			LotInfo lot = l.getLotId() == null ? null : lotInfos.get(l.getLotId());
			return new SalesDto.Line(l.getId(), l.getLineNo(), l.getProductId(), p.code(), l.getDescription(),
					l.getDescriptionAr(), l.getPackagingId(), l.getPackagingId() == null ? null : packagingNames.get(l.getPackagingId()),
					l.getLotId(), lot == null ? null : lot.lotNumber(), lot == null ? null : lot.expiryDate(),
					l.getQuantity(), l.getQtyBase(), p.baseUnitCode(), l.getUnitPriceHt(), l.getDiscountPct(),
					l.getTaxRateId(), l.getTaxRatePct(), l.getLineTotalHt(), showCost ? l.getUnitCost() : null,
					l.getSourceLineId(), invoice ? returned.getOrDefault(l.getId(), BigDecimal.ZERO) : null);
		}).toList();

		// TVA per rate. Once validated: the breakdown STORED at validation (V21), never recomputed. A draft: computed
		// from its lines (no TVA for an exempt / IFU customer or an IFU company; the company's current regime).
		List<SalesDto.TaxLine> taxLines = d.isDraft()
				? SalesCalculations.taxes(d, docLines, noTva(d)).stream()
					.map(t -> new SalesDto.TaxLine(t.ratePct(), t.baseHt(), t.tva()))
					.toList()
				: taxes.of(d.getId()).stream().map(t -> new SalesDto.TaxLine(t.ratePct(), t.baseHt(), t.tva())).toList();

		Boolean noBracket = null;
		if (d.isCashInvoice()) {
			List<DocumentTotals.StampDutyBracket> brackets = stampDuty.bracketsFor(d.getDocDate());
			BigDecimal base = d.getTotalHt().add(d.getTotalTva());
			noBracket = base.signum() > 0 && !StampDutyRules.covers(brackets, base);
		}

		// links: source document, deliveries of an invoice, invoice of a delivery, documents made from this one
		SalesDocument source = d.getSourceDocumentId() == null ? null
				: documents.findByIdAndCompanyId(d.getSourceDocumentId(), companyId).orElse(null);
		List<SalesDto.DocumentRef> deliveries = null;
		if (invoice) {
			List<Long> ids = links.findByCompanyIdAndInvoiceIdOrderByDeliveryIdAsc(companyId, d.getId()).stream()
				.map(SalesInvoiceDelivery::getDeliveryId).toList();
			deliveries = ids.isEmpty() ? List.of()
					: documents.findByCompanyIdAndIdIn(companyId, ids).stream().map(SalesReadService::ref).toList();
		}
		SalesDto.DocumentRef invoicedBy = null;
		if (d.is(SalesDocument.DELIVERY)) {
			invoicedBy = links.findByCompanyIdAndDeliveryIdIn(companyId, Set.of(d.getId())).stream()
				.findFirst()
				.flatMap(link -> documents.findByIdAndCompanyId(link.getInvoiceId(), companyId))
				.map(SalesReadService::ref)
				.orElse(null);
		}
		List<SalesDto.DocumentRef> derived = d.is(SalesDocument.PROFORMA) || invoice
				? documents.findByCompanyIdAndSourceDocumentIdOrderByIdAsc(companyId, d.getId()).stream()
					.map(SalesReadService::ref).toList()
				: null;

		return new SalesDto.Detail(d.getId(), d.getDocType(), d.getStatus(), d.getNumber(), d.getDocDate(),
				d.getDueDate(), d.getCurrency(), d.getDepotId(),
				companies.depots(Set.of(d.getDepotId())).get(d.getDepotId()).code(),
				new SalesDto.Customer(d.getCustomerId(), d.getCustomerName(), d.getCustomerAddress(),
						d.getCustomerWilaya(), d.getCustomerRc(), d.getCustomerNif(), d.getCustomerNis(),
						d.getCustomerAi(), d.getCustomerTaxRegime(), d.isCustomerTvaExempt()),
				companyTaxRegime(d), d.getPriceLevelId(), d.isMovesStock(), d.isCounterSale(), d.getPaymentMethod(),
				new SalesDto.Totals(d.getGlobalDiscountPct(), d.getSubtotalHt(), d.getGlobalDiscountAmount(),
						d.getTotalHt(), d.getTotalTva(), d.getStampDuty(), d.getTotalTtc()),
				invoice && d.isValidated() ? settlements.of(List.of(d.getId())).get(d.getId()) : null,
				taxLines, noBracket, outLines, d.getSourceDocumentId(), source == null ? null : source.getDocType(),
				source == null ? null : source.getNumber(), deliveries, invoicedBy, derived, d.getNotes(),
				d.getValidatedAt(), d.getValidatedBy(), d.getCancelledAt(), d.getCancelledBy(), d.getCancelReason(),
				d.getCreatedAt(), d.getUpdatedAt(), d.getVersion());
	}

	/** Our company's regime for this document: the snapshot once validated, the current one for a draft. */
	String companyTaxRegime(SalesDocument d) {
		return d.getCompanyTaxRegime() != null ? d.getCompanyTaxRegime() : companies.currentTaxRegime();
	}

	/** The document charges no TVA: exempt / IFU customer, or IFU company (snapshot, see above). */
	boolean noTva(SalesDocument d) {
		return d.customerPaysNoTva() || "IFU".equals(companyTaxRegime(d));
	}

	static SalesDto.DocumentRef ref(SalesDocument d) {
		return new SalesDto.DocumentRef(d.getId(), d.getDocType(), d.getStatus(), d.getNumber());
	}

	private static BigDecimal pct(BigDecimal margin, BigDecimal net) {
		return net.signum() == 0 ? null : margin.multiply(HUNDRED).divide(net, 2, RoundingMode.HALF_UP);
	}

	private static BigDecimal amount(BigDecimal value) {
		return value.setScale(2, RoundingMode.UNNECESSARY);
	}

}
