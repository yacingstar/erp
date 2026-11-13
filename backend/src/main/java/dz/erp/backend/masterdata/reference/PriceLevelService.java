package dz.erp.backend.masterdata.reference;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import dz.erp.backend.masterdata.partner.CustomerRepository;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.CompanyLocks;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Price levels. On top of the {@link TaxRateService} pattern: EXACTLY one default level per company.
 * <ul>
 *   <li>making a level the default unsets the previous one, in the same transaction (DB: partial unique index
 *       "at most one default"; the app guarantees "at least one");</li>
 *   <li>the default can't be un-defaulted directly (DEFAULT_LEVEL_REQUIRED) nor archived
 *       (CANNOT_ARCHIVE_DEFAULT), and an archived level can't become the default;</li>
 *   <li>archive: IN_USE while active customers use the level.</li>
 * </ul>
 * Prices of an archived level stay in product_price, they are just no longer shown or used.
 */
@Service
@Transactional
public class PriceLevelService {

	private static final String DEFAULT_LOCK = "price_level_default";

	private final PriceLevelRepository levels;

	private final CustomerRepository customers;

	private final CompanyLocks locks;

	PriceLevelService(PriceLevelRepository levels, CustomerRepository customers, CompanyLocks locks) {
		this.levels = levels;
		this.customers = customers;
		this.locks = locks;
	}

	@Transactional(readOnly = true)
	public List<PriceLevel> list(ArchiveFilter status, String q) {
		return levels.findByCompanyIdOrderBySortOrderAscNameAsc(CompanyScope.current().companyId()).stream()
			.filter(l -> status.accepts(l.isActive()))
			.filter(l -> Specs.matches(q, l.getName()))
			.toList();
	}

	/** Active levels in display order (columns of the price grid, of the import template...). */
	@Transactional(readOnly = true)
	public List<PriceLevel> activeLevels() {
		return levels.findByCompanyIdAndActiveTrueOrderBySortOrderAscNameAsc(CompanyScope.current().companyId());
	}

	@Transactional(readOnly = true)
	public PriceLevel get(long id) {
		return find(id);
	}

	public PriceLevel create(PriceLevelDto.Request request) {
		CompanyScope scope = CompanyScope.current();
		if (levels.existsByCompanyIdAndNameIgnoreCase(scope.companyId(), request.name())) {
			throw Errors.duplicateName(request.name());
		}
		PriceLevel level = levels.save(new PriceLevel(scope, request.name(), request.sortOrderOrZero()));
		if (request.wantsDefault()) {
			makeDefault(level);
		}
		return level;
	}

	public PriceLevel update(long id, PriceLevelDto.Request request) {
		PriceLevel level = find(id);
		if (levels.existsByCompanyIdAndNameIgnoreCaseAndIdNot(level.getCompanyId(), request.name(), id)) {
			throw Errors.duplicateName(request.name());
		}
		if (level.isDefault() && Boolean.FALSE.equals(request.isDefault())) {
			throw Errors.badRequest("DEFAULT_LEVEL_REQUIRED",
					"Il faut toujours un niveau par défaut : choisissez-en un autre comme défaut.", Map.of());
		}
		level.change(request.name(), request.sortOrderOrZero());
		if (request.wantsDefault() && !level.isDefault()) {
			if (!level.isActive()) {
				throw Errors.badRequest("LEVEL_ARCHIVED", "Un niveau archivé ne peut pas être le niveau par défaut.",
						Map.of());
			}
			makeDefault(level);
		}
		return level;
	}

	public PriceLevel archive(long id) {
		PriceLevel level = find(id);
		if (level.isDefault()) {
			throw Errors.conflict("CANNOT_ARCHIVE_DEFAULT", "Le niveau de prix par défaut ne peut pas être archivé.");
		}
		long used = customers.countByCompanyIdAndPriceLevelIdAndActiveTrue(level.getCompanyId(), id);
		if (used > 0) {
			throw Errors.inUse(Map.of("customers", used));
		}
		level.archive();
		return level;
	}

	public PriceLevel unarchive(long id) {
		PriceLevel level = find(id);
		level.unarchive();
		return level;
	}

	/** The company's default level (always exists: the app keeps exactly one). */
	@Transactional(readOnly = true)
	public PriceLevel defaultLevel() {
		return levels.findByCompanyIdAndIsDefaultTrue(CompanyScope.current().companyId())
			.orElseThrow(() -> new IllegalStateException("company without a default price level"));
	}

	/** Same rule as {@link TaxRateService#requireUsable}. */
	@Transactional(readOnly = true)
	public PriceLevel requireUsable(Long id, Long currentId, String field) {
		PriceLevel level = levels.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(() -> Errors.invalidReference(field, id));
		if (!level.isActive() && !Objects.equals(id, currentId)) {
			throw Errors.invalidReference(field, id);
		}
		return level;
	}

	/**
	 * The old default is unset and FLUSHED before the new one is set: otherwise Hibernate could send the two
	 * UPDATEs in any order and briefly have two defaults (refused by the unique index). The lock makes two
	 * concurrent "make default" run one after the other.
	 */
	private void makeDefault(PriceLevel level) {
		locks.lock(DEFAULT_LOCK, level.getCompanyId());
		levels.findByCompanyIdAndIsDefaultTrue(level.getCompanyId())
			.filter(old -> !old.getId().equals(level.getId()))
			.ifPresent(old -> {
				old.markDefault(false);
				levels.saveAndFlush(old);
			});
		level.markDefault(true);
		levels.saveAndFlush(level);
	}

	private PriceLevel find(long id) {
		return levels.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
