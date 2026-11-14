package dz.erp.backend.sales.document;

import java.util.Collection;
import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SalesDocumentLineRepository extends CompanyScopedRepository<SalesDocumentLine> {

	List<SalesDocumentLine> findByCompanyIdAndDocumentIdOrderByLineNoAsc(long companyId, long documentId);

	List<SalesDocumentLine> findByCompanyIdAndIdIn(long companyId, Collection<Long> ids);

	/**
	 * Removes the lines of a DRAFT (replaced at every save, split at validation, or deleted with the draft). A bulk
	 * DELETE runs at once: Hibernate would otherwise run the new lines' INSERTs before the old lines' DELETEs and hit
	 * UNIQUE (document_id, line_no).
	 */
	@Modifying(flushAutomatically = true)
	@Query("delete from SalesDocumentLine l where l.companyId = :companyId and l.documentId = :documentId")
	int deleteLines(@Param("companyId") long companyId, @Param("documentId") long documentId);

}
