package dz.erp.backend.purchases.document;

import java.util.Collection;
import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PurchaseDocumentLineRepository extends CompanyScopedRepository<PurchaseDocumentLine> {

	List<PurchaseDocumentLine> findByCompanyIdAndDocumentIdOrderByLineNoAsc(long companyId, long documentId);

	List<PurchaseDocumentLine> findByCompanyIdAndDocumentIdInOrderByDocumentIdAscLineNoAsc(long companyId,
			Collection<Long> documentIds);

	List<PurchaseDocumentLine> findByCompanyIdAndIdIn(long companyId, Collection<Long> ids);

	/**
	 * Removes the lines of a DRAFT (replaced at every save, or with the draft). A bulk DELETE runs at once: Hibernate
	 * would otherwise run the new lines' INSERTs before the old lines' DELETEs and hit UNIQUE (document_id, line_no).
	 */
	@Modifying(flushAutomatically = true)
	@Query("delete from PurchaseDocumentLine l where l.companyId = :companyId and l.documentId = :documentId")
	int deleteLines(@Param("companyId") long companyId, @Param("documentId") long documentId);

}
