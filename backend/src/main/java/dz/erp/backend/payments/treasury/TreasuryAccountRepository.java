package dz.erp.backend.payments.treasury;

import java.util.Collection;
import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

interface TreasuryAccountRepository extends CompanyScopedRepository<TreasuryAccount> {

	boolean existsByCompanyIdAndCode(long companyId, String code);

	boolean existsByCompanyIdAndCodeAndIdNot(long companyId, String code, long id);

	List<TreasuryAccount> findByCompanyIdAndIdIn(long companyId, Collection<Long> ids);

	List<TreasuryAccount> findByCompanyIdAndKindAndDepotIdAndActiveTrueOrderByIdAsc(long companyId, String kind,
			long depotId);

	List<TreasuryAccount> findByCompanyIdAndKindInAndActiveTrueOrderByIdAsc(long companyId, Collection<String> kinds);

}
