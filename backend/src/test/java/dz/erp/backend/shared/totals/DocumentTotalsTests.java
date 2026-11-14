package dz.erp.backend.shared.totals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import dz.erp.backend.shared.totals.DocumentTotals.Input;
import dz.erp.backend.shared.totals.DocumentTotals.Line;
import dz.erp.backend.shared.totals.DocumentTotals.Result;
import dz.erp.backend.shared.totals.DocumentTotals.StampDuty;
import dz.erp.backend.shared.totals.DocumentTotals.StampDutyBracket;
import dz.erp.backend.shared.totals.DocumentTotals.TaxLine;

/** Pure unit tests (no Spring): BLUEPRINT Group 3 totals rules, every number checked by hand in the comments. */
class DocumentTotalsTests {

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	private static Line line(String qty, String price, String discount, String rate) {
		return new Line(d(qty), d(price), d(discount), d(rate));
	}

	private static Result compute(String globalPct, Line... lines) {
		return DocumentTotals.compute(Input.of(List.of(lines), d(globalPct)));
	}

	@Nested
	class LineTotals {

		@Test
		void simpleLine() {
			// 3 x 100.00 = 300.00; TVA 19 % = 57.00; TTC 357.00
			Result r = compute("0", line("3", "100.00", "0", "19"));
			assertThat(r.lineTotalsHt()).containsExactly(d("300.00"));
			assertThat(r.subtotalHt()).isEqualByComparingTo("300.00");
			assertThat(r.totalHt()).isEqualByComparingTo("300.00");
			assertThat(r.totalTva()).isEqualByComparingTo("57.00");
			assertThat(r.totalTtc()).isEqualByComparingTo("357.00");
			assertThat(r.stampDuty()).isEqualByComparingTo("0");
		}

		@Test
		void lineRoundingIsHalfUpToTwoDecimalsOnce() {
			// 3 x 33.3333 = 99.9999 → 100.00
			// 1.5 x 10.005 = 15.0075 → 15.01
			// 1 x 2.345 = 2.345 → 2.35 (HALF_UP; HALF_EVEN would give 2.34)
			// 1 x 0.124999 → 0.12
			// 7 x 12.35 x (1 - 15 %) = 86.45 x 0.85 = 73.4825 → 73.48
			Result r = compute("0", line("3", "33.3333", "0", "0"), line("1.5", "10.005", "0", "0"),
					line("1", "2.345", "0", "0"), line("1", "0.124999", "0", "0"), line("7", "12.35", "15", "0"));
			assertThat(r.lineTotalsHt()).containsExactly(d("100.00"), d("15.01"), d("2.35"), d("0.12"), d("73.48"));
			// 100.00 + 15.01 + 2.35 + 0.12 + 73.48 = 190.96
			assertThat(r.subtotalHt()).isEqualByComparingTo("190.96");
		}

		@Test
		void fullDiscountGivesZero() {
			assertThat(compute("0", line("5", "10", "100", "19")).totalTtc()).isEqualByComparingTo("0");
		}

		@Test
		void emptyDocumentIsAllZero() {
			Result r = compute("10");
			assertThat(r.lineTotalsHt()).isEmpty();
			assertThat(r.taxes()).isEmpty();
			assertThat(r.totalTtc()).isEqualByComparingTo("0");
		}

	}

	@Nested
	class TvaPerRate {

		@Test
		void linesOfTheSameRateShareOneTaxLine() {
			// 10.00 + 20.00 at 19 % → base 30.00, TVA 5.70
			Result r = compute("0", line("1", "10", "0", "19"), line("2", "10", "0", "19.00"));
			assertThat(r.taxes()).containsExactly(new TaxLine(d("19.00"), d("30.00"), d("5.70")));
		}

		@Test
		void tvaIsRoundedPerRateHalfUp() {
			// 9 %: 10.05 x 0.09 = 0.9045 → 0.90 ; 19 %: 10.50 x 0.19 = 1.995 → 2.00 (half up)
			Result r = compute("0", line("1", "10.05", "0", "9"), line("1", "10.50", "0", "19"));
			assertThat(r.taxes()).extracting(TaxLine::tva).containsExactly(d("0.90"), d("2.00"));
			assertThat(r.totalTva()).isEqualByComparingTo("2.90");
		}

		@Test
		void perRateRoundingIsNotPerLineRounding() {
			// two lines of 0.05 at 9 %: per line 0.0045 → 0.00 + 0.00 = 0.00,
			// per rate (the rule) 0.10 x 0.09 = 0.009 → 0.01
			Result r = compute("0", line("1", "0.05", "0", "9"), line("1", "0.05", "0", "9"));
			assertThat(r.totalTva()).isEqualByComparingTo("0.01");
		}

