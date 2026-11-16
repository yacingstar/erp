package dz.erp.backend.masterdata.product;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/**
 * JSON shapes of /api/masterdata/products.
 * <p>
 * Two response sizes: {@link ListItem} for lists (small, one line of a table) and {@link Detail} for one product
 * (everything + packagings). {@code costPrice} is null, and therefore ABSENT from the JSON
 * ({@code @JsonInclude(NON_NULL)}), unless the user has masterdata.cost.view. There is no cost price in the
 * requests: it is never writable through the API.
 */
public final class ProductDto {

	private ProductDto() {
	}

	public record Request(@NotBlank @Size(max = FieldLimits.CODE) String code,
			@Size(max = FieldLimits.BARCODE) String barcode, @NotBlank @Size(max = FieldLimits.NAME) String nameFr,
			@Size(max = FieldLimits.NAME) String nameAr, @Positive Long familyId, @NotNull @Positive Long baseUnitId,
			@NotNull @Positive Long taxRateId, @PositiveOrZero @Digits(integer = 15, fraction = 3) BigDecimal minStock,
			Boolean trackLots, Boolean trackExpiry, @Size(max = FieldLimits.NOTES) String notes, Long version) {

		public Request {
			code = Inputs.clean(code);
			barcode = Inputs.clean(barcode);
			nameFr = Inputs.clean(nameFr);
			nameAr = Inputs.clean(nameAr);
			notes = Inputs.clean(notes);
		}

		ProductData toData() {
			return new ProductData(code, barcode, nameFr, nameAr, familyId, baseUnitId, taxRateId, minStock,
					Boolean.TRUE.equals(trackLots), Boolean.TRUE.equals(trackExpiry), notes);
		}

	}

	public record PackagingRequest(@NotBlank @Size(max = FieldLimits.NAME) String name,
			@NotNull @Positive @Digits(integer = 15, fraction = 3) BigDecimal qtyPerPackage,
			@Size(max = FieldLimits.BARCODE) String barcode) {

		public PackagingRequest {
			name = Inputs.clean(name);
			barcode = Inputs.clean(barcode);
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ListItem(long id, String code, String barcode, String nameFr, String nameAr, Long familyId,
			String familyName, long baseUnitId, String baseUnitCode, long taxRateId, BigDecimal taxRate,
			boolean active, BigDecimal costPrice) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Detail(long id, String code, String barcode, String nameFr, String nameAr, Long familyId,
			String familyName, long baseUnitId, String baseUnitCode, long taxRateId, String taxRateCode,
			BigDecimal taxRate, BigDecimal minStock, boolean trackLots, boolean trackExpiry, String notes,
			boolean active, BigDecimal costPrice, List<Packaging> packagings, Instant createdAt, Instant updatedAt,
			long version) {
	}

	public record Packaging(long id, String name, BigDecimal qtyPerPackage, String barcode, boolean active) {

		static Packaging of(ProductPackaging p) {
			return new Packaging(p.getId(), p.getName(), p.getQtyPerPackage(), p.getBarcode(), p.isActive());
		}

	}

	// ---------- price grid ----------

	/**
	 * PUT body: the cells of the grid. {@code priceHt} null = no price for that cell (removed). {@code version} = the
	 * product's version read with the grid (optimistic locking, 409 STALE_VERSION).
	 */
	public record PricesRequest(@NotNull @Size(max = 1000) List<@Valid @NotNull PriceCell> prices, Long version) {
	}

	/** @param packagingId null = price per base unit */
	public record PriceCell(@NotNull @Positive Long priceLevelId, @Positive Long packagingId,
			@DecimalMin("0") @Digits(integer = 14, fraction = 4) BigDecimal priceHt) {
	}

	/**
	 * GET answer: all active levels x (base unit + each active packaging).
	 *
	 * @param rows the base unit first (packagingId null, qtyPerPackage 1), then the packagings
	 */
	public record PriceGrid(long productId, List<PriceLevelColumn> levels, List<PriceRow> rows, long version) {
	}

	public record PriceLevelColumn(long id, String name, boolean isDefault) {
	}

	public record PriceRow(Long packagingId, String name, BigDecimal qtyPerPackage, List<PriceValue> prices) {
	}

	/**
	 * @param priceHt          the stored price, null if none
	 * @param effectivePriceHt the price a document line would use: the stored one, or for a packaging without its
	 *                         own price the base price x qtyPerPackage; null if there is no base price either
	 */
	public record PriceValue(long priceLevelId, BigDecimal priceHt, BigDecimal effectivePriceHt) {
	}

	// ---------- lookup for document lines ----------

	/**
	 * One hit of GET /products/lookup.
	 *
	 * @param matchedBy   CODE, BARCODE, PACKAGING_BARCODE or NAME
	 * @param packaging   the packaging whose barcode was scanned (null otherwise: the line is in the base unit)
	 * @param unitPriceHt price for {@code priceLevelId}, per packaging if {@code packaging} is set, else per base
	 *                    unit; null when no price is set
	 * @param priceSource PACKAGING_PRICE, BASE_PRICE_X_QTY, BASE_PRICE or NONE
	 */
	public record LookupResult(long productId, String code, String barcode, String nameFr, String nameAr,
			long baseUnitId, String baseUnitCode, long taxRateId, BigDecimal taxRate, String matchedBy,
			Packaging packaging, long priceLevelId, BigDecimal unitPriceHt, String priceSource) {
	}

}
