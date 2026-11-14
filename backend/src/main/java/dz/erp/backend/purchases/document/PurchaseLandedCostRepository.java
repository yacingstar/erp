package dz.erp.backend.purchases.document;

import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PurchaseLandedCostRepository extends CompanyScopedRepository<PurchaseLandedCost> {

	List<PurchaseLandedCost> findByCompanyIdAndDocumentIdOrderByIdAsc(long companyId, long documentId);

	void delete(PurchaseLandedCost cost);

	@Modifying(flushAutomatically = true)
	@Query("delete from PurchaseLandedCost c where c.companyId = :companyId and c.documentId = :documentId")
	int deleteAllOf(@Param("companyId") long companyId, @Param("documentId") long documentId);

}
