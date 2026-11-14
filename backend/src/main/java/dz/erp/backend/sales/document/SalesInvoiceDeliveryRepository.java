package dz.erp.backend.sales.document;

import java.util.Collection;
import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface SalesInvoiceDeliveryRepository extends CompanyScopedRepository<SalesInvoiceDelivery> {

	List<SalesInvoiceDelivery> findByCompanyIdAndInvoiceIdOrderByDeliveryIdAsc(long companyId, long invoiceId);

	List<SalesInvoiceDelivery> findByCompanyIdAndDeliveryIdIn(long companyId, Collection<Long> deliveryIds);

	@Modifying(flushAutomatically = true)
	@Query("delete from SalesInvoiceDelivery l where l.companyId = :companyId and l.invoiceId = :invoiceId")
	int deleteAllOf(@Param("companyId") long companyId, @Param("invoiceId") long invoiceId);

}
