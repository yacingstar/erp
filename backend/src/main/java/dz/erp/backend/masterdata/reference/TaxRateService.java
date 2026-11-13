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

/**
 * TVA rates. The pattern of every small reference table:
 * <ol>
 *   <li>the company comes from {@link CompanyScope#current()}, never from the request;</li>
 *   <li>every lookup by id is {@code findByIdAndCompanyId}: a row of another company is NOT_FOUND;</li>
 *   <li>uniqueness is checked before writing (clear error), the database constraint stays as the last guard;</li>
 *   <li>archive instead of delete; refused (IN_USE) while active rows use it.</li>
 * </ol>
 * Lists are not paged: these tables hold a few dozen rows at most (they fill drop-down lists).
 */
@Service
@Transactional
public class TaxRateService {

	private final TaxRateRepository taxRates;

	private final ProductRepository products;

	TaxRateService(TaxRateRepository taxRates, ProductRepository products) {
		this.taxRates = taxRates;
		this.products = products;
	}

	@Transactional(readOnly = true)
	public List<TaxRate> list(ArchiveFilter status, String q) {
		long companyId = CompanyScope.current().companyId();
		return taxRates.findByCompanyIdOrderByCodeAsc(companyId).stream()
			.filter(t -> status.accepts(t.isActive()))
			.filter(t -> Specs.matches(q, t.getCode(), t.getName()))
			.toList();
	}

	@Transactional(readOnly = true)
	public TaxRate get(long id) {
		return find(id);
	}

	public TaxRate create(TaxRateDto.Request request) {
		CompanyScope scope = CompanyScope.current();
		if (taxRates.existsByCompanyIdAndCode(scope.companyId(), request.code())) {
			throw Errors.duplicateCode(request.code());
		}
		return taxRates.save(new TaxRate(scope, request.code(), request.name(), request.rate()));
	}

	public TaxRate update(long id, TaxRateDto.Request request) {
		TaxRate taxRate = find(id);
		if (taxRates.existsByCompanyIdAndCodeAndIdNot(taxRate.getCompanyId(), request.code(), id)) {
			throw Errors.duplicateCode(request.code());
		}
		taxRate.change(request.code(), request.name(), request.rate());
		return taxRate;                               // JPA writes the change at commit (dirty checking)
	}

	public TaxRate archive(long id) {
		TaxRate taxRate = find(id);
		long used = products.countByCompanyIdAndTaxRateIdAndActiveTrue(taxRate.getCompanyId(), id);
		if (used > 0) {
			throw Errors.inUse(Map.of("products", used));
		}
		taxRate.archive();
		return taxRate;
	}

	public TaxRate unarchive(long id) {
		TaxRate taxRate = find(id);
		taxRate.unarchive();
		return taxRate;
	}

	/**
	 * For other services: the id given for {@code field} must be a TVA rate of this company, and active unless it
	 * is the value the row already had ({@code currentId}). Otherwise 400 INVALID_REFERENCE.
	 */
	@Transactional(readOnly = true)
	public TaxRate requireUsable(Long id, Long currentId, String field) {
		TaxRate taxRate = taxRates.findByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(() -> Errors.invalidReference(field, id));
		if (!taxRate.isActive() && !Objects.equals(id, currentId)) {
			throw Errors.invalidReference(field, id);
		}
		return taxRate;
	}

	private TaxRate find(long id) {
		return taxRates.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
