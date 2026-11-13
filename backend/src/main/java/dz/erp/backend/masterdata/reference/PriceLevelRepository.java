package dz.erp.backend.masterdata.reference;

import java.util.List;
import java.util.Optional;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

public interface PriceLevelRepository extends CompanyScopedRepository<PriceLevel> {

	List<PriceLevel> findByCompanyIdOrderBySortOrderAscNameAsc(long companyId);

	List<PriceLevel> findByCompanyIdAndActiveTrueOrderBySortOrderAscNameAsc(long companyId);

	Optional<PriceLevel> findByCompanyIdAndIsDefaultTrue(long companyId);

	boolean existsByCompanyIdAndNameIgnoreCase(long companyId, String name);

	boolean existsByCompanyIdAndNameIgnoreCaseAndIdNot(long companyId, String name, long id);

}
