package dz.erp.backend.masterdata.partner;

import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.Versions;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;
import dz.erp.backend.shared.web.PageResponse;

import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Suppliers. Same pattern as {@link CustomerService}, without price level / credit terms. */
@Service
@Transactional
public class SupplierService {

	/** Filters of the supplier list (all optional). */
	public record Filter(String q, ArchiveFilter status, String wilaya) {
	}

	private final SupplierRepository suppliers;

	SupplierService(SupplierRepository suppliers) {
		this.suppliers = suppliers;
	}

	@Transactional(readOnly = true)
	public PageResponse<PartnerDto.ListItem> list(Filter filter, Pageable pageable) {
		long companyId = CompanyScope.current().companyId();
		return PageResponse.of(
				suppliers.findAll(PartnerSearch.spec(companyId, filter.q(), filter.status(), filter.wilaya()), pageable),
				s -> new PartnerDto.ListItem(s.getId(), s.getCode(), s.getName(), s.getPhone(), s.getWilaya(), null,
						null, s.isActive()));
	}

	@Transactional(readOnly = true)
	public Supplier get(long id) {
		return find(id);
	}

	public Supplier create(PartnerFields fields) {
		CompanyScope scope = CompanyScope.current();
		if (suppliers.existsByCompanyIdAndCode(scope.companyId(), fields.code())) {
			throw Errors.duplicateCode(fields.code());
		}
		return suppliers.save(new Supplier(scope, fields));
	}

	/** PUT of the form: locked, {@code version} must be the current one (409 STALE_VERSION). */
	public Supplier update(long id, PartnerFields fields, Long version) {
		Supplier supplier = suppliers.findForUpdateByIdAndCompanyId(id, CompanyScope.current().companyId())
			.orElseThrow(Errors::notFound);
		Versions.check(supplier.getVersion(), version);
		if (suppliers.existsByCompanyIdAndCodeAndIdNot(supplier.getCompanyId(), fields.code(), id)) {
			throw Errors.duplicateCode(fields.code());
		}
		supplier.apply(fields);
		suppliers.flush();
		return supplier;
	}

	public Supplier archive(long id) {
		Supplier supplier = find(id);
		supplier.archive();
		return supplier;
	}

	public Supplier unarchive(long id) {
		Supplier supplier = find(id);
		supplier.unarchive();
		return supplier;
	}

	private Supplier find(long id) {
		return suppliers.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
