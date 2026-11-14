package dz.erp.backend.shared.totals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

class AllocationTests {

	private static List<BigDecimal> spread(String amount, String... weights) {
		return Allocation.spread(new BigDecimal(amount), java.util.Arrays.stream(weights).map(BigDecimal::new).toList());
	}

	private static List<BigDecimal> list(String... values) {
		return java.util.Arrays.stream(values).map(BigDecimal::new).toList();
	}

	@Test
	void exactSharesStayExact() {
		// 170 over 1000 / 500 / 200 → 100 / 50 / 20
		assertThat(spread("170.00", "1000", "500", "200")).isEqualTo(list("100.00", "50.00", "20.00"));
	}

	@Test
	void missingCentsGoToTheLargestRemainders() {
		// 10.00 over 1/1/1: 3.333.. each → 3.33 x 3 = 9.99, one cent missing; equal remainders and weights → first
		assertThat(spread("10.00", "1", "1", "1")).isEqualTo(list("3.34", "3.33", "3.33"));
		// 100.00 over 1/2/3: 16.666 / 33.333 / 50.000 → 16.66 / 33.33 / 50.00 = 99.99; largest remainder 0.006 → 16.67
		assertThat(spread("100.00", "1", "2", "3")).isEqualTo(list("16.67", "33.33", "50.00"));
	}

	@Test
	void partsAreNeverNegativeAndAlwaysAddUp() {
		// 0.02 over 4 equal weights: 0.005 each → cut 0 → the two missing cents go to the first two
		assertThat(spread("0.02", "1", "1", "1", "1")).isEqualTo(list("0.01", "0.01", "0.00", "0.00"));
		List<BigDecimal> parts = spread("1234.57", "0.333", "17", "2.5", "0", "999.999");
		assertThat(parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1234.57");
		assertThat(parts.get(3)).as("weight 0 gets nothing").isEqualByComparingTo("0");
		assertThat(parts).allSatisfy(p -> assertThat(p.signum()).isNotNegative());
	}

	@Test
	void zeroAmountAndBadInputs() {
		assertThat(spread("0", "0", "0")).isEqualTo(list("0.00", "0.00"));
		assertThatThrownBy(() -> spread("1.00", "0", "0")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> spread("-1", "1")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> spread("1.001", "1")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> spread("1", "-1", "2")).isInstanceOf(IllegalArgumentException.class);
	}

}
