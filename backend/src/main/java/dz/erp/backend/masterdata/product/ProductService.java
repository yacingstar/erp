package dz.erp.backend.masterdata.product;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

import dz.erp.backend.masterdata.common.MasterDataAccess;
import dz.erp.backend.masterdata.reference.ProductFamily;
import dz.erp.backend.masterdata.reference.ProductFamilyRepository;
import dz.erp.backend.masterdata.reference.ProductFamilyService;
import dz.erp.backend.masterdata.reference.TaxRate;
import dz.erp.backend.masterdata.reference.TaxRateRepository;
import dz.erp.backend.masterdata.reference.TaxRateService;
import dz.erp.backend.masterdata.reference.Unit;
import dz.erp.backend.masterdata.reference.UnitRepository;
import dz.erp.backend.masterdata.reference.UnitService;
import dz.erp.backend.platform.AuditTrail;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.persistence.Versions;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Products and their packagings.
 * <ul>
 *   <li>company from {@link CompanyScope}, lookups by (id, company): another company's product is NOT_FOUND;</li>
 *   <li>references (family, unit, TVA) must be rows of this company, active (unless unchanged): else
 *       INVALID_REFERENCE;</li>
 *   <li>code unique per company (DUPLICATE_CODE); barcode unique across products AND packagings
 *       ({@link Barcodes}, DUPLICATE_BARCODE);</li>
 *   <li>archive, never delete; cost_price is read-only and only shown with masterdata.cost.view.</li>
 * </ul>
 */
@Service
@Transactional
public class ProductService {

	/** Sortable list columns: API name → entity property. */
	public static final Map<String, String> SORTABLE = Map.of("code", "code", "nameFr", "nameFr", "nameAr", "nameAr",
			"barcode", "barcode", "createdAt", "createdAt", "updatedAt", "updatedAt");

	/** Filters of the product list (all optional). */
	public record Filter(String q, ArchiveFilter status, Long familyId) {
	}

	private final ProductRepository products;

	private final ProductPackagingRepository packagings;

	private final Barcodes barcodes;

	private final TaxRateService taxRateService;

	private final UnitService unitService;

	private final ProductFamilyService familyService;

	private final TaxRateRepository taxRates;

	private final UnitRepository units;

	private final ProductFamilyRepository families;

	private final AuditTrail audit;

	ProductService(ProductRepository products, ProductPackagingRepository packagings, Barcodes barcodes,
			TaxRateService taxRateService, UnitService unitService, ProductFamilyService familyService,
			TaxRateRepository taxRates, UnitRepository units, ProductFamilyRepository families, AuditTrail audit) {
		this.audit = audit;
		this.products = products;
		this.packagings = packagings;
		this.barcodes = barcodes;
		this.taxRateService = taxRateService;
		this.unitService = unitService;
		this.familyService = familyService;
		this.taxRates = taxRates;
		this.units = units;
		this.families = families;
	}

	// ---------- read ----------

	/**
	 * One page of products. {@code q} searches code, French / Arabic name and barcode, including the barcodes of
	 * the packagings. {@code familyId} includes its sub-families.
	 */
	@Transactional(readOnly = true)
	public PageResponse<ProductDto.ListItem> list(Filter filter, Pageable pageable) {
		long companyId = CompanyScope.current().companyId();
		Specification<Product> spec = Specs.<Product>inCompany(companyId).and(Specs.archive(filter.status()));
		if (filter.familyId() != null) {
			Set<Long> familyIds = familyService.withDescendants(filter.familyId());
			spec = spec.and((root, query, cb) -> root.get("familyId").in(familyIds));
		}
		if (filter.q() != null) {
			spec = spec.and(search(filter.q()));
		}
		Page<Product> page = products.findAll(spec, pageable);
		Names names = names(companyId);
		boolean showCost = MasterDataAccess.canSeeCostPrice();
		return PageResponse.of(page, p -> new ProductDto.ListItem(p.getId(), p.getCode(), p.getBarcode(),
				p.getNameFr(), p.getNameAr(), p.getFamilyId(), names.family(p.getFamilyId()), p.getBaseUnitId(),
				names.unit(p.getBaseUnitId()).getCode(), p.getTaxRateId(), names.taxRate(p.getTaxRateId()).getRate(),
				p.isActive(), showCost ? p.getCostPrice() : null));
	}

