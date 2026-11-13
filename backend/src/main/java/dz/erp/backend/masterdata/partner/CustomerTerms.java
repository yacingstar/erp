package dz.erp.backend.masterdata.partner;

import java.math.BigDecimal;

/**
 * The commercial / fiscal terms of a customer.
 *
 * @param taxRegime    NORMAL or IFU
 * @param priceLevelId never null once saved (the default level when the request gives none)
 * @param creditLimit  null = no limit
 */
public record CustomerTerms(String taxRegime, boolean tvaExempt, Long priceLevelId, BigDecimal creditLimit) {

	public CustomerTerms withPriceLevel(Long id) {
		return new CustomerTerms(taxRegime, tvaExempt, id, creditLimit);
	}

}
