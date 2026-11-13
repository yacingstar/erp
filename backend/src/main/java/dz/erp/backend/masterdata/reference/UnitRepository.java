package dz.erp.backend.masterdata.reference;

import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

public interface UnitRepository extends CompanyScopedRepository<Unit> {

	List<Unit> findByCompanyIdOrderByCodeAsc(long companyId);

	boolean existsByCompanyIdAndCode(long companyId, String code);

	boolean existsByCompanyIdAndCodeAndIdNot(long companyId, String code, long id);

}
