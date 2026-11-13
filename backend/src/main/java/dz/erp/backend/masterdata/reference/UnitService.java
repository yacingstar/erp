package dz.erp.backend.masterdata.reference;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import dz.erp.backend.masterdata.product.ProductRepository;
import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.Specs;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Units of measure. Same pattern as {@link TaxRateService}. */
@Service
@Transactional
public class UnitService {

	private final UnitRepository units;

	private final ProductRepository products;

	UnitService(UnitRepository units, ProductRepository products) {
		this.units = units;
		this.products = products;
	}

	@Transactional(readOnly = true)
	public List<Unit> list(ArchiveFilter status, String q) {
		return units.findByCompanyIdOrderByCodeAsc(CompanyScope.current().companyId()).stream()
			.filter(u -> status.accepts(u.isActive()))
			.filter(u -> Specs.matches(q, u.getCode(), u.getNameFr(), u.getNameAr()))
			.toList();
	}

	@Transactional(readOnly = true)
	public Unit get(long id) {
		return find(id);
	}

	public Unit create(UnitDto.Request request) {
		CompanyScope scope = CompanyScope.current();
		if (units.existsByCompanyIdAndCode(scope.companyId(), request.code())) {
			throw Errors.duplicateCode(request.code());
		}
		return units.save(new Unit(scope, request.code(), request.nameFr(), request.nameAr()));
	}

	public Unit update(long id, UnitDto.Request request) {
		Unit unit = find(id);
		if (units.existsByCompanyIdAndCodeAndIdNot(unit.getCompanyId(), request.code(), id)) {
			throw Errors.duplicateCode(request.code());
		}
		unit.change(request.code(), request.nameFr(), request.nameAr());
		return unit;
	}

	public Unit archive(long id) {
		Unit unit = find(id);
		long used = products.countByCompanyIdAndBaseUnitIdAndActiveTrue(unit.getCompanyId(), id);
		if (used > 0) {
			throw Errors.inUse(Map.of("products", used));
		}
		unit.archive();
		return unit;
	}

	public Unit unarchive(long id) {
		Unit unit = find(id);
		unit.unarchive();
		return unit;
	}

	/** Same rule as {@link TaxRateService#requireUsable}. */
	@Transactional(readOnly = true)
	public Unit requireUsable(Long id, Long currentId, String field) {
		Unit unit = units.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(() -> Errors.invalidReference(field, id));
		if (!unit.isActive() && !Objects.equals(id, currentId)) {
			throw Errors.invalidReference(field, id);
		}
		return unit;
	}

	private Unit find(long id) {
		return units.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
