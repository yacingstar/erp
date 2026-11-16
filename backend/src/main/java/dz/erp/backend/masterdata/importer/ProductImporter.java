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
import dz.erp.backend.shared.persistence.SqlArrays;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.security.CurrentUser;
import dz.erp.backend.shared.security.CurrentUserContext;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.FieldLimits;

import org.springframework.jdbc.core.simple.JdbcClient;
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

	/** Rows written per SQL statement (unnest arrays), see {@link #apply}. */
	private static final int CHUNK = 1000;

	private final ProductRepository products;

	private final ProductPackagingRepository packagings;

	private final ProductPriceRepository prices;

	private final ProductFamilyRepository families;

	private final UnitRepository units;

	private final TaxRateRepository taxRates;

	private final PriceLevelService priceLevels;

	private final Barcodes barcodes;

	private final EntityManager entityManager;

	private final JdbcClient jdbc;

	ProductImporter(ProductRepository products, ProductPackagingRepository packagings, ProductPriceRepository prices,
			ProductFamilyRepository families, UnitRepository units, TaxRateRepository taxRates,
			PriceLevelService priceLevels, Barcodes barcodes, EntityManager entityManager, JdbcClient jdbc) {
		this.jdbc = jdbc;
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

	/**
	 * The writes of a valid file, in the caller's transaction (all or nothing). Prompt 24 (item 7): 20 000 products with
	 * 3 prices and a packaging took 151 s row by row through JPA; they are now written with JdbcClient, {@value #CHUNK}
	 * rows per statement ({@code INSERT ... SELECT FROM unnest(arrays)}, {@code UPDATE ... FROM unnest(arrays)}). Same
	 * rules as before: only the checked plans are written, a new product gets every column of the row, an existing one
	 * only the non-empty cells (COALESCE = the old {@code pick}), prices are inserted or changed per level, the
	 * packaging is inserted or its quantity / barcode changed. The audit columns are filled like a JPA save (created_*
	 * / updated_* = now and the importing user; version = 1 for a new product, +1 for an updated one).
	 */
	private void apply(CompanyScope scope, List<Plan> plans, List<String> familiesToCreate,
			Map<String, ProductFamily> existingFamilies) {
		Map<String, Long> familyIdByName = new HashMap<>();
		existingFamilies.forEach((name, family) -> familyIdByName.put(name, family.getId()));
		for (String name : familiesToCreate) {
			familyIdByName.put(lower(name), families.save(new ProductFamily(scope, name, null)).getId());
		}
		entityManager.flush();                               // the families exist before the products point to them
		Long user = CurrentUserContext.current().map(CurrentUser::userId).orElse(null);
		for (int from = 0; from < plans.size(); from += CHUNK) {
			List<Plan> chunk = plans.subList(from, Math.min(plans.size(), from + CHUNK));
			Map<String, Long> idByCode = new HashMap<>();
			insertProducts(scope, user, chunk.stream().filter(p -> p.existingId() == null).toList(), familyIdByName,
					idByCode);
			updateProducts(scope, user, chunk.stream().filter(p -> p.existingId() != null).toList(), familyIdByName);
			chunk.stream().filter(p -> p.existingId() != null).forEach(p -> idByCode.put(p.code(), p.existingId()));
			upsertPrices(scope, user, chunk, idByCode);
			writePackagings(scope, user, chunk, idByCode);
		}
	}

	private void insertProducts(CompanyScope scope, Long user, List<Plan> plans, Map<String, Long> familyIdByName,
			Map<String, Long> idByCode) {
		if (plans.isEmpty()) {
			return;
		}
		jdbc.sql("""
				INSERT INTO product (tenant_id, company_id, code, barcode, name_fr, name_ar, family_id, base_unit_id,
				                     tax_rate_id, min_stock, track_lots, track_expiry, version, created_by, updated_by)
				SELECT :tenant, :company, r.code, r.barcode, r.name_fr, r.name_ar, r.family_id, r.unit_id, r.tax_rate_id,
				       r.min_stock, FALSE, FALSE, 1, :user, :user
				  FROM unnest(:codes, :barcodes, :namesFr, :namesAr, :familyIds, :unitIds, :taxRateIds, :minStocks)
				       AS r(code, barcode, name_fr, name_ar, family_id, unit_id, tax_rate_id, min_stock)
				RETURNING id, code""")
			.param("tenant", scope.tenantId().value())
			.param("company", scope.companyId())
			.param("user", user, java.sql.Types.BIGINT)
			.param("codes", SqlArrays.text(plans.stream().map(Plan::code).toList()))
			.param("barcodes", SqlArrays.text(plans.stream().map(Plan::barcode).toList()))
			.param("namesFr", SqlArrays.text(plans.stream().map(Plan::nameFr).toList()))
			.param("namesAr", SqlArrays.text(plans.stream().map(Plan::nameAr).toList()))
			.param("familyIds", SqlArrays.bigint(plans.stream()
				.map(p -> p.family() == null ? null : familyIdByName.get(lower(p.family()))).toList()))
			.param("unitIds", SqlArrays.bigint(plans.stream().map(Plan::unitId).toList()))
			.param("taxRateIds", SqlArrays.bigint(plans.stream().map(Plan::taxRateId).toList()))
			.param("minStocks", SqlArrays.numeric(plans.stream()
				.map(p -> p.minStock() == null ? BigDecimal.ZERO : p.minStock()).toList()))
			.query((rs, i) -> idByCode.put(rs.getString("code"), rs.getLong("id")))
			.list();
	}

	private void updateProducts(CompanyScope scope, Long user, List<Plan> plans, Map<String, Long> familyIdByName) {
		if (plans.isEmpty()) {
			return;
		}
		jdbc.sql("""
				UPDATE product p
				   SET barcode = COALESCE(r.barcode, p.barcode), name_fr = COALESCE(r.name_fr, p.name_fr),
				       name_ar = COALESCE(r.name_ar, p.name_ar), family_id = COALESCE(r.family_id, p.family_id),
				       base_unit_id = COALESCE(r.unit_id, p.base_unit_id),
				       tax_rate_id = COALESCE(r.tax_rate_id, p.tax_rate_id), min_stock = COALESCE(r.min_stock, p.min_stock),
				       version = p.version + 1, updated_at = now(), updated_by = :user
				  FROM unnest(:ids, :barcodes, :namesFr, :namesAr, :familyIds, :unitIds, :taxRateIds, :minStocks)
				       AS r(id, barcode, name_fr, name_ar, family_id, unit_id, tax_rate_id, min_stock)
				 WHERE p.company_id = :company AND p.id = r.id""")
			.param("company", scope.companyId())
			.param("user", user, java.sql.Types.BIGINT)
			.param("ids", SqlArrays.bigint(plans.stream().map(Plan::existingId).toList()))
			.param("barcodes", SqlArrays.text(plans.stream().map(Plan::barcode).toList()))
			.param("namesFr", SqlArrays.text(plans.stream().map(Plan::nameFr).toList()))
			.param("namesAr", SqlArrays.text(plans.stream().map(Plan::nameAr).toList()))
			.param("familyIds", SqlArrays.bigint(plans.stream()
				.map(p -> p.family() == null ? null : familyIdByName.get(lower(p.family()))).toList()))
			.param("unitIds", SqlArrays.bigint(plans.stream().map(Plan::unitId).toList()))
			.param("taxRateIds", SqlArrays.bigint(plans.stream().map(Plan::taxRateId).toList()))
			.param("minStocks", SqlArrays.numeric(plans.stream().map(Plan::minStock).toList()))
			.update();
	}

	/** Base-unit prices per level: inserted, or changed when the product already has one for that level. */
	private void upsertPrices(CompanyScope scope, Long user, List<Plan> plans, Map<String, Long> idByCode) {
		List<Long> productIds = new ArrayList<>();
		List<Long> levelIds = new ArrayList<>();
		List<BigDecimal> values = new ArrayList<>();
		for (Plan plan : plans) {
			plan.prices().forEach((levelId, price) -> {
				productIds.add(idByCode.get(plan.code()));
				levelIds.add(levelId);
				values.add(price);
			});
		}
		if (productIds.isEmpty()) {
			return;
		}
		jdbc.sql("""
				INSERT INTO product_price (tenant_id, company_id, product_id, price_level_id, packaging_id, price_ht,
				                           created_by, updated_by)
				SELECT :tenant, :company, r.product_id, r.level_id, NULL, r.price, :user, :user
				  FROM unnest(:products, :levels, :prices) AS r(product_id, level_id, price)
				ON CONFLICT ON CONSTRAINT product_price_product_id_price_level_id_packaging_id_key
				DO UPDATE SET price_ht = EXCLUDED.price_ht, updated_at = now(), updated_by = EXCLUDED.updated_by
				 WHERE product_price.price_ht IS DISTINCT FROM EXCLUDED.price_ht""")
			.param("tenant", scope.tenantId().value())
			.param("company", scope.companyId())
			.param("user", user, java.sql.Types.BIGINT)
			.param("products", SqlArrays.bigint(productIds))
			.param("levels", SqlArrays.bigint(levelIds))
			.param("prices", SqlArrays.numeric(values))
			.update();
	}

	/** The row's packaging: a new one, or the existing one (same name) with its quantity / barcode taken. */
	private void writePackagings(CompanyScope scope, Long user, List<Plan> plans, Map<String, Long> idByCode) {
		List<Plan> created = plans.stream().filter(p -> p.packName() != null && p.existingPackagingId() == null).toList();
		if (!created.isEmpty()) {
			jdbc.sql("""
					INSERT INTO product_packaging (tenant_id, company_id, product_id, name, qty_per_package, barcode,
					                               created_by, updated_by)
					SELECT :tenant, :company, r.product_id, r.name, r.qty, r.barcode, :user, :user
					  FROM unnest(:products, :names, :qtys, :barcodes) AS r(product_id, name, qty, barcode)""")
				.param("tenant", scope.tenantId().value())
				.param("company", scope.companyId())
				.param("user", user, java.sql.Types.BIGINT)
				.param("products", SqlArrays.bigint(created.stream().map(p -> idByCode.get(p.code())).toList()))
				.param("names", SqlArrays.text(created.stream().map(Plan::packName).toList()))
				.param("qtys", SqlArrays.numeric(created.stream().map(Plan::packQty).toList()))
				.param("barcodes", SqlArrays.text(created.stream().map(Plan::packBarcode).toList()))
				.update();
		}
		List<Plan> changed = plans.stream().filter(p -> p.packName() != null && p.existingPackagingId() != null).toList();
		if (!changed.isEmpty()) {
			jdbc.sql("""
					UPDATE product_packaging k
					   SET qty_per_package = COALESCE(r.qty, k.qty_per_package), barcode = COALESCE(r.barcode, k.barcode),
					       updated_at = now(), updated_by = :user
					  FROM unnest(:ids, :qtys, :barcodes) AS r(id, qty, barcode)
					 WHERE k.company_id = :company AND k.id = r.id""")
				.param("company", scope.companyId())
				.param("user", user, java.sql.Types.BIGINT)
				.param("ids", SqlArrays.bigint(changed.stream().map(Plan::existingPackagingId).toList()))
				.param("qtys", SqlArrays.numeric(changed.stream().map(Plan::packQty).toList()))
				.param("barcodes", SqlArrays.text(changed.stream().map(Plan::packBarcode).toList()))
				.update();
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
