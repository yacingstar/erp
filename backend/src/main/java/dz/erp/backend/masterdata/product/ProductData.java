package dz.erp.backend.masterdata.product;

import java.math.BigDecimal;

/**
 * The editable fields of a product, already cleaned (trimmed, empty = null). Built from the API request or from an
 * import row, so both go through the same {@link ProductService} rules. There is no cost price here on purpose.
 */
public record ProductData(String code, String barcode, String nameFr, String nameAr, Long familyId, Long baseUnitId,
		Long taxRateId, BigDecimal minStock, boolean trackLots, boolean trackExpiry, String notes) {
}
