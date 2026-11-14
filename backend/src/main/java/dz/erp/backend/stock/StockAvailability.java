package dz.erp.backend.stock;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import dz.erp.backend.shared.security.CompanyScope;
import dz.erp.backend.shared.time.AlgeriaTime;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * What is available, lot by lot (public API of the stock module): the lots of a product that have stock in a depot,
 * and the FEFO plan (First Expired, First Out) used by the FEFO screen, the transfer editor and the automatic lot
 * choice of sales documents. Reads stock_level only.
 */
@Service
@Transactional(readOnly = true)
public class StockAvailability {

	/** @param expired the expiry date is before today (Algiers): such a lot is never suggested by FEFO */
	public record LotStock(long lotId, String lotNumber, LocalDate expiryDate, BigDecimal quantity, boolean expired) {
	}

	/** @param quantity what to take from this lot */
	public record LotTake(long lotId, String lotNumber, LocalDate expiryDate, BigDecimal available,
			BigDecimal quantity) {
	}

	/**
	 * @param covered         what the non-expired lots can give (at most the requested quantity)
	 * @param shortfall       requested - covered (0 when fully covered)
	 * @param expiredQuantity stock of lots already expired: never suggested
	 */
	public record FefoPlan(BigDecimal requested, List<LotTake> takes, BigDecimal covered, BigDecimal shortfall,
			BigDecimal expiredQuantity) {
	}

	private final JdbcClient jdbc;

	StockAvailability(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * The lots of the product with a quantity &gt; 0 in the depot, in FEFO order: earliest expiry first, lots without
	 * expiry last (then by lot number). Expired lots are included, flagged {@code expired}. The caller checks that
	 * the product and the depot are the current company's.
	 */
	public List<LotStock> lotsInStock(long productId, long depotId) {
		LocalDate today = AlgeriaTime.today();
		return jdbc.sql("""
				SELECT sl.lot_id, l.lot_number, l.expiry_date, sl.quantity
				  FROM stock_level sl
				  JOIN stock_lot l ON l.company_id = sl.company_id AND l.id = sl.lot_id
				 WHERE sl.company_id = ? AND sl.depot_id = ? AND sl.product_id = ? AND sl.quantity > 0
				 ORDER BY l.expiry_date NULLS LAST, l.lot_number, l.id""")
			.params(CompanyScope.current().companyId(), depotId, productId)
			.query((rs, i) -> {
				LocalDate expiry = rs.getObject("expiry_date", LocalDate.class);
				return new LotStock(rs.getLong("lot_id"), rs.getString("lot_number"), expiry,
						rs.getBigDecimal("quantity"), expiry != null && expiry.isBefore(today));
			})
			.list();
	}

	/**
	 * Which lots to take {@code quantity} (base unit, &gt; 0) from: FEFO order, split over several lots if needed,
	 * expired lots skipped.
	 */
	public FefoPlan fefo(long productId, long depotId, BigDecimal quantity) {
		return plan(lotsInStock(productId, depotId), quantity);
	}

	/** The FEFO plan over a given list of lots (already in FEFO order), e.g. after deducting what is already used. */
	public static FefoPlan plan(List<LotStock> lots, BigDecimal quantity) {
		BigDecimal remaining = quantity;
		BigDecimal expired = BigDecimal.ZERO;
		List<LotTake> takes = new ArrayList<>();
		for (LotStock lot : lots) {
			if (lot.expired()) {
				expired = expired.add(lot.quantity());
				continue;
			}
			if (remaining.signum() <= 0 || lot.quantity().signum() <= 0) {
				continue;
			}
			BigDecimal take = lot.quantity().min(remaining);
			takes.add(new LotTake(lot.lotId(), lot.lotNumber(), lot.expiryDate(), lot.quantity(), take));
			remaining = remaining.subtract(take);
		}
		return new FefoPlan(quantity, List.copyOf(takes), quantity.subtract(remaining), remaining, expired);
	}

}
