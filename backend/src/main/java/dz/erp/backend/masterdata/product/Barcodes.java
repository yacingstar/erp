package dz.erp.backend.masterdata.product;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import dz.erp.backend.shared.persistence.CompanyLocks;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * "A barcode is unique per company across products AND packagings."
 * <p>
 * The database only has one unique index per table (product.barcode, product_packaging.barcode); it can't see that
 * a packaging uses the barcode of a product. So the app checks both tables, under a per-company lock: two users
 * saving the same barcode at the same moment (one on a product, one on a packaging) run one after the other, and
 * the second one sees the first one's row.
 */
@Component
public class Barcodes {

	private static final String LOCK = "barcode";

	/** Who uses a barcode: a product, or a packaging (of {@code productId}). */
	public record Owner(long productId, Long packagingId) {
	}

	private final ProductRepository products;

	private final ProductPackagingRepository packagings;

	private final CompanyLocks locks;

	Barcodes(ProductRepository products, ProductPackagingRepository packagings, CompanyLocks locks) {
		this.products = products;
		this.packagings = packagings;
		this.locks = locks;
	}

	/** Call before checking and writing barcodes, in the same transaction. */
	@Transactional(propagation = Propagation.MANDATORY)
	public void lock(long companyId) {
		locks.lock(LOCK, companyId);
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public Optional<Owner> owner(long companyId, String barcode) {
		Optional<Owner> product = products.findByCompanyIdAndBarcode(companyId, barcode)
			.map(p -> new Owner(p.getId(), null));
		if (product.isPresent()) {
			return product;
		}
		return packagings.findByCompanyIdAndBarcode(companyId, barcode)
			.map(pk -> new Owner(pk.getProductId(), pk.getId()));
	}

	/**
	 * Locks, then refuses (409 DUPLICATE_BARCODE) if another product or packaging uses {@code barcode}.
	 * {@code self} = the row being saved (null when creating), which may of course keep its own barcode.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public void requireFree(long companyId, String barcode, Owner self) {
		if (barcode == null) {
			return;
		}
		lock(companyId);
		owner(companyId, barcode).filter(owner -> !owner.equals(self)).ifPresent(owner -> {
			throw duplicate(barcode, owner);
		});
	}

	public static RuntimeException duplicate(String barcode, Owner owner) {
		Map<String, Object> details = new LinkedHashMap<>();
		details.put("field", "barcode");
		details.put("value", barcode);
		details.put("usedByProductId", owner.productId());
		if (owner.packagingId() != null) {
			details.put("usedByPackagingId", owner.packagingId());
		}
		return Errors.conflict("DUPLICATE_BARCODE", "Ce code-barres est déjà utilisé.", details);
	}

}
