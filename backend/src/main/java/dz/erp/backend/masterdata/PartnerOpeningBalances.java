package dz.erp.backend.masterdata;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

/**
 * The opening balance (solde initial) of a customer or a supplier, as the master-data IMPORT needs it (optional
 * columns "Solde initial" and "Date solde initial" of the customer / supplier files).
 * <p>
 * The opening_balance table belongs to the PAYMENTS module, and payments already depends on master data (customers,
 * suppliers). So the interface is here and the payments module implements it: master data never calls a payments
 * class (that would be a cycle, refused by Spring Modulith). Same pattern as {@code sales.CustomerPaymentParts}.
 * Both methods run in the import's ONE transaction: the opening balances are written with the partners, or nothing.
 */
public interface PartnerOpeningBalances {

	enum Partner {
		CUSTOMER, SUPPLIER
	}

	/** The current opening balance of a partner of the current company. */
	record Current(BigDecimal amount, LocalDate balanceDate, BigDecimal allocated) {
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

}
