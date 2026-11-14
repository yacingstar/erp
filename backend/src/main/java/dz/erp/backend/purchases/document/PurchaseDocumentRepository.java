package dz.erp.backend.purchases.document;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Lock;

interface PurchaseDocumentRepository extends CompanyScopedRepository<PurchaseDocument> {

	/**
	 * The document, locked (SELECT ... FOR UPDATE) until the end of the transaction: two validations / cancels of the
	 * same document (or of documents using the same order / invoice) run one after the other, and the second one
	 * sees the first one's result (e.g. NOT_DRAFT).
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<PurchaseDocument> findForUpdateByIdAndCompanyId(long id, long companyId);

	List<PurchaseDocument> findByCompanyIdAndIdIn(long companyId, Collection<Long> ids);

	boolean existsByCompanyIdAndSupplierIdAndDocTypeAndSupplierInvoiceNumber(long companyId, long supplierId,
			String docType, String supplierInvoiceNumber);

	boolean existsByCompanyIdAndSupplierIdAndDocTypeAndSupplierInvoiceNumberAndIdNot(long companyId, long supplierId,
			String docType, String supplierInvoiceNumber, long id);

	boolean existsByCompanyIdAndSourceDocumentIdAndDocTypeAndStatus(long companyId, long sourceDocumentId,
			String docType, String status);

	/** Drafts only (the service checks it). */
	void delete(PurchaseDocument document);

}
