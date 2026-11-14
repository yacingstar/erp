package dz.erp.backend.sales.document;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Lock;

interface SalesDocumentRepository extends CompanyScopedRepository<SalesDocument> {

	/**
	 * The document, locked (SELECT ... FOR UPDATE) until the end of the transaction: two validations / cancels of the
	 * same document (or of documents using the same source) run one after the other, and the second one sees the
	 * first one's result (e.g. NOT_DRAFT).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<SalesDocument> findForUpdateByIdAndCompanyId(long id, long companyId);

	List<SalesDocument> findByCompanyIdAndIdIn(long companyId, Collection<Long> ids);

	/** Documents converted from / correcting this one (a proforma's deliveries and invoices, an invoice's credit notes). */
	List<SalesDocument> findByCompanyIdAndSourceDocumentIdOrderByIdAsc(long companyId, long sourceDocumentId);

	/** Drafts only (the service checks it). */
	void delete(SalesDocument document);

}
