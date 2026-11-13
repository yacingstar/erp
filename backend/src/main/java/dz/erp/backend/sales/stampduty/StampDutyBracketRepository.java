package dz.erp.backend.sales.stampduty;

import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

interface StampDutyBracketRepository extends CompanyScopedRepository<StampDutyBracket> {

	List<StampDutyBracket> findByCompanyIdOrderByValidFromDescAmountFromAsc(long companyId);

}
