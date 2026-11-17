package dz.erp.backend.masterdata;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The opening balance (solde initial) of a customer or a supplier, as the master-data IMPORT needs it (optional
 * columns "Solde initial" and "Date solde initial" of the customer / supplier files).
 * <p>
 * The opening_balance table belongs to the PAYMENTS module, and payments already depends on master data (customers,
 * suppliers). So the interface is here and the payments module implements it: master data never calls a payments
 * class (that would be a cycle, refused by Spring Modulith). Same pattern as {@code sales.CustomerPaymentParts}.
 * Every method runs in the import's ONE transaction: the opening balances are written with the partners, or nothing.
 * <p>
 * The import of 20 000 partners uses the BATCH methods ({@link #current(Partner, Collection)}, {@link #setAll}): a few
 * statements for the whole file instead of several per row (prompt 25 item 0c). {@link #refusal} is THE rule of a
 * change, shared by the single and the batch paths.
 */
public interface PartnerOpeningBalances {

	enum Partner {
		CUSTOMER, SUPPLIER
	}

	/**
	 * The current opening balance of a partner of the current company.
	 *
	 * @param allocated  what counting payments allocated to it
	 * @param referenced an allocation row (even of a cancelled / bounced payment) points to it
	 */
	record Current(BigDecimal amount, LocalDate balanceDate, BigDecimal allocated, boolean referenced) {
	}

	/** One opening balance to write ({@code amount} 0 = remove it; {@code balanceDate} null = keep / today). */
	record Change(long partnerId, BigDecimal amount, LocalDate balanceDate) {
	}

	/**
	 * THE rule of a change of an EXISTING opening balance: empty = allowed, else the error code.
	 * Removing it (0) is refused when an allocation row points to it (OPENING_BALANCE_ALLOCATED); a new amount below
	 * what counting payments allocated to it is refused (OPENING_BALANCE_BELOW_ALLOCATED).
	 */
	static Optional<String> refusal(Current current, BigDecimal amount) {
		if (amount.signum() == 0) {
			return current.referenced() ? Optional.of("OPENING_BALANCE_ALLOCATED") : Optional.empty();
		}
		if (current.allocated().signum() > 0 && amount.compareTo(current.allocated()) < 0) {
			return Optional.of("OPENING_BALANCE_BELOW_ALLOCATED");
		}
		return Optional.empty();
	}

	Optional<Current> current(Partner partner, long partnerId);

	/**
	 * Can the opening balance of this existing partner become {@code amount} (0 = removed)? Empty = yes; otherwise
	 * the error code for the row: OPENING_BALANCE_BELOW_ALLOCATED (payments already allocated to it are more than the
	 * new amount) or OPENING_BALANCE_ALLOCATED (removing / turning negative a balance that payments are allocated to).
	 */
	Optional<String> checkChange(Partner partner, long partnerId, BigDecimal amount);

	/**
	 * Creates, updates or (amount 0) removes the partner's opening balance.
	 *
	 * @param balanceDate null = keep the current row's date (today for a new row)
	 */
	void set(Partner partner, long partnerId, BigDecimal amount, LocalDate balanceDate);

	/** Batch {@link #current(Partner, long)}: the partners that HAVE an opening balance, by partner id. */
	Map<Long, Current> current(Partner partner, Collection<Long> partnerIds);

	/**
	 * Batch {@link #set}: every change in a few statements (rows locked, the rule checked again under the lock: a
	 * refused change throws, so the whole import rolls back).
	 */
	void setAll(Partner partner, List<Change> changes);

}