		@Test
		void severalRatesWithAnExactGlobalDiscountSpread() {
			// A 1000.00 @19, B 500.00 @9, C 200.00 @0 → subtotal 1700.00
			// global 10 % = 170.00 → total HT 1530.00
			// shares: 1000/1700 x 170 = 100.00, 500 → 50.00, 200 → 20.00
			// bases 900.00 / 450.00 / 180.00 → TVA 171.00 + 40.50 + 0 = 211.50 → TTC 1741.50
			Result r = compute("10", line("1", "1000", "0", "19"), line("1", "500", "0", "9"),
					line("1", "200", "0", "0"));
			assertThat(r.globalDiscountAmount()).isEqualByComparingTo("170.00");
			assertThat(r.totalHt()).isEqualByComparingTo("1530.00");
			assertThat(r.taxes()).containsExactly(new TaxLine(d("0.00"), d("180.00"), d("0.00")),
					new TaxLine(d("9.00"), d("450.00"), d("40.50")), new TaxLine(d("19.00"), d("900.00"), d("171.00")));
			assertThat(r.totalTva()).isEqualByComparingTo("211.50");
			assertThat(r.totalTtc()).isEqualByComparingTo("1741.50");
		}

		@Test
		void globalDiscountSpreadWithARemainderCent() {
			// 33.33 @0, 33.33 @9, 33.34 @19 → subtotal 100.00; global 10 % = 10.00
			// exact shares 3.333 / 3.333 / 3.334 → cut 3.33 / 3.33 / 3.33 = 9.99; the missing cent goes to the
			// largest remainder (0.004, the 19 % one) → 3.34. Bases 30.00 / 30.00 / 30.00 (sum = total HT 90.00)
			// TVA 0 + 2.70 + 5.70 = 8.40 → TTC 98.40
			Result r = compute("10", line("1", "33.33", "0", "0"), line("1", "33.33", "0", "9"),
					line("1", "33.34", "0", "19"));
			assertThat(r.taxes()).extracting(TaxLine::baseHt).containsExactly(d("30.00"), d("30.00"), d("30.00"));
			assertThat(r.taxes()).extracting(TaxLine::tva).containsExactly(d("0.00"), d("2.70"), d("5.70"));
			assertThat(r.totalHt()).isEqualByComparingTo("90.00");
			assertThat(r.totalTtc()).isEqualByComparingTo("98.40");
		}

		@Test
		void basesAlwaysAddUpToTotalHt() {
			// 7 lines with awkward amounts and 3 rates, global 7.77 %
			Result r = compute("7.77", line("3", "1.1111", "3", "19"), line("7", "2.33", "0", "9"),
					line("1", "999.99", "12.5", "19"), line("13", "0.07", "0", "0"), line("2.5", "41.41", "1", "9"),
					line("1", "0.01", "0", "0"), line("11", "3.03", "50", "19"));
			BigDecimal bases = r.taxes().stream().map(TaxLine::baseHt).reduce(BigDecimal.ZERO, BigDecimal::add);
			assertThat(bases).isEqualByComparingTo(r.totalHt());
			assertThat(r.totalHt()).isEqualByComparingTo(r.subtotalHt().subtract(r.globalDiscountAmount()));
		}

		@Test
		void globalDiscountIsRoundedHalfUp() {
			// 99.99 x 2.5 % = 2.49975 → 2.50
			Result r = compute("2.5", line("1", "99.99", "0", "0"));
			assertThat(r.globalDiscountAmount()).isEqualByComparingTo("2.50");
			assertThat(r.totalHt()).isEqualByComparingTo("97.49");
		}

		@Test
		void lineTvaHelperForIfuCosts() {
			// 105.26 x 19 % = 19.9994 → 20.00
			assertThat(DocumentTotals.lineTva(d("105.26"), d("19"))).isEqualByComparingTo("20.00");
			assertThat(DocumentTotals.lineTva(d("100.00"), d("0"))).isEqualByComparingTo("0");
		}

	}

	@Nested
	class NoTva {

		private Input input(boolean exempt, boolean customerIfu, boolean companyIfu) {
			return new Input(List.of(line("1", "1000", "0", "19"), line("1", "500", "0", "9")), d("10"), exempt,
					customerIfu, companyIfu, StampDuty.none());
		}