	/** code / name FR / name AR / barcode contain q, OR one of the product's packagings has a barcode containing q. */
	static Specification<Product> search(String q) {
		return (root, query, cb) -> {
			Subquery<Long> packagingHit = query.subquery(Long.class);
			Root<ProductPackaging> pk = packagingHit.from(ProductPackaging.class);
			packagingHit.select(pk.get("id"))
				.where(cb.equal(pk.get("productId"), root.get("id")),
						Specs.containsIgnoreCase(cb, pk.get("barcode"), q));
			return cb.or(Specs.containsIgnoreCase(cb, root.get("code"), q),
					Specs.containsIgnoreCase(cb, root.get("nameFr"), q),
					Specs.containsIgnoreCase(cb, root.get("nameAr"), q),
					Specs.containsIgnoreCase(cb, root.get("barcode"), q),
					cb.exists(packagingHit));
		};
	}

	@Transactional(readOnly = true)
	public ProductDto.Detail get(long id) {
		return detail(find(id));
	}

	// ---------- write ----------

	public ProductDto.Detail create(ProductData data) {
		CompanyScope scope = CompanyScope.current();
		checkProduct(scope.companyId(), data, null);
		Product product = products.save(new Product(scope, data));
		return detail(product);
	}

	/**
	 * PUT of the form: the row is locked and {@code version} must be the current one (409 STALE_VERSION). A change of
	 * a COST-RELEVANT field writes an audit row (PRODUCT_COST_FIELDS, only the fields that changed): the TVA rate
	 * (deductible or not, part of an IFU company's cost), the base unit (stock and CMUP are per base unit), lot / expiry
	 * tracking (which lots the cost is booked on).
	 */
	public ProductDto.Detail update(long id, ProductData data, Long version) {
		Product product = products.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		Versions.check(product.getVersion(), version);
		checkProduct(product.getCompanyId(), data, product);
		java.util.Map<String, Object> before = AuditTrail.values("taxRateId", product.getTaxRateId(), "baseUnitId",
				product.getBaseUnitId(), "trackLots", product.isTrackLots(), "trackExpiry", product.isTrackExpiry());
		product.apply(data);
		products.flush();                                   // send the UPDATE now: updatedAt is then up to date
		java.util.Map<String, Object> after = AuditTrail.values("taxRateId", product.getTaxRateId(), "baseUnitId",
				product.getBaseUnitId(), "trackLots", product.isTrackLots(), "trackExpiry", product.isTrackExpiry());
		java.util.Map<String, Object> oldChanged = AuditTrail.values("code", product.getCode());
		java.util.Map<String, Object> newChanged = AuditTrail.values("code", product.getCode());
		before.forEach((key, value) -> {
			if (!java.util.Objects.equals(value, after.get(key))) {
				oldChanged.put(key, value);
				newChanged.put(key, after.get(key));
			}
		});
		if (oldChanged.size() > 1) {
			audit.record("product", product.getId(), "PRODUCT_COST_FIELDS", oldChanged, newChanged);
		}
		return detail(product);
	}

	public ProductDto.Detail archive(long id) {
		Product product = find(id);
		product.archive();
		return detail(product);
	}

	public ProductDto.Detail unarchive(long id) {
		Product product = find(id);
		product.unarchive();
		return detail(product);
	}

	/** Uniqueness + references, for create ({@code current} null) and update. */
	private void checkProduct(long companyId, ProductData data, Product current) {
		boolean codeTaken = current == null
				? products.existsByCompanyIdAndCode(companyId, data.code())
				: products.existsByCompanyIdAndCodeAndIdNot(companyId, data.code(), current.getId());
		if (codeTaken) {
			throw Errors.duplicateCode(data.code());
		}
		if (data.barcode() != null && (current == null || !data.barcode().equals(current.getBarcode()))) {
			barcodes.requireFree(companyId, data.barcode(),
					current == null ? null : new Barcodes.Owner(current.getId(), null));
		}
		if (data.familyId() != null) {
			familyService.requireUsable(data.familyId(), current == null ? null : current.getFamilyId(), "familyId");
		}
		unitService.requireUsable(data.baseUnitId(), current == null ? null : current.getBaseUnitId(), "baseUnitId");
		taxRateService.requireUsable(data.taxRateId(), current == null ? null : current.getTaxRateId(), "taxRateId");
	}

	// ---------- packagings ----------

	public ProductDto.Packaging addPackaging(long productId, ProductDto.PackagingRequest request) {
		CompanyScope scope = CompanyScope.current();
		Product product = find(productId);
		if (packagings.existsByCompanyIdAndProductIdAndNameIgnoreCase(scope.companyId(), productId, request.name())) {
			throw Errors.duplicateName(request.name());
		}
		barcodes.requireFree(scope.companyId(), request.barcode(), null);
		ProductPackaging packaging = packagings.save(new ProductPackaging(scope, product.getId(), request.name(),
				request.qtyPerPackage(), request.barcode()));
		return ProductDto.Packaging.of(packaging);
	}

