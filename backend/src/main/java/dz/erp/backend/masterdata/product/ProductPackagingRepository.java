package dz.erp.backend.masterdata.product;

import java.util.List;
import java.util.Optional;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

public interface ProductPackagingRepository extends CompanyScopedRepository<ProductPackaging> {

	/** id, product and barcode only (the import loads them for the whole company at once). */
	record Key(long id, long productId, String name, String barcode) {
	}

	List<ProductPackaging> findByCompanyIdAndProductIdOrderByNameAscIdAsc(long companyId, long productId);

	Optional<ProductPackaging> findByCompanyIdAndBarcode(long companyId, String barcode);

	List<ProductPackaging> findByCompanyIdAndBarcodeAndActiveTrue(long companyId, String barcode);

	boolean existsByCompanyIdAndProductIdAndNameIgnoreCase(long companyId, long productId, String name);

	boolean existsByCompanyIdAndProductIdAndNameIgnoreCaseAndIdNot(long companyId, long productId, String name,
			long id);

	/** DTO projection: Spring Data selects only the 4 columns of {@link Key}. */
	List<Key> findKeysByCompanyId(long companyId);

}
