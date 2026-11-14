package dz.erp.backend.sales.stampduty;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.totals.DocumentTotals;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The stamp duty brackets that apply to an invoice paid in cash (used by the sales documents of this module).
 * <p>
 * Rule: among the ACTIVE brackets, the ones of the latest {@code valid_from} that is on or before the document date
 * (a new Loi de Finances replaces the whole table of the previous one). None (no bracket dated on or before the
 * document date) → empty list: the stamp duty is 0 and the document says so (stampDutyNoBracket), so the screen can
 * warn. Which bracket of the list applies to an amount is decided by {@link DocumentTotals}.
 */
@Service
@Transactional(readOnly = true)
public class StampDutyRules {

	private final StampDutyBracketRepository brackets;

	StampDutyRules(StampDutyBracketRepository brackets) {
		this.brackets = brackets;
	}

	public List<DocumentTotals.StampDutyBracket> bracketsFor(LocalDate documentDate) {
		List<StampDutyBracket> usable = brackets
			.findByCompanyIdOrderByValidFromDescAmountFromAsc(CompanyScope.current().companyId())
			.stream()
			.filter(StampDutyBracket::isActive)
			.filter(b -> !b.getValidFrom().isAfter(documentDate))
			.toList();
		Optional<LocalDate> latest = usable.stream().map(StampDutyBracket::getValidFrom).findFirst();
		return usable.stream()
			.filter(b -> latest.isPresent() && b.getValidFrom().equals(latest.get()))
			.map(b -> new DocumentTotals.StampDutyBracket(b.getAmountFrom(), b.getAmountTo(), b.getRatePct(),
					b.getMinAmount()))
			.toList();
	}

	/** True when one of these brackets covers the amount ({@code from <= amount < to}, no "to" = no upper limit). */
	public static boolean covers(List<DocumentTotals.StampDutyBracket> list, java.math.BigDecimal amount) {
		return list.stream()
			.anyMatch(b -> amount.compareTo(b.amountFrom()) >= 0
					&& (b.amountTo() == null || amount.compareTo(b.amountTo()) < 0));
	}

}