	public ProductDto.Packaging updatePackaging(long productId, long packagingId, ProductDto.PackagingRequest request) {
		ProductPackaging packaging = findPackaging(productId, packagingId);
		if (packagings.existsByCompanyIdAndProductIdAndNameIgnoreCaseAndIdNot(packaging.getCompanyId(), productId,
				request.name(), packagingId)) {
			throw Errors.duplicateName(request.name());
		}
		if (request.barcode() != null && !request.barcode().equals(packaging.getBarcode())) {
			barcodes.requireFree(packaging.getCompanyId(), request.barcode(),
					new Barcodes.Owner(productId, packagingId));
		}
		BigDecimal oldQty = packaging.getQtyPerPackage();
		packaging.change(request.name(), request.qtyPerPackage(), request.barcode());
		if (oldQty.compareTo(request.qtyPerPackage()) != 0) {
			// the quantity per package converts every packaged quantity (and price) to the base unit: cost-relevant
			audit.record("product", productId, "PACKAGING_QTY_CHANGE",
					AuditTrail.values("packagingId", packagingId, "name", packaging.getName(), "qtyPerPackage", oldQty),
					AuditTrail.values("packagingId", packagingId, "name", packaging.getName(), "qtyPerPackage",
							request.qtyPerPackage()));
		}
		return ProductDto.Packaging.of(packaging);
	}

	public ProductDto.Packaging archivePackaging(long productId, long packagingId) {
		ProductPackaging packaging = findPackaging(productId, packagingId);
		packaging.archive();
		return ProductDto.Packaging.of(packaging);
	}

	public ProductDto.Packaging unarchivePackaging(long productId, long packagingId) {
		ProductPackaging packaging = findPackaging(productId, packagingId);
		packaging.unarchive();
		return ProductDto.Packaging.of(packaging);
	}

	// ---------- helpers ----------

	/** The product with this id in the current company, else 404 NOT_FOUND. */
	@Transactional(readOnly = true)
	public Product find(long id) {
		return products.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

	/** A packaging of THIS product (a packaging of another product, even of the same company, is NOT_FOUND). */
	private ProductPackaging findPackaging(long productId, long packagingId) {
		Product product = find(productId);
		return packagings.findByIdAndCompanyId(packagingId, product.getCompanyId())
			.filter(p -> p.getProductId().equals(product.getId()))
			.orElseThrow(Errors::notFound);
	}

	private ProductDto.Detail detail(Product p) {
		Names names = names(p.getCompanyId());
		TaxRate taxRate = names.taxRate(p.getTaxRateId());
		List<ProductDto.Packaging> packs = packagings
			.findByCompanyIdAndProductIdOrderByNameAscIdAsc(p.getCompanyId(), p.getId()).stream()
			.map(ProductDto.Packaging::of)
			.toList();
		return new ProductDto.Detail(p.getId(), p.getCode(), p.getBarcode(), p.getNameFr(), p.getNameAr(),
				p.getFamilyId(), names.family(p.getFamilyId()), p.getBaseUnitId(), names.unit(p.getBaseUnitId()).getCode(),
				p.getTaxRateId(), taxRate.getCode(), taxRate.getRate(), p.getMinStock(), p.isTrackLots(),
				p.isTrackExpiry(), p.getNotes(), p.isActive(),
				MasterDataAccess.canSeeCostPrice() ? p.getCostPrice() : null, packs, p.getCreatedAt(),
				p.getUpdatedAt(), p.getVersion());
	}

	/** Names of the small reference tables, loaded once per request (a few dozen rows each). */
	private Names names(long companyId) {
		return new Names(
				families.findByCompanyIdOrderByNameAsc(companyId).stream()
					.collect(Collectors.toMap(ProductFamily::getId, ProductFamily::getName)),
				units.findByCompanyIdOrderByCodeAsc(companyId).stream()
					.collect(Collectors.toMap(Unit::getId, Function.identity())),
				taxRates.findByCompanyIdOrderByCodeAsc(companyId).stream()
					.collect(Collectors.toMap(TaxRate::getId, Function.identity())));
	}

	private record Names(Map<Long, String> families, Map<Long, Unit> units, Map<Long, TaxRate> taxRates) {

		String family(Long id) {
			return id == null ? null : families.get(id);
		}

		Unit unit(Long id) {
			return Objects.requireNonNull(units.get(id), "unit " + id);
		}

		TaxRate taxRate(Long id) {
			return Objects.requireNonNull(taxRates.get(id), "tax rate " + id);
		}

	}

}
