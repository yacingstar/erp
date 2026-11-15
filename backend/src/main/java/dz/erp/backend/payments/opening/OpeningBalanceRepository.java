package dz.erp.backend.payments.opening;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Lock;

interface OpeningBalanceRepository extends CompanyScopedRepository<OpeningBalance> {

	Optional<OpeningBalance> findByCompanyIdAndCustomerId(long companyId, long customerId);

	Optional<OpeningBalance> findByCompanyIdAndSupplierId(long companyId, long supplierId);

	/** Locked (FOR UPDATE): an allocation to it, or a change of its amount, run one after the other. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<OpeningBalance> findForUpdateByIdAndCompanyId(long id, long companyId);

	void delete(OpeningBalance balance);

}
