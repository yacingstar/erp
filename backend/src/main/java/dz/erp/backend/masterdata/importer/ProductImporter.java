package dz.erp.backend.masterdata.importer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import jakarta.persistence.EntityManager;

import dz.erp.backend.masterdata.common.MasterDataAccess;
import dz.erp.backend.masterdata.product.Barcodes;
import dz.erp.backend.masterdata.product.Product;
import dz.erp.backend.masterdata.product.ProductData;
import dz.erp.backend.masterdata.product.ProductPackaging;
import dz.erp.backend.masterdata.product.ProductPackagingRepository;
import dz.erp.backend.masterdata.product.ProductPrice;
import dz.erp.backend.masterdata.product.ProductPriceRepository;
import dz.erp.backend.masterdata.product.ProductRepository;
import dz.erp.backend.masterdata.reference.PriceLevel;
import dz.erp.backend.masterdata.reference.PriceLevelService;
import dz.erp.backend.masterdata.reference.ProductFamily;
import dz.erp.backend.masterdata.reference.ProductFamilyRepository;
import dz.erp.backend.masterdata.reference.TaxRate;
import dz.erp.backend.masterdata.reference.TaxRateRepository;
import dz.erp.backend.masterdata.reference.Unit;
import dz.erp.backend.masterdata.reference.UnitRepository;
import dz.erp.backend.platform.Permission;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.FieldLimits;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Product import. Columns (French headers, * = required column):
 * Code*, Code-barres, Désignation FR*, Désignation AR, Famille, Unité*, TVA*, Stock minimum, one "Prix &lt;level&gt;"
 * per price level, Conditionnement, Qté par conditionnement, Code-barres conditionnement.
 * <ul>
 *   <li>Unité: unit code or French name; TVA: tax code (TVA19) or rate (19); Famille: by name, created (top level)
 *       if it does not exist;</li>
 *   <li>prices are per BASE UNIT (the packaging's own prices are not imported: base price x qty applies);</li>
 *   <li>one packaging per row (optional); on update, a packaging with the same name is updated, else added;</li>
 *   <li>on update ({@code onExisting=update}, same code), only the NON-EMPTY cells change the product.</li>
 * </ul>
 * The same rules as the API, checked for all rows at once (codes, barcodes across products AND packagings, and
 * inside the file itself).
 */
@Component
class ProductImporter {

	static final List<Columns.Spec> FIXED_COLUMNS = List.of(
			Columns.Spec.required("code", "Code"),
			Columns.Spec.optional("barcode", "Code-barres"),
			Columns.Spec.required("nameFr", "Désignation FR"),
			Columns.Spec.optional("nameAr", "Désignation AR"),
			Columns.Spec.optional("family", "Famille"),
			Columns.Spec.required("unit", "Unité"),
			Columns.Spec.required("tva", "TVA"),
			Columns.Spec.optional("minStock", "Stock minimum"),
			Columns.Spec.optional("packName", "Conditionnement"),
			Columns.Spec.optional("packQty", "Qté par conditionnement"),
			Columns.Spec.optional("packBarcode", "Code-barres conditionnement"));

	/** Header of a price column: "Prix " + the level name ("Prix Gros"). */
	static final String PRICE_PREFIX = "Prix ";

	/** Flush + clear the persistence context every N rows, so 20 000 rows don't stay in memory. */
	private static final int BATCH = 200;

	private final ProductRepository products;

	private final ProductPackagingRepository packagings;

	private final ProductPriceRepository prices;

	private final ProductFamilyRepository families;

	private final UnitRepository units;

	private final TaxRateRepository taxRates;

	private final PriceLevelService priceLevels;

	private final Barcodes barcodes;

	private final EntityManager entityManager;

	ProductImporter(ProductRepository products, ProductPackagingRepository packagings, ProductPriceRepository prices,
			ProductFamilyRepository families, UnitRepository units, TaxRateRepository taxRates,
			PriceLevelService priceLevels, Barcodes barcodes, EntityManager entityManager) {
		this.products = products;
		this.packagings = packagings;
		this.prices = prices;
		this.families = families;
		this.units = units;
		this.taxRates = taxRates;
		this.priceLevels = priceLevels;
		this.barcodes = barcodes;
		this.entityManager = entityManager;
	}

	/** What one valid row will do. */
	private record Plan(Long existingId, String code, String barcode, String nameFr, String nameAr, String family,
			Long unitId, Long taxRateId, BigDecimal minStock, Map<Long, BigDecimal> prices, String packName,
			BigDecimal packQty, String packBarcode, Long existingPackagingId) {
	}

	@Transactional(propagation = Propagation.MANDATORY)
	ImportOutcome run(ImportTable table, boolean updateExisting, boolean commit) {
		CompanyScope scope = CompanyScope.current();
		long companyId = scope.companyId();
		barcodes.lock(companyId);                          // nobody else changes barcodes until we commit

		// ---------- columns ----------
		List<PriceLevel> levels = priceLevels.activeLevels();
		Columns columns = Columns.resolve(table.headers(), FIXED_COLUMNS);
		Map<String, PriceLevel> levelByNormalizedName = new HashMap<>();
		levels.forEach(l -> levelByNormalizedName.put(Columns.normalize(l.getName()), l));
		Map<String, Long> priceColumns = new LinkedHashMap<>();             // column key → level id
		List<String> unknownLevels = new ArrayList<>();
		for (int i = 0; i < table.headers().size(); i++) {
			String normalized = Columns.normalize(table.headers().get(i));
			String prefix = Columns.normalize(PRICE_PREFIX);
			if (normalized.startsWith(prefix + " ")) {
				PriceLevel level = levelByNormalizedName.get(normalized.substring(prefix.length() + 1));
				if (level == null) {
					unknownLevels.add(table.headers().get(i).strip());
					continue;
				}
				String key = "price:" + level.getId();
				columns.add(key, i, table.headers().get(i));
				priceColumns.put(key, level.getId());
			}
		}
		if (!unknownLevels.isEmpty()) {
			throw Errors.badRequest("UNKNOWN_PRICE_LEVEL",
					"Colonne(s) de prix pour un niveau inconnu ou archivé : " + String.join(", ", unknownLevels) + ".",
					Map.of("columns", unknownLevels));
		}

		// ---------- what already exists (loaded once for the whole file) ----------
		Map<String, Long> productIdByCode = new HashMap<>();
		Map<String, Barcodes.Owner> ownerByBarcode = new HashMap<>();
		products.findKeysByCompanyId(companyId).forEach(k -> {
			productIdByCode.put(k.code(), k.id());
			if (k.barcode() != null) {
				ownerByBarcode.put(k.barcode(), new Barcodes.Owner(k.id(), null));
			}
		});
		Map<String, Long> packagingIdByProductAndName = new HashMap<>();
		packagings.findKeysByCompanyId(companyId).forEach(k -> {
			packagingIdByProductAndName.put(k.productId() + "|" + lower(k.name()), k.id());
			if (k.barcode() != null) {
				ownerByBarcode.put(k.barcode(), new Barcodes.Owner(k.productId(), k.id()));
			}
		});
		Map<String, ProductFamily> familyByName = new HashMap<>();
		families.findByCompanyIdOrderByNameAsc(companyId).forEach(f -> familyByName.putIfAbsent(lower(f.getName()), f));
		List<Unit> allUnits = units.findByCompanyIdOrderByCodeAsc(companyId);
		List<TaxRate> allTaxRates = taxRates.findByCompanyIdOrderByCodeAsc(companyId);
		boolean canEditPrices = MasterDataAccess.canEditPrices();

		// ---------- check every row ----------
		RowChecker check = new RowChecker(columns);
		Map<String, Integer> firstRowOfCode = new HashMap<>();
		Map<String, Integer> firstRowOfBarcode = new HashMap<>();
		Map<String, String> newFamilies = new LinkedHashMap<>();             // lower name → name as first written
		List<Plan> plans = new ArrayList<>();
		int toCreate = 0;
		int toUpdate = 0;
		for (ImportTable.Row row : table.rows()) {
			check.at(row);
			String code = check.requiredText("code", FieldLimits.CODE);
			Long existingId = null;
			if (code != null) {
				Integer first = firstRowOfCode.putIfAbsent(code, row.number());
				if (first != null) {
					check.error("code", "DUPLICATE_IN_FILE", RowChecker.params("value", code, "firstRow", first));
				}
				existingId = productIdByCode.get(code);
				if (existingId != null && !updateExisting) {
					check.error("code", "DUPLICATE_CODE", RowChecker.params("value", code));
				}
			}
			boolean creating = existingId == null;

			String nameFr = creating ? check.requiredText("nameFr", FieldLimits.NAME) : check.text("nameFr", FieldLimits.NAME);
			String nameAr = check.text("nameAr", FieldLimits.NAME);

			String barcode = check.text("barcode", FieldLimits.BARCODE);
			if (barcode != null) {
				checkBarcode(check, "barcode", barcode, row, firstRowOfBarcode, ownerByBarcode,
						existingId == null ? null : new Barcodes.Owner(existingId, null));
			}

			String familyName = check.text("family", FieldLimits.NAME);
			if (familyName != null) {
				ProductFamily family = familyByName.get(lower(familyName));
				if (family == null) {
					newFamilies.putIfAbsent(lower(familyName), familyName);
				}
				else if (!family.isActive()) {
					check.error("family", "ARCHIVED_REFERENCE", RowChecker.params("value", familyName));
				}
			}

			Long unitId = reference(check, "unit", creating, allUnits.stream()
				.filter(u -> u.getCode().equalsIgnoreCase(rawCell(row, columns, "unit"))
						|| u.getNameFr().equalsIgnoreCase(rawCell(row, columns, "unit")))
				.findFirst()
				.map(u -> new Ref(u.getId(), u.isActive()))
				.orElse(null));
			Long taxRateId = reference(check, "tva", creating, findTaxRate(allTaxRates, rawCell(row, columns, "tva")));

			BigDecimal minStock = check.decimal("minStock", BigDecimal.ZERO, false, 3, 15);

			Map<Long, BigDecimal> rowPrices = new LinkedHashMap<>();
			for (Map.Entry<String, Long> priceColumn : priceColumns.entrySet()) {
				BigDecimal price = check.decimal(priceColumn.getKey(), BigDecimal.ZERO, false, 4, 14);
				if (price != null) {
					if (!canEditPrices) {
						check.error(priceColumn.getKey(), "PERMISSION_REQUIRED",
								RowChecker.params("permission", Permission.PRICES_EDIT.code()));
					}
					rowPrices.put(priceColumn.getValue(), price);
				}
			}

			String packName = check.text("packName", FieldLimits.NAME);
			BigDecimal packQty = check.decimal("packQty", BigDecimal.ZERO, true, 3, 15);
			String packBarcode = check.text("packBarcode", FieldLimits.BARCODE);
			Long existingPackagingId = null;
			if (packName == null && (row.cell(columns.index("packQty")) != null || packBarcode != null)) {
				check.error("packName", "PACKAGING_INCOMPLETE", null);
			}
			if (packName != null) {
				existingPackagingId = existingId == null ? null
						: packagingIdByProductAndName.get(existingId + "|" + lower(packName));
				if (existingPackagingId == null && packQty == null && row.cell(columns.index("packQty")) == null) {
					check.error("packQty", "REQUIRED", null);
				}
				if (packBarcode != null) {
					checkBarcode(check, "packBarcode", packBarcode, row, firstRowOfBarcode, ownerByBarcode,
							existingPackagingId == null ? null : new Barcodes.Owner(existingId, existingPackagingId));
				}
			}

			if (!check.rowHasErrors()) {
				plans.add(new Plan(existingId, code, barcode, nameFr, nameAr, familyName, unitId, taxRateId, minStock,
						rowPrices, packName, packQty, packBarcode, existingPackagingId));
				if (creating) {
					toCreate++;
				}
				else {
					toUpdate++;
				}
			}
		}

		List<String> familiesToCreate = List.copyOf(newFamilies.values());
		if (commit && !check.hasErrors()) {
			apply(scope, plans, familiesToCreate, familyByName);
		}
		return new ImportOutcome(table.rows().size(), toCreate, toUpdate, check, familiesToCreate);
	}

	// ---------- writes (commit only, all rows valid) ----------

	private void apply(CompanyScope scope, List<Plan> plans, List<String> familiesToCreate,
			Map<String, ProductFamily> existingFamilies) {
		Map<String, Long> familyIdByName = new HashMap<>();
		existingFamilies.forEach((name, family) -> familyIdByName.put(name, family.getId()));
		for (String name : familiesToCreate) {
			familyIdByName.put(lower(name), families.save(new ProductFamily(scope, name, null)).getId());
		}

		int done = 0;
		for (Plan plan : plans) {
			Long familyId = plan.family() == null ? null : familyIdByName.get(lower(plan.family()));
			long productId;
			if (plan.existingId() == null) {
				ProductData data = new ProductData(plan.code(), plan.barcode(), plan.nameFr(), plan.nameAr(), familyId,
						plan.unitId(), plan.taxRateId(), plan.minStock(), false, false, null);
				productId = products.save(new Product(scope, data)).getId();
			}
			else {
				Product product = products.findByIdAndCompanyId(plan.existingId(), scope.companyId()).orElseThrow();
				product.apply(merge(product, plan, familyId));
				productId = product.getId();
			}
			savePrices(scope, productId, plan);
			savePackaging(scope, productId, plan);
			if (++done % BATCH == 0) {
				entityManager.flush();
				entityManager.clear();
			}
		}
		entityManager.flush();
	}

	/** Update: start from the product as it is, take only the non-empty cells of the row. */
	private static ProductData merge(Product p, Plan plan, Long familyId) {
		return new ProductData(p.getCode(), pick(plan.barcode(), p.getBarcode()), pick(plan.nameFr(), p.getNameFr()),
				pick(plan.nameAr(), p.getNameAr()), familyId != null ? familyId : p.getFamilyId(),
				pick(plan.unitId(), p.getBaseUnitId()), pick(plan.taxRateId(), p.getTaxRateId()),
				pick(plan.minStock(), p.getMinStock()), p.isTrackLots(), p.isTrackExpiry(), p.getNotes());
	}

	private void savePrices(CompanyScope scope, long productId, Plan plan) {
		if (plan.prices().isEmpty()) {
			return;
		}
		Map<Long, ProductPrice> existing = new HashMap<>();
		if (plan.existingId() != null) {
			prices.findByCompanyIdAndProductId(scope.companyId(), productId).stream()
				.filter(p -> p.getPackagingId() == null)
				.forEach(p -> existing.put(p.getPriceLevelId(), p));
		}
		plan.prices().forEach((levelId, price) -> {
			ProductPrice row = existing.get(levelId);
			if (row == null) {
				prices.save(new ProductPrice(scope, productId, levelId, null, price));
			}
			else {
				row.changePrice(price);
			}
		});
	}

	private void savePackaging(CompanyScope scope, long productId, Plan plan) {
		if (plan.packName() == null) {
			return;
		}
		if (plan.existingPackagingId() == null) {
			packagings.save(new ProductPackaging(scope, productId, plan.packName(), plan.packQty(), plan.packBarcode()));
		}
		else {
			ProductPackaging pack = packagings.findByIdAndCompanyId(plan.existingPackagingId(), scope.companyId())
				.orElseThrow();
			pack.change(pack.getName(), pick(plan.packQty(), pack.getQtyPerPackage()),
					pick(plan.packBarcode(), pack.getBarcode()));
		}
	}

	// ---------- helpers ----------

	/** A barcode must be unique in the file and not used by another product / packaging of the company. */
	private static void checkBarcode(RowChecker check, String key, String barcode, ImportTable.Row row,
			Map<String, Integer> firstRowOfBarcode, Map<String, Barcodes.Owner> ownerByBarcode, Barcodes.Owner self) {
		Integer first = firstRowOfBarcode.putIfAbsent(barcode, row.number());
		if (first != null) {
			check.error(key, "DUPLICATE_IN_FILE", RowChecker.params("value", barcode, "firstRow", first));
			return;
		}
		Barcodes.Owner owner = ownerByBarcode.get(barcode);
		if (owner != null && !owner.equals(self)) {
			check.error(key, "DUPLICATE_BARCODE",
					RowChecker.params("value", barcode, "usedByProductId", owner.productId()));
		}
	}

	private record Ref(long id, boolean active) {
	}

	/** Resolves a reference cell; required on create, optional (empty = keep) on update. */
	private static Long reference(RowChecker check, String key, boolean required, Ref found) {
		String value = check.text(key, FieldLimits.NAME);
		if (value == null) {
			if (required) {
				check.error(key, "REQUIRED", null);
			}
			return null;
		}
		if (found == null) {
			check.error(key, "UNKNOWN_REFERENCE", RowChecker.params("value", value));
			return null;
		}
		if (!found.active()) {
			check.error(key, "ARCHIVED_REFERENCE", RowChecker.params("value", value));
			return null;
		}
		return found.id();
	}

	/** By code ("TVA19"), else by rate ("19", "19%", "19,00") when exactly one rate has it. */
	private static Ref findTaxRate(List<TaxRate> all, String value) {
		if (value == null) {
			return null;
		}
		for (TaxRate t : all) {
			if (t.getCode().equalsIgnoreCase(value)) {
				return new Ref(t.getId(), t.isActive());
			}
		}
		BigDecimal rate = RowChecker.parseDecimal(value.replace("%", ""));
		if (rate == null) {
			return null;
		}
		List<TaxRate> sameRate = all.stream().filter(t -> t.isActive() && t.getRate().compareTo(rate) == 0).toList();
		return sameRate.size() == 1 ? new Ref(sameRate.getFirst().getId(), true) : null;
	}

	private static String rawCell(ImportTable.Row row, Columns columns, String key) {
		String value = row.cell(columns.index(key));
		return value == null ? "" : value;
	}

	private static <T> T pick(T fromFile, T current) {
		return fromFile != null ? fromFile : current;
	}

	private static String lower(String text) {
		return text.toLowerCase(Locale.ROOT);
	}

}
