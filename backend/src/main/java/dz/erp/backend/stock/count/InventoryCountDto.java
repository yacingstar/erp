package dz.erp.backend.stock.count;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/stock/counts. Quantities are in the product BASE unit. */
public final class InventoryCountDto {

	static final int MAX_LINES = 2000;

	private InventoryCountDto() {
	}

	/**
	 * Create / update a DRAFT (PUT = the whole draft, lines included).
	 *
	 * @param kind    INITIAL (opening stock, needs masterdata.cost.view) or COUNT
	 * @param docDate null = today (Algiers)
	 */
	public record Request(@NotNull @Pattern(regexp = "INITIAL|COUNT") String kind, LocalDate docDate,
			@NotNull @Positive Long depotId, @Size(max = FieldLimits.NOTES) String notes,
			@NotNull @Size(max = MAX_LINES) List<@Valid @NotNull LineRequest> lines, Long version) {

		public Request {
			notes = Inputs.clean(notes);
		}

	}

	/**
	 * @param lotNumber  required for products tracked by lot / expiry (created if new, like a reception)
	 * @param countedQty quantity found, base unit, >= 0
	 * @param unitCost   INITIAL only (required there): opening cost per base unit; ignored for COUNT
	 */
	public record LineRequest(@NotNull @Positive Long productId, @Size(max = FieldLimits.CODE) String lotNumber,
			LocalDate expiryDate,
			@NotNull @DecimalMin("0") @Digits(integer = 15, fraction = 3) BigDecimal countedQty,
			@DecimalMin("0") @Digits(integer = 14, fraction = 4) BigDecimal unitCost,
			@Size(max = FieldLimits.TEXT) String reason) {

		public LineRequest {
			lotNumber = Inputs.clean(lotNumber);
			reason = Inputs.clean(reason);
		}

	}

	public record ListItem(long id, String kind, String number, String status, LocalDate docDate, long depotId,
			String depotCode, Instant createdAt) {
	}

	public record Detail(long id, String kind, String number, String status, LocalDate docDate, long depotId,
			String depotCode, String notes, List<Line> lines, Instant validatedAt, Long validatedBy, Instant createdAt,
			Instant updatedAt, long version) {
	}

	/**
	 * @param expectedQty system quantity frozen at validation (0 before, and always 0 for INITIAL)
	 * @param difference  counted - expected
	 * @param unitCost    only with masterdata.cost.view
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Line(long id, int lineNo, long productId, String productCode, String productName,
			String baseUnitCode, Long lotId, String lotNumber, LocalDate expiryDate, BigDecimal expectedQty,
			BigDecimal countedQty, BigDecimal difference, BigDecimal unitCost, String reason) {
	}

}
