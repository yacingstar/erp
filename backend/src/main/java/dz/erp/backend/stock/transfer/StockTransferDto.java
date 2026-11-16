package dz.erp.backend.stock.transfer;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/stock/transfers. */
public final class StockTransferDto {

	/** Lines per document: a sane upper limit for one request. */
	static final int MAX_LINES = 500;

	private StockTransferDto() {
	}

	/**
	 * Create / update a DRAFT (PUT = the whole draft, lines included).
	 *
	 * @param docDate null = today (Algiers)
	 */
	public record Request(LocalDate docDate, @NotNull @Positive Long fromDepotId, @NotNull @Positive Long toDepotId,
			@Size(max = FieldLimits.NOTES) String notes,
			@NotNull @Size(max = MAX_LINES) List<@Valid @NotNull LineRequest> lines, Long version) {

		public Request {
			notes = Inputs.clean(notes);
		}

	}

	/**
	 * @param packagingId null = base unit
	 * @param lotId       an existing lot of the product: required for products tracked by lot / expiry
	 * @param quantity    in the packaging (or base unit)
	 */
	public record LineRequest(@NotNull @Positive Long productId, @Positive Long packagingId, @Positive Long lotId,
			@NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 3) BigDecimal quantity) {
	}

	public record CancelRequest(@NotBlank @Size(max = FieldLimits.TEXT) String reason) {

		public CancelRequest {
			reason = Inputs.clean(reason);
		}

	}

	public record ListItem(long id, String number, String status, LocalDate docDate, long fromDepotId,
			String fromDepotCode, long toDepotId, String toDepotCode, Instant createdAt) {
	}

	public record Detail(long id, String number, String status, LocalDate docDate, long fromDepotId,
			String fromDepotCode, long toDepotId, String toDepotCode, String notes, List<Line> lines,
			Instant validatedAt, Long validatedBy, Instant cancelledAt, Long cancelledBy, String cancelReason,
			Instant createdAt, Instant updatedAt, long version) {
	}

	public record Line(long id, int lineNo, long productId, String productCode, String productName, Long packagingId,
			String packagingName, Long lotId, String lotNumber, LocalDate expiryDate, BigDecimal quantity,
			BigDecimal qtyBase, String baseUnitCode) {
	}

}
