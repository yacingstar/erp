package dz.erp.backend.payments.payment;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Lock;

interface PaymentRepository extends CompanyScopedRepository<Payment> {

	/**
	 * The payment, locked (SELECT ... FOR UPDATE) until the end of the transaction: two validations / cancels /
	 * allocations of the same payment run one after the other (the V10 allocation trigger locks it too).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<Payment> findForUpdateByIdAndCompanyId(long id, long companyId);

	/** Several payments locked, in id order (deposit of several cheques at once). */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	List<Payment> findForUpdateByCompanyIdAndIdInOrderByIdAsc(long companyId, Collection<Long> ids);

	/** Payments of the company among {@code ids} (numbers of the payments a refund pays back). */
	List<Payment> findByCompanyIdAndIdIn(long companyId, Collection<Long> ids);

	/** Drafts only (the service checks it). */
	void delete(Payment payment);

}
