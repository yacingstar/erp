package dz.erp.backend.masterdata.reference;

import java.util.List;
import java.util.Optional;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

public interface TaxRateRepository extends CompanyScopedRepository<TaxRate> {

	List<TaxRate> findByCompanyIdOrderByCodeAsc(long companyId);

	Optional<TaxRate> findByCompanyIdAndCode(long companyId, String code);

	boolean existsByCompanyIdAndCode(long companyId, String code);

	boolean existsByCompanyIdAndCodeAndIdNot(long companyId, String code, long id);

}
