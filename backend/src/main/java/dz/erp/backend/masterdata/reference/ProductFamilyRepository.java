package dz.erp.backend.masterdata.reference;

import java.util.List;
import java.util.Optional;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

public interface ProductFamilyRepository extends CompanyScopedRepository<ProductFamily> {

	List<ProductFamily> findByCompanyIdOrderByNameAsc(long companyId);

	Optional<ProductFamily> findFirstByCompanyIdAndNameIgnoreCase(long companyId, String name);

	boolean existsByCompanyIdAndNameIgnoreCase(long companyId, String name);

	boolean existsByCompanyIdAndNameIgnoreCaseAndIdNot(long companyId, String name, long id);

	long countByCompanyIdAndParentIdAndActiveTrue(long companyId, long parentId);

}
