package dz.erp.backend.sales.stampduty;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import dz.erp.backend.shared.persistence.ArchiveFilter;
import dz.erp.backend.shared.persistence.CompanyLocks;
import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.web.Errors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stamp duty brackets (owned by the sales module: the table is in V4__sales.sql and only sales invoices use it).
 * <p>
 * Rule: two ACTIVE brackets with the same valid_from must not overlap. Ranges are [amountFrom, amountTo), so
 * 0–300 and 300–30 000 touch but don't overlap. Checked under a per-company lock (BRACKET_OVERLAP), also when a
 * bracket is unarchived. Archive instead of delete.
 */
@Service
@Transactional
class StampDutyBracketService {

	private static final String LOCK = "stamp_duty_bracket";

	private final StampDutyBracketRepository brackets;

	private final CompanyLocks locks;

	StampDutyBracketService(StampDutyBracketRepository brackets, CompanyLocks locks) {
		this.brackets = brackets;
		this.locks = locks;
	}

	@Transactional(readOnly = true)
	List<StampDutyBracket> list(ArchiveFilter status) {
		return brackets.findByCompanyIdOrderByValidFromDescAmountFromAsc(CompanyScope.current().companyId()).stream()
			.filter(b -> status.accepts(b.isActive()))
			.toList();
	}

	@Transactional(readOnly = true)
	StampDutyBracket get(long id) {
		return find(id);
	}

	StampDutyBracket create(StampDutyBracketDto.Request request) {
		CompanyScope scope = CompanyScope.current();
		checkRange(request);
		checkNoOverlap(scope.companyId(), null, request.validFrom(), request.amountFromOrZero(), request.amountTo());
		return brackets.save(new StampDutyBracket(scope, request));
	}

	StampDutyBracket update(long id, StampDutyBracketDto.Request request) {
		StampDutyBracket bracket = find(id);
		checkRange(request);
		if (bracket.isActive()) {
			checkNoOverlap(bracket.getCompanyId(), id, request.validFrom(), request.amountFromOrZero(),
					request.amountTo());
		}
		bracket.apply(request);
		return bracket;
	}

	StampDutyBracket archive(long id) {
		StampDutyBracket bracket = find(id);
		bracket.archive();
		return bracket;
	}

	StampDutyBracket unarchive(long id) {
		StampDutyBracket bracket = find(id);
		if (!bracket.isActive()) {
			checkNoOverlap(bracket.getCompanyId(), id, bracket.getValidFrom(), bracket.getAmountFrom(),
					bracket.getAmountTo());
			bracket.unarchive();
		}
		return bracket;
	}

	private static void checkRange(StampDutyBracketDto.Request r) {
		if (r.amountTo() != null && r.amountTo().compareTo(r.amountFromOrZero()) <= 0) {
			throw Errors.validation("amountTo", "doit être supérieur à amountFrom");
		}
	}

	private void checkNoOverlap(long companyId, Long selfId, LocalDate validFrom, BigDecimal from, BigDecimal to) {
		locks.lock(LOCK, companyId);
		brackets.findByCompanyIdOrderByValidFromDescAmountFromAsc(companyId).stream()
			.filter(StampDutyBracket::isActive)
			.filter(other -> !Objects.equals(other.getId(), selfId))
			.filter(other -> other.overlaps(validFrom, from, to))
			.findFirst()
			.ifPresent(other -> {
				throw Errors.conflict("BRACKET_OVERLAP",
						"Cette tranche chevauche une autre tranche de la même date d'effet.",
						Map.of("otherId", other.getId()));
			});
	}

	private StampDutyBracket find(long id) {
		return brackets.findByIdAndCompanyId(id, CompanyScope.current().companyId()).orElseThrow(Errors::notFound);
	}

}
