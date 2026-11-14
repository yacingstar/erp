package dz.erp.backend.stock;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;

import org.junit.jupiter.api.Test;

/** The CMUP formulas alone (BLUEPRINT Group 5), numbers checked by hand. */
class CmupTests {

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	@Test
	void inMoveWeightsTheAverage() {
		// (10 x 100 + 30 x 120) / 40 = (1000 + 3600) / 40 = 115
		assertThat(Cmup.afterIn(d("10"), d("100"), d("30"), d("120"))).isEqualByComparingTo("115.0000");
		// (3 x 10 + 1 x 11) / 4 = 41 / 4 = 10.25
		assertThat(Cmup.afterIn(d("3"), d("10"), d("1"), d("11"))).isEqualByComparingTo("10.2500");
		// (7 x 1.1111 + 2 x 2.2222) / 9 = (7.7777 + 4.4444) / 9 = 12.2221 / 9 = 1.358011.. → 1.3580
		assertThat(Cmup.afterIn(d("7"), d("1.1111"), d("2"), d("2.2222"))).isEqualByComparingTo("1.3580");
	}

	@Test
	void noStockBeforeMeansTheUnitCost() {
		assertThat(Cmup.afterIn(d("0"), d("999"), d("5"), d("12.5"))).isEqualByComparingTo("12.5000");
		assertThat(Cmup.afterIn(d("-3"), d("50"), d("5"), d("60"))).as("negative stock").isEqualByComparingTo("60");
	}

	@Test
	void cancellingAnInTakesItOutOfTheAverage() {
		// 10 @ 100, then 10 @ 200 → CMUP 150, stock 20. Cancel the second: (20 x 150 - 10 x 200) / 10 = 100
		assertThat(Cmup.afterCancelledIn(d("20"), d("150"), d("10"), d("200"))).isEqualByComparingTo("100.0000");
		// nothing left after the cancel: keep the CMUP
		assertThat(Cmup.afterCancelledIn(d("10"), d("150"), d("10"), d("200"))).isEqualByComparingTo("150");
		// the formula would be negative (6 x 5 - 5 x 9 = -15): keep the CMUP
		assertThat(Cmup.afterCancelledIn(d("6"), d("5"), d("5"), d("9"))).isEqualByComparingTo("5");
	}

	@Test
	void movesAreSortedByProductThenLot() {
		StockMoveRequest a = StockMoveRequest.atCmup(1, 20, null, MoveType.TRANSFER_OUT, d("1"), MoveSource.TRANSFER_LINE, 1);
		StockMoveRequest b = StockMoveRequest.atCmup(1, 10, 7L, MoveType.TRANSFER_OUT, d("1"), MoveSource.TRANSFER_LINE, 2);
		StockMoveRequest c = StockMoveRequest.atCmup(1, 10, null, MoveType.TRANSFER_OUT, d("1"), MoveSource.TRANSFER_LINE, 3);
		StockMoveRequest e = StockMoveRequest.atCmup(1, 10, 3L, MoveType.TRANSFER_OUT, d("1"), MoveSource.TRANSFER_LINE, 4);
		assertThat(java.util.stream.Stream.of(a, b, c, e).sorted(StockLedger.LOCK_ORDER).toList())
			.containsExactly(c, e, b, a);
	}

}
