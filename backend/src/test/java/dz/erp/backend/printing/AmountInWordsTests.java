package dz.erp.backend.printing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** Amounts in words (pure Java): French spelling rules, Arabic forms, dinars / centimes, limits. */
class AmountInWordsTests {

	private static BigDecimal d(String value) {
		return new BigDecimal(value);
	}

	// ---------- French: numbers ----------

	@ParameterizedTest(name = "{0} = {1}")
	@CsvSource(delimiter = '|', value = {
			"0|zéro", "1|un", "2|deux", "10|dix", "11|onze", "16|seize", "17|dix-sept", "19|dix-neuf", "20|vingt",
			"21|vingt et un", "22|vingt-deux", "30|trente", "31|trente et un", "41|quarante et un",
			"51|cinquante et un", "61|soixante et un", "69|soixante-neuf", "70|soixante-dix", "71|soixante et onze",
			"72|soixante-douze", "77|soixante-dix-sept", "79|soixante-dix-neuf", "80|quatre-vingts",
			"81|quatre-vingt-un", "82|quatre-vingt-deux", "89|quatre-vingt-neuf", "90|quatre-vingt-dix",
			"91|quatre-vingt-onze", "97|quatre-vingt-dix-sept", "99|quatre-vingt-dix-neuf", "100|cent",
			"101|cent un", "121|cent vingt et un", "180|cent quatre-vingts", "200|deux cents", "201|deux cent un",
			"280|deux cent quatre-vingts", "300|trois cents", "999|neuf cent quatre-vingt-dix-neuf", "1000|mille",
			"1001|mille un", "1080|mille quatre-vingts", "1100|mille cent", "1200|mille deux cents",
			"1234|mille deux cent trente-quatre", "2000|deux mille", "21000|vingt et un mille",
			"71000|soixante et onze mille", "80000|quatre-vingt mille", "81000|quatre-vingt-un mille",
			"100000|cent mille", "101000|cent un mille", "200000|deux cent mille", "280000|deux cent quatre-vingt mille",
			"999999|neuf cent quatre-vingt-dix-neuf mille neuf cent quatre-vingt-dix-neuf", "1000000|un million",
			"1000001|un million un", "2000000|deux millions", "21000000|vingt et un millions",
			"80000000|quatre-vingts millions", "200000000|deux cents millions",
			"201000000|deux cent un millions", "1000000000|un milliard", "2500000000|deux milliards cinq cents millions",
			"1000000000000|un billion", "1000000000000000|un billiard" })
	void frenchNumbers(long value, String expected) {
		assertThat(AmountInWords.frenchNumber(value)).isEqualTo(expected);
	}

	// ---------- French: amounts ----------

	@ParameterizedTest(name = "{0} DA = {1}")
	@CsvSource(delimiter = '|', value = {
			"0|zéro dinar", "0.00|zéro dinar", "1|un dinar", "2|deux dinars", "21|vingt et un dinars",
			"71|soixante et onze dinars", "80|quatre-vingts dinars", "81|quatre-vingt-un dinars",
			"91|quatre-vingt-onze dinars", "100|cent dinars", "200|deux cents dinars", "1000|mille dinars",
			"1000000|un million de dinars", "2000000|deux millions de dinars", "1000000000|un milliard de dinars",
			"1500000|un million cinq cent mille dinars", "1000001|un million un dinars",
			"0.01|zéro dinar et un centime", "0.80|zéro dinar et quatre-vingts centimes",
			"1.01|un dinar et un centime", "2.5|deux dinars et cinquante centimes",
			"1234.56|mille deux cent trente-quatre dinars et cinquante-six centimes",
			"200.21|deux cents dinars et vingt et un centimes", "80.81|quatre-vingts dinars et quatre-vingt-un centimes",
			"1000000.99|un million de dinars et quatre-vingt-dix-neuf centimes",
			"1243.255|mille deux cent quarante-trois dinars et vingt-six centimes" })
	void frenchAmounts(String amount, String expected) {
		assertThat(AmountInWords.french(d(amount))).isEqualTo(expected);
	}

