package dz.erp.backend.stock.transfer;

import java.util.Optional;

import jakarta.persistence.LockModeType;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Lock;

interface StockTransferRepository extends CompanyScopedRepository<StockTransfer> {

	/** The row locked (SELECT ... FOR UPDATE) until the end of the transaction: validations / cancels run one at a time. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<StockTransfer> findForUpdateByIdAndCompanyId(long id, long companyId);

	/** Drafts only (the service checks it). */
	void delete(StockTransfer transfer);

}
