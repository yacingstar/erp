package dz.erp.backend.payments.opening;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import dz.erp.backend.shared.web.FieldLimits;
import dz.erp.backend.shared.web.Inputs;

/** JSON shapes of /api/payments/opening-balances. */
public final class OpeningBalanceDto {

	private OpeningBalanceDto() {
	}

	/**
	 * Create: exactly one of customerId / supplierId (the partner can't change later).
	 *
	 * @param balanceDate null = today (Algiers)
	 * @param amount      not 0; positive = the customer owes us / we owe the supplier, negative = the opposite
	 */
	public record CreateRequest(@Positive Long customerId, @Positive Long supplierId, LocalDate balanceDate,
			@NotNull @Digits(integer = 16, fraction = 2) BigDecimal amount,
			@Size(max = FieldLimits.NOTES) String notes) {

		public CreateRequest {
			notes = Inputs.clean(notes);
		}

	}

	public record UpdateRequest(LocalDate balanceDate, @NotNull @Digits(integer = 16, fraction = 2) BigDecimal amount,
			@Size(max = FieldLimits.NOTES) String notes) {

		public UpdateRequest {
			notes = Inputs.clean(notes);
		}

	}

	/**
	 * @param partnerType CUSTOMER or SUPPLIER
	 * @param allocated   allocations of counting payments (validated, not bounced) to it
	 * @param remaining   amount - allocated (what is still owed of it)
	 */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record Detail(long id, String partnerType, Long customerId, Long supplierId, String partnerCode,
			String partnerName, LocalDate balanceDate, BigDecimal amount, String currency, BigDecimal allocated,
			BigDecimal remaining, String notes, Instant createdAt, Instant updatedAt) {
	}

}
