package dz.erp.backend.sales.stampduty;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

/** JSON shapes of /api/settings/stamp-duty-brackets. */
public final class StampDutyBracketDto {

	private StampDutyBracketDto() {
	}

	/**
	 * @param amountFrom lower limit, included (null = 0)
	 * @param amountTo   upper limit, excluded; null = no limit. Must be above amountFrom.
	 * @param ratePct    1.00 = 1 %
	 * @param minAmount  minimum duty (null = 0)
	 */
	public record Request(@NotNull LocalDate validFrom,
			@DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal amountFrom,
			@DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal amountTo,
			@NotNull @DecimalMin("0") @DecimalMax("100") @Digits(integer = 3, fraction = 2) BigDecimal ratePct,
			@DecimalMin("0") @Digits(integer = 16, fraction = 2) BigDecimal minAmount) {

		BigDecimal amountFromOrZero() {
			return amountFrom == null ? BigDecimal.ZERO : amountFrom;
		}

		BigDecimal minAmountOrZero() {
			return minAmount == null ? BigDecimal.ZERO : minAmount;
		}

	}

	public record Response(long id, LocalDate validFrom, BigDecimal amountFrom, BigDecimal amountTo,
			BigDecimal ratePct, BigDecimal minAmount, boolean active) {
	}

}
