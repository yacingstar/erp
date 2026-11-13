package dz.erp.backend.masterdata.product;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dz.erp.backend.masterdata.reference.PriceLevel;
import dz.erp.backend.masterdata.reference.PriceLevelService;
import dz.erp.backend.masterdata.reference.TaxRate;
import dz.erp.backend.masterdata.reference.TaxRateRepository;
import dz.erp.backend.masterdata.reference.Unit;
import dz.erp.backend.masterdata.reference.UnitRepository;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Finds a product for a document line (what the cashier types or scans), with its price for a level.
 * <ol>
 *   <li>EXACT matches first: product code (ignoring case), product barcode, packaging barcode. A scanned packaging
 *       barcode returns that packaging, and the price per packaging.</li>
 *   <li>If nothing matches exactly: code or name (FR / AR) containing the text, at most {@value #MAX_RESULTS}.</li>
 * </ol>
 * Only active products and active packagings. Price level: the one given, else the company's default.
 */
@Service
@Transactional(readOnly = true)
public class ProductLookupService {

	static final int MAX_RESULTS = 20;

	private final ProductRepository products;

	private final ProductPackagingRepository packagings;

	private final PriceGridService priceGrid;

	private final PriceLevelService priceLevels;

	private final UnitRepository units;

	private final TaxRateRepository taxRates;

	ProductLookupService(ProductRepository products, ProductPackagingRepository packagings, PriceGridService priceGrid,
			PriceLevelService priceLevels, UnitRepository units, TaxRateRepository taxRates) {
		this.products = products;
		this.packagings = packagings;
		this.priceGrid = priceGrid;
		this.priceLevels = priceLevels;
		this.units = units;
		this.taxRates = taxRates;
	}

	public List<ProductDto.LookupResult> lookup(String q, Long priceLevelId) {
		long companyId = CompanyScope.current().companyId();
		PriceLevel level = priceLevelId == null ? priceLevels.defaultLevel()
				: priceLevels.requireUsable(priceLevelId, null, "priceLevelId");

		// key = product id + packaging id: the same product found twice (code AND barcode) is listed once
		Map<String, Hit> hits = new LinkedHashMap<>();
		products.findByCompanyIdAndCodeIgnoreCaseAndActiveTrue(companyId, q)
			.forEach(p -> hits.putIfAbsent(p.getId() + ":", new Hit(p, null, "CODE")));
		products.findByCompanyIdAndBarcodeAndActiveTrue(companyId, q)
			.forEach(p -> hits.putIfAbsent(p.getId() + ":", new Hit(p, null, "BARCODE")));
		for (ProductPackaging pack : packagings.findByCompanyIdAndBarcodeAndActiveTrue(companyId, q)) {
			products.findByIdAndCompanyId(pack.getProductId(), companyId)
				.filter(Product::isActive)
				.ifPresent(p -> hits.putIfAbsent(p.getId() + ":" + pack.getId(), new Hit(p, pack, "PACKAGING_BARCODE")));
		}

		if (hits.isEmpty()) {
			Specification<Product> byName = Specs.<Product>inCompany(companyId)
				.and(Specs.archive(ArchiveFilter.ACTIVE))
				.and((root, query, cb) -> cb.or(Specs.containsIgnoreCase(cb, root.get("code"), q),
						Specs.containsIgnoreCase(cb, root.get("nameFr"), q),
						Specs.containsIgnoreCase(cb, root.get("nameAr"), q)));
			products.findAll(byName, PageRequest.of(0, MAX_RESULTS, Sort.by("nameFr", "id")))
				.forEach(p -> hits.putIfAbsent(p.getId() + ":", new Hit(p, null, "NAME")));
		}

		List<ProductDto.LookupResult> results = new ArrayList<>();
		for (Hit hit : hits.values()) {
			Product p = hit.product();
			Unit unit = units.findByIdAndCompanyId(p.getBaseUnitId(), companyId).orElseThrow();
			TaxRate taxRate = taxRates.findByIdAndCompanyId(p.getTaxRateId(), companyId).orElseThrow();
			PriceGridService.Priced price = priceGrid.price(p, hit.packaging(), level.getId());
			results.add(new ProductDto.LookupResult(p.getId(), p.getCode(), p.getBarcode(), p.getNameFr(),
					p.getNameAr(), p.getBaseUnitId(), unit.getCode(), p.getTaxRateId(), taxRate.getRate(),
					hit.matchedBy(), hit.packaging() == null ? null : ProductDto.Packaging.of(hit.packaging()),
					level.getId(), price.priceHt(), price.source()));
			if (results.size() == MAX_RESULTS) {
				break;
			}
		}
		return results;
	}

	private record Hit(Product product, ProductPackaging packaging, String matchedBy) {
	}

}
