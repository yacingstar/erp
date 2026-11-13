package dz.erp.backend.masterdata.partner;

import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

public interface CustomerRepository extends CompanyScopedRepository<Customer> {

	/** id + code only (the import loads them for the whole company at once). */
	record Key(long id, String code) {
	}

	boolean existsByCompanyIdAndCode(long companyId, String code);

	boolean existsByCompanyIdAndCodeAndIdNot(long companyId, String code, long id);

	long countByCompanyIdAndPriceLevelIdAndActiveTrue(long companyId, long priceLevelId);

	List<Key> findKeysByCompanyId(long companyId);

}
