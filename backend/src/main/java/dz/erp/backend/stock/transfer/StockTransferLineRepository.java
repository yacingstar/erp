package dz.erp.backend.stock.transfer;

import java.util.Collection;
import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface StockTransferLineRepository extends CompanyScopedRepository<StockTransferLine> {

	List<StockTransferLine> findByCompanyIdAndTransferIdOrderByLineNoAsc(long companyId, long transferId);

	List<StockTransferLine> findByCompanyIdAndIdIn(long companyId, Collection<Long> ids);

	/**
	 * Removes the lines of a DRAFT (replaced at every save, or with the draft). A bulk DELETE runs at once: Hibernate
	 * would otherwise run the new lines' INSERTs before the old lines' DELETEs and hit UNIQUE (transfer_id, line_no).
	 */
	@Modifying(flushAutomatically = true)
	@Query("delete from StockTransferLine l where l.companyId = :companyId and l.transferId = :transferId")
	int deleteLines(@Param("companyId") long companyId, @Param("transferId") long transferId);

}
