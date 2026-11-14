package dz.erp.backend.sales.stampduty;

import java.math.BigDecimal;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import dz.erp.backend.shared.persistence.ArchivableEntity;
import dz.erp.backend.shared.security.CompanyScope;

/**
 * One stamp duty (droit de timbre) bracket, entered by the company from the current Loi de Finances: invoices paid
 * in cash with a total in [amountFrom, amountTo) pay ratePct %, at least minAmount, from validFrom on.
 */
@Entity
@Table(name = "stamp_duty_bracket")
public class StampDutyBracket extends ArchivableEntity {

	@Column(name = "valid_from", nullable = false)
	private LocalDate validFrom;

	@Column(name = "amount_from", nullable = false, precision = 18, scale = 2)
	private BigDecimal amountFrom;

	/** null = no upper limit. */
	@Column(name = "amount_to", precision = 18, scale = 2)
	private BigDecimal amountTo;

	@Column(name = "rate_pct", nullable = false, precision = 5, scale = 2)
	private BigDecimal ratePct;

	@Column(name = "min_amount", nullable = false, precision = 18, scale = 2)
	private BigDecimal minAmount;

	protected StampDutyBracket() {
	}

	StampDutyBracket(CompanyScope scope, StampDutyBracketDto.Request request) {
		super(scope);
		apply(request);
	}

	void apply(StampDutyBracketDto.Request r) {
		this.validFrom = r.validFrom();
		this.amountFrom = r.amountFromOrZero();
		this.amountTo = r.amountTo();
		this.ratePct = r.ratePct();
		this.minAmount = r.minAmountOrZero();
	}

	/** Same valid_from and the amount ranges [from, to) share at least one amount. */
	boolean overlaps(LocalDate otherValidFrom, BigDecimal otherFrom, BigDecimal otherTo) {
		if (!validFrom.equals(otherValidFrom)) {
			return false;
		}
		boolean otherStartsBeforeMyEnd = amountTo == null || otherFrom.compareTo(amountTo) < 0;
		boolean myStartBeforeOtherEnd = otherTo == null || amountFrom.compareTo(otherTo) < 0;
		return otherStartsBeforeMyEnd && myStartBeforeOtherEnd;
	}

	StampDutyBracketDto.Response toResponse() {
		return new StampDutyBracketDto.Response(getId(), validFrom, amountFrom, amountTo, ratePct, minAmount,
				isActive());
	}

	LocalDate getValidFrom() {
		return validFrom;
	}

	BigDecimal getAmountFrom() {
		return amountFrom;
	}

	BigDecimal getAmountTo() {
		return amountTo;
	}

	BigDecimal getRatePct() {
		return ratePct;
	}

	BigDecimal getMinAmount() {
		return minAmount;
	}

}