	@Test
	void frenchBigAmount() {
		assertThat(AmountInWords.french(d("9999999999999999.99"))).isEqualTo(
				"neuf billiards neuf cent quatre-vingt-dix-neuf billions neuf cent quatre-vingt-dix-neuf milliards "
						+ "neuf cent quatre-vingt-dix-neuf millions neuf cent quatre-vingt-dix-neuf mille "
						+ "neuf cent quatre-vingt-dix-neuf dinars et quatre-vingt-dix-neuf centimes");
		assertThat(AmountInWords.french(d("123456789012.34"))).isEqualTo(
				"cent vingt-trois milliards quatre cent cinquante-six millions sept cent quatre-vingt-neuf mille "
						+ "douze dinars et trente-quatre centimes");
	}

	// ---------- Arabic ----------

	@ParameterizedTest(name = "{0} = {1}")
	@CsvSource(delimiter = '|', value = {
			"0|صفر", "1|واحد", "2|اثنان", "3|ثلاثة", "10|عشرة", "11|أحد عشر", "12|اثنا عشر", "13|ثلاثة عشر",
			"19|تسعة عشر", "20|عشرون", "21|واحد وعشرون", "22|اثنان وعشرون", "71|واحد وسبعون", "80|ثمانون",
			"81|واحد وثمانون", "91|واحد وتسعون", "99|تسعة وتسعون", "100|مائة", "101|مائة وواحد", "200|مائتان",
			"234|مائتان وأربعة وثلاثون", "300|ثلاثمائة", "999|تسعمائة وتسعة وتسعون", "1000|ألف", "2000|ألفان",
			"3000|ثلاثة آلاف", "10000|عشرة آلاف", "11000|أحد عشر ألفا", "21000|واحد وعشرون ألفا", "100000|مائة ألف",
			"103000|مائة وثلاثة آلاف", "200000|مائتا ألف", "1234|ألف ومائتان وأربعة وثلاثون", "1000000|مليون",
			"2000000|مليونان", "3000000|ثلاثة ملايين", "15000000|خمسة عشر مليونا", "1000000000|مليار",
			"2000000000|ملياران", "5000000000|خمسة مليارات", "1000000000000|تريليون" })
	void arabicNumbers(long value, String expected) {
		assertThat(AmountInWords.arabicNumber(value)).isEqualTo(expected);
	}

	@ParameterizedTest(name = "{0} DA = {1}")
	@CsvSource(delimiter = '|', value = {
			"0|صفر دينار", "1|دينار واحد", "2|ديناران", "3|ثلاثة دنانير", "10|عشرة دنانير", "11|أحد عشر دينارا",
			"21|واحد وعشرون دينارا", "71|واحد وسبعون دينارا", "80|ثمانون دينارا", "81|واحد وثمانون دينارا",
			"91|واحد وتسعون دينارا", "99|تسعة وتسعون دينارا", "100|مائة دينار", "103|مائة وثلاثة دنانير",
			"200|مائتا دينار", "1000|ألف دينار", "1200|ألف ومائتا دينار", "2000|ألفا دينار", "3000|ثلاثة آلاف دينار",
			"1000000|مليون دينار", "2000000|مليونا دينار",
			"0.01|صفر دينار وسنتيم واحد", "0.02|صفر دينار وسنتيمان", "0.05|صفر دينار وخمسة سنتيمات",
			"0.80|صفر دينار وثمانون سنتيما", "1.01|دينار واحد وسنتيم واحد",
			"1234.56|ألف ومائتان وأربعة وثلاثون دينارا وستة وخمسون سنتيما" })
	void arabicAmounts(String amount, String expected) {
		assertThat(AmountInWords.arabic(d(amount))).isEqualTo(expected);
	}

	@Test
	void arabicBigAmount() {
		assertThat(AmountInWords.arabic(d("1234567.89"))).isEqualTo(
				"مليون ومائتان وأربعة وثلاثون ألفا وخمسمائة وسبعة وستون دينارا وتسعة وثمانون سنتيما");
		assertThat(AmountInWords.arabic(d("9999999999999999.99"))).startsWith("تسعة كوادريليونات")
			.endsWith("تسعمائة وتسعة وتسعون دينارا وتسعة وتسعون سنتيما");
	}

	// ---------- limits ----------

	@Test
	void outOfRange() {
		assertThatThrownBy(() -> AmountInWords.french(d("-1"))).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AmountInWords.arabic(d("1000000000000000000"))).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AmountInWords.french(null)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> AmountInWords.frenchNumber(-5)).isInstanceOf(IllegalArgumentException.class);
		// the largest NUMERIC(18,2) amount is fine
		assertThat(AmountInWords.french(d("9999999999999999.99"))).endsWith("quatre-vingt-dix-neuf centimes");
	}

}
