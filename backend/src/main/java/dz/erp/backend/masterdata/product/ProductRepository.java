package dz.erp.backend.masterdata.product;

import java.util.List;
import java.util.Optional;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

public interface ProductRepository extends CompanyScopedRepository<Product> {

	/** id, code and barcode only (the import loads them for the whole company at once). */
	record Key(long id, String code, String barcode) {
	}

	boolean existsByCompanyIdAndCode(long companyId, String code);

	boolean existsByCompanyIdAndCodeAndIdNot(long companyId, String code, long id);

	Optional<Product> findByCompanyIdAndBarcode(long companyId, String barcode);

	List<Product> findByCompanyIdAndCodeIgnoreCaseAndActiveTrue(long companyId, String code);

	List<Product> findByCompanyIdAndBarcodeAndActiveTrue(long companyId, String barcode);

	List<Product> findByCompanyIdAndIdIn(long companyId, List<Long> ids);

	/** DTO projection: Spring Data selects only the 3 columns of {@link Key}. */
	List<Key> findKeysByCompanyId(long companyId);

	// ---------- "is it still used?" counts for the reference tables ----------

	long countByCompanyIdAndTaxRateIdAndActiveTrue(long companyId, long taxRateId);

	long countByCompanyIdAndBaseUnitIdAndActiveTrue(long companyId, long baseUnitId);

	long countByCompanyIdAndFamilyIdAndActiveTrue(long companyId, long familyId);

}