		@Test
		void exemptCustomerIfuCustomerOrIfuCompanyPayNoTva() {
			// subtotal 1500, global 150 → HT 1350; bases 900 / 450 are still shown, TVA 0
			for (Input in : List.of(input(true, false, false), input(false, true, false), input(false, false, true))) {
				Result r = DocumentTotals.compute(in);
				assertThat(r.totalTva()).isEqualByComparingTo("0");
				assertThat(r.taxes()).extracting(TaxLine::baseHt).containsExactly(d("450.00"), d("900.00"));
				assertThat(r.totalTtc()).isEqualByComparingTo("1350.00");
			}
			assertThat(DocumentTotals.compute(input(false, false, false)).totalTva())
				.as("same document with TVA: 450 x 9 % + 900 x 19 % = 40.50 + 171.00").isEqualByComparingTo("211.50");
		}

	}

	@Nested
	class StampDutyRules {

		/** A Loi-de-Finances-like grid: [0, 30000) 1 % min 5.00, [30000, 100000) 1.5 %, [100000, ∞) 2 %. */
		private final List<StampDutyBracket> brackets = List.of(
				new StampDutyBracket(d("0"), d("30000"), d("1"), d("5.00")),
				new StampDutyBracket(d("30000"), d("100000"), d("1.5"), d("0")),
				new StampDutyBracket(d("100000"), null, d("2"), d("0")));

		private BigDecimal stampFor(String amountTtcWithoutTva) {
			Input in = new Input(List.of(line("1", amountTtcWithoutTva, "0", "0")), null, false, false, false,
					StampDuty.fromBrackets(brackets));
			return DocumentTotals.compute(in).stampDuty();
		}

		@Test
		void bracketBoundariesAndMinimum() {
			assertThat(stampFor("300.00")).as("1 % = 3.00, minimum 5.00").isEqualByComparingTo("5.00");
			assertThat(stampFor("500.00")).as("1 % = 5.00 = the minimum").isEqualByComparingTo("5.00");
			assertThat(stampFor("29999.99")).as("1 % = 299.9999 → 300.00").isEqualByComparingTo("300.00");
			assertThat(stampFor("30000.00")).as("'from' is included: 1.5 %").isEqualByComparingTo("450.00");
			assertThat(stampFor("99999.99")).as("1.5 % = 1499.99985 → 1500.00").isEqualByComparingTo("1500.00");
			assertThat(stampFor("100000.00")).as("open-ended bracket, 2 %").isEqualByComparingTo("2000.00");
			assertThat(stampFor("0")).as("nothing paid, no stamp").isEqualByComparingTo("0");
		}

		@Test
		void noMatchingBracketMeansNoStamp() {
			Input in = new Input(List.of(line("1", "100", "0", "0")), null, false, false, false,
					StampDuty.fromBrackets(List.of(new StampDutyBracket(d("300"), null, d("1"), d("5")))));
			assertThat(DocumentTotals.compute(in).stampDuty()).isEqualByComparingTo("0");
		}

		@Test
		void stampBaseIncludesTvaAndStampIsInTtc() {
			// 1000.00 HT + 190.00 TVA = 1190.00 → 1 % = 11.90 → TTC 1201.90
			Input in = new Input(List.of(line("1", "1000", "0", "19")), null, false, false, false,
					StampDuty.fromBrackets(brackets));
			Result r = DocumentTotals.compute(in);
			assertThat(r.stampDuty()).isEqualByComparingTo("11.90");
			assertThat(r.totalTtc()).isEqualByComparingTo("1201.90");
		}

		@Test
		void stampOnlyWhenAsked() {
			assertThat(DocumentTotals.compute(Input.of(List.of(line("1", "50000", "0", "0")), null)).stampDuty())
				.isEqualByComparingTo("0");
		}

		@Test
		void fixedStampFromASupplierBill() {
			// purchases: 1000.00 + 190.00 + 25.50 typed = 1215.50
			Input in = new Input(List.of(line("1", "1000", "0", "19")), null, false, false, false,
					StampDuty.fixed(d("25.50")));
			assertThat(DocumentTotals.compute(in).totalTtc()).isEqualByComparingTo("1215.50");
		}

	}

	@Test
	void invalidInputsAreRefused() {
		assertThatThrownBy(() -> line("1", "1", "120", "19")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> line("-1", "1", "0", "19")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> line("1", "1", "0", "101")).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> compute("100.01", line("1", "1", "0", "0"))).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> StampDuty.fixed(d("1.005"))).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new StampDutyBracket(d("10"), d("10"), d("1"), null))
			.isInstanceOf(IllegalArgumentException.class);
	}

}
