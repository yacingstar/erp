package dz.erp.backend.masterdata.product;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import dz.erp.backend.masterdata.reference.PriceLevel;
import dz.erp.backend.masterdata.reference.PriceLevelService;
import dz.erp.backend.masterdata.reference.UnitRepository;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The price grid of a product: every ACTIVE price level x (base unit + every ACTIVE packaging).
 * <p>
 * PUT replaces the whole visible grid: a cell given with a price is stored, a cell given with {@code priceHt: null}
 * or not given at all has no price afterwards. Prices of archived levels / packagings are not shown and not touched.
 * <p>
 * Effective price (what a document line would use): the stored price; for a packaging without its own price,
 * base price x qty_per_package (rounded to 4 decimals, like the column); nothing if there is no base price.
 */
@Service
@Transactional
public class PriceGridService {

	/** Unit prices are NUMERIC(18,4). */
	static final int PRICE_SCALE = 4;

	private final ProductService productService;

	private final PriceLevelService priceLevels;

	private final ProductPackagingRepository packagings;

	private final ProductPriceRepository prices;

	private final UnitRepository units;

	PriceGridService(ProductService productService, PriceLevelService priceLevels,
			ProductPackagingRepository packagings, ProductPriceRepository prices, UnitRepository units) {
		this.productService = productService;
		this.priceLevels = priceLevels;
		this.packagings = packagings;
		this.prices = prices;
		this.units = units;
	}

	@Transactional(readOnly = true)
	public ProductDto.PriceGrid grid(long productId) {
		Product product = productService.find(productId);
		List<PriceLevel> levels = priceLevels.activeLevels();
		List<ProductPackaging> packs = activePackagings(product);
		Map<Cell, BigDecimal> stored = stored(product);
		String unitCode = units.findByIdAndCompanyId(product.getBaseUnitId(), product.getCompanyId())
			.map(u -> u.getCode())
			.orElse(null);

		List<ProductDto.PriceRow> rows = new ArrayList<>();
		rows.add(new ProductDto.PriceRow(null, unitCode, BigDecimal.ONE, values(levels, null, BigDecimal.ONE, stored)));
		for (ProductPackaging pack : packs) {
			rows.add(new ProductDto.PriceRow(pack.getId(), pack.getName(), pack.getQtyPerPackage(),
					values(levels, pack.getId(), pack.getQtyPerPackage(), stored)));
		}
		return new ProductDto.PriceGrid(product.getId(),
				levels.stream().map(l -> new ProductDto.PriceLevelColumn(l.getId(), l.getName(), l.isDefault())).toList(),
				rows);
	}

	public ProductDto.PriceGrid replace(long productId, List<ProductDto.PriceCell> cells) {
		CompanyScope scope = CompanyScope.current();
		Product product = productService.find(productId);
		Set<Long> levelIds = new HashSet<>();
		priceLevels.activeLevels().forEach(l -> levelIds.add(l.getId()));
		Set<Long> packagingIds = new HashSet<>();
		activePackagings(product).forEach(p -> packagingIds.add(p.getId()));

		// 1. check the body: known level / packaging, each cell at most once
		Map<Cell, BigDecimal> wanted = new HashMap<>();
		for (int i = 0; i < cells.size(); i++) {
			ProductDto.PriceCell c = cells.get(i);
			if (!levelIds.contains(c.priceLevelId())) {
				throw Errors.invalidReference("prices[" + i + "].priceLevelId", c.priceLevelId());
			}
			if (c.packagingId() != null && !packagingIds.contains(c.packagingId())) {
				throw Errors.invalidReference("prices[" + i + "].packagingId", c.packagingId());
			}
			Cell key = new Cell(c.priceLevelId(), c.packagingId());
			if (wanted.containsKey(key)) {
				throw Errors.validation("prices[" + i + "]", "cette case est donnée deux fois");
			}
			wanted.put(key, c.priceHt());               // may be null = no price
		}

		// 2. apply to every visible cell: insert / change / delete
		Map<Cell, ProductPrice> existing = new HashMap<>();
		prices.findByCompanyIdAndProductId(product.getCompanyId(), product.getId())
			.forEach(p -> existing.put(new Cell(p.getPriceLevelId(), p.getPackagingId()), p));
		List<Long> rowsOfGrid = new ArrayList<>();
		rowsOfGrid.add(null);
		rowsOfGrid.addAll(packagingIds);
		for (Long levelId : levelIds) {
			for (Long packagingId : rowsOfGrid) {
				Cell cell = new Cell(levelId, packagingId);
				BigDecimal price = wanted.get(cell);
				ProductPrice row = existing.get(cell);
				if (price == null && row != null) {
					prices.delete(row);
				}
				else if (price != null && row == null) {
					prices.save(new ProductPrice(scope, product.getId(), levelId, packagingId, price));
				}
				else if (price != null && price.compareTo(row.getPriceHt()) != 0) {
					row.changePrice(price);
				}
			}
		}
		prices.flush();
		return grid(productId);
	}

