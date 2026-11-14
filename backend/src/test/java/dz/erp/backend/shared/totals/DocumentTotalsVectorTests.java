package dz.erp.backend.shared.totals;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import dz.erp.backend.shared.totals.DocumentTotals.Input;
import dz.erp.backend.shared.totals.DocumentTotals.Line;
import dz.erp.backend.shared.totals.DocumentTotals.Result;
import dz.erp.backend.shared.totals.DocumentTotals.StampDuty;
import dz.erp.backend.shared.totals.DocumentTotals.StampDutyBracket;
import dz.erp.backend.shared.totals.DocumentTotals.TaxLine;

/**
 * The SHARED test vectors {@code testdata/document-totals.json} (repo root): the same file is read by the frontend
 * tests ({@code frontend/src/documents/totals.test.ts}) for the TypeScript copy of this calculator (live preview while
 * typing). If one of the two calculators changes and the other does not, one of the two test suites fails.
 * <p>
 * Every output is compared as TEXT ("357.00"), so the scale (2 decimals) is checked too.
 */
class DocumentTotalsVectorTests {

	/** Maven runs the tests in backend/: the file is one level up. */
	static final Path VECTORS = Path.of("..", "testdata", "document-totals.json");

	@TestFactory
	Stream<DynamicTest> everySharedVectorGivesTheExpectedTotals() throws Exception {
		JsonNode cases = JsonMapper.builder().build().readTree(Files.readString(VECTORS)).get("cases");
		assertThat(cases.size()).as("vectors in %s", VECTORS.toAbsolutePath()).isGreaterThan(20);
		List<DynamicTest> tests = new ArrayList<>();
		for (JsonNode c : cases) {
			tests.add(DynamicTest.dynamicTest(c.get("name").asString(), () -> check(c.get("input"), c.get("expected"))));
		}
		return tests.stream();
	}

	private static void check(JsonNode in, JsonNode expected) {
		Result r = DocumentTotals.compute(input(in));
		assertThat(r.lineTotalsHt().stream().map(BigDecimal::toPlainString).toList())
			.isEqualTo(texts(expected.get("lineTotalsHt")));
		List<String> taxes = r.taxes().stream().map(DocumentTotalsVectorTests::tax).toList();
		List<String> expectedTaxes = new ArrayList<>();
		expected.get("taxes").forEach(t -> expectedTaxes.add(t.get("ratePct").asString() + " | "
				+ t.get("baseHt").asString() + " | " + t.get("tva").asString()));
		assertThat(taxes).as("taxes (rate | base | tva)").isEqualTo(expectedTaxes);
		assertThat(r.subtotalHt().toPlainString()).as("subtotalHt").isEqualTo(expected.get("subtotalHt").asString());
		assertThat(r.globalDiscountAmount().toPlainString()).as("globalDiscountAmount")
			.isEqualTo(expected.get("globalDiscountAmount").asString());
		assertThat(r.totalHt().toPlainString()).as("totalHt").isEqualTo(expected.get("totalHt").asString());
		assertThat(r.totalTva().toPlainString()).as("totalTva").isEqualTo(expected.get("totalTva").asString());
		assertThat(r.stampDuty().toPlainString()).as("stampDuty").isEqualTo(expected.get("stampDuty").asString());
		assertThat(r.totalTtc().toPlainString()).as("totalTtc").isEqualTo(expected.get("totalTtc").asString());
	}

	private static Input input(JsonNode in) {
		List<Line> lines = new ArrayList<>();
		in.get("lines").forEach(l -> lines.add(new Line(dec(l, "quantity"), dec(l, "unitPriceHt"),
				dec(l, "discountPct"), dec(l, "taxRatePct"))));
		JsonNode stamp = in.get("stampDuty");
		StampDuty rule = switch (stamp.get("kind").asString()) {
			case "fixed" -> StampDuty.fixed(dec(stamp, "amount"));
			case "brackets" -> {
				List<StampDutyBracket> brackets = new ArrayList<>();
				stamp.get("brackets").forEach(b -> brackets.add(new StampDutyBracket(dec(b, "amountFrom"),
						dec(b, "amountTo"), dec(b, "ratePct"), dec(b, "minAmount"))));
				yield StampDuty.fromBrackets(brackets);
			}
			default -> StampDuty.none();
		};
		return new Input(lines, dec(in, "globalDiscountPct"), in.get("customerTvaExempt").asBoolean(),
				in.get("customerIfu").asBoolean(), in.get("companyIfu").asBoolean(), rule);
	}

	private static BigDecimal dec(JsonNode node, String field) {
		JsonNode value = node.get(field);
		return value == null || value.isNull() ? null : new BigDecimal(value.asString());
	}

	private static List<String> texts(JsonNode array) {
		List<String> result = new ArrayList<>();
		array.forEach(v -> result.add(v.asString()));
		return result;
	}

	private static String tax(TaxLine t) {
		return t.ratePct().toPlainString() + " | " + t.baseHt().toPlainString() + " | " + t.tva().toPlainString();
	}

}
