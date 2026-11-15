package dz.erp.backend.payments.treasury;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Lock;

interface CashSessionRepository extends CompanyScopedRepository<CashSession> {

	Optional<CashSession> findByCompanyIdAndTreasuryAccountIdAndStatus(long companyId, long treasuryAccountId,
			String status);

	/** The session, locked (FOR UPDATE): closing waits for the movements being written in it, and runs once. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<CashSession> findForUpdateByIdAndCompanyId(long id, long companyId);

}
