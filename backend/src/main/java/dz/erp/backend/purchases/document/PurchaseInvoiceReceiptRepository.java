package dz.erp.backend.purchases.document;

import java.util.Collection;
import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface PurchaseInvoiceReceiptRepository extends CompanyScopedRepository<PurchaseInvoiceReceipt> {

	List<PurchaseInvoiceReceipt> findByCompanyIdAndInvoiceIdOrderByReceiptIdAsc(long companyId, long invoiceId);

	List<PurchaseInvoiceReceipt> findByCompanyIdAndReceiptIdIn(long companyId, Collection<Long> receiptIds);

	@Modifying(flushAutomatically = true)
	@Query("delete from PurchaseInvoiceReceipt r where r.companyId = :companyId and r.invoiceId = :invoiceId")
	int deleteAllOf(@Param("companyId") long companyId, @Param("invoiceId") long invoiceId);

}
