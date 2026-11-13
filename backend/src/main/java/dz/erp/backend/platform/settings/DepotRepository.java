package dz.erp.backend.platform.settings;

import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

interface DepotRepository extends CompanyScopedRepository<Depot> {

	List<Depot> findByCompanyIdOrderByCodeAsc(long companyId);

	long countByCompanyIdAndActiveTrue(long companyId);

	boolean existsByCompanyIdAndCode(long companyId, String code);

	boolean existsByCompanyIdAndCodeAndIdNot(long companyId, String code, long id);

}