	/**
	 * Price of a product for one level: per packaging if {@code packaging} is given, else per base unit.
	 *
	 * @return the price and where it comes from, or {@code null} price + "NONE"
	 */
	@Transactional(readOnly = true)
	public Priced price(Product product, ProductPackaging packaging, long priceLevelId) {
		Map<Cell, BigDecimal> stored = new HashMap<>();
		prices.findByCompanyIdAndProductIdAndPriceLevelId(product.getCompanyId(), product.getId(), priceLevelId)
			.forEach(p -> stored.put(new Cell(p.getPriceLevelId(), p.getPackagingId()), p.getPriceHt()));
		BigDecimal base = stored.get(new Cell(priceLevelId, null));
		if (packaging == null) {
			return base == null ? new Priced(null, "NONE") : new Priced(base, "BASE_PRICE");
		}
		BigDecimal own = stored.get(new Cell(priceLevelId, packaging.getId()));
		if (own != null) {
			return new Priced(own, "PACKAGING_PRICE");
		}
		return base == null ? new Priced(null, "NONE")
				: new Priced(baseTimesQty(base, packaging.getQtyPerPackage()), "BASE_PRICE_X_QTY");
	}

	/** A price and its source (PACKAGING_PRICE, BASE_PRICE_X_QTY, BASE_PRICE, NONE). */
	public record Priced(BigDecimal priceHt, String source) {
	}

	/** Price of a packaging without its own price: base price x qty per package, 4 decimals (like the column). */
	public static BigDecimal baseTimesQty(BigDecimal base, BigDecimal qty) {
		return base.multiply(qty).setScale(PRICE_SCALE, RoundingMode.HALF_UP);
	}

	private List<ProductDto.PriceValue> values(List<PriceLevel> levels, Long packagingId, BigDecimal qty,
			Map<Cell, BigDecimal> stored) {
		return levels.stream().map(level -> {
			BigDecimal own = stored.get(new Cell(level.getId(), packagingId));
			BigDecimal effective = own;
			if (effective == null && packagingId != null) {
				BigDecimal base = stored.get(new Cell(level.getId(), null));
				effective = base == null ? null : baseTimesQty(base, qty);
			}
			return new ProductDto.PriceValue(level.getId(), own, effective);
		}).toList();
	}

	private Map<Cell, BigDecimal> stored(Product product) {
		Map<Cell, BigDecimal> stored = new HashMap<>();
		prices.findByCompanyIdAndProductId(product.getCompanyId(), product.getId())
			.forEach(p -> stored.put(new Cell(p.getPriceLevelId(), p.getPackagingId()), p.getPriceHt()));
		return stored;
	}

	private List<ProductPackaging> activePackagings(Product product) {
		return packagings.findByCompanyIdAndProductIdOrderByNameAscIdAsc(product.getCompanyId(), product.getId())
			.stream()
			.filter(ProductPackaging::isActive)
			.toList();
	}

	/** One cell of the grid: (level, packaging or null for the base unit). */
	private record Cell(long priceLevelId, Long packagingId) {
	}

}
