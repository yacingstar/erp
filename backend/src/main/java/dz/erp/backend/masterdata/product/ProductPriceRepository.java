package dz.erp.backend.masterdata.product;

import java.util.List;

import dz.erp.backend.shared.persistence.CompanyScopedRepository;

public interface ProductPriceRepository extends CompanyScopedRepository<ProductPrice> {

	List<ProductPrice> findByCompanyIdAndProductId(long companyId, long productId);

	List<ProductPrice> findByCompanyIdAndProductIdAndPriceLevelId(long companyId, long productId, long priceLevelId);

	/** A price cell is removed by deleting its row (see {@link ProductPrice}). */
	void delete(ProductPrice price);

}
