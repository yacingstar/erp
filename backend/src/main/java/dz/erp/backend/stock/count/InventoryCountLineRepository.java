package dz.erp.backend.stock.count;

import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface InventoryCountLineRepository extends CompanyScopedRepository<InventoryCountLine> {

	List<InventoryCountLine> findByCompanyIdAndCountIdOrderByLineNoAsc(long companyId, long countId);

	/** Bulk DELETE of a draft's lines (runs at once, before the new lines' INSERTs: UNIQUE (count_id, line_no)). */
	@Modifying(flushAutomatically = true)
	@Query("delete from InventoryCountLine l where l.companyId = :companyId and l.countId = :countId")
	int deleteLines(@Param("companyId") long companyId, @Param("countId") long countId);

}
