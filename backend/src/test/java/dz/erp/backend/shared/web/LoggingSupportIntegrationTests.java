package dz.erp.backend.shared.web;

import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;

import dz.erp.backend.DocumentTestBase;
import dz.erp.backend.platform.ApiClient;
import dz.erp.backend.purchases.document.PurchaseValidationService;
import dz.erp.backend.shared.security.CurrentUser;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/**
 * Prompt 27: request id, error reference, business log lines. The dev log pattern
 * ({@code logging.pattern.level: "%5p [%X{requestId:-}]"}) puts the id right after the level: "ERROR [K7Q2...]".
 * The checks also accept the prod JSON format: a test context started earlier in the same JVM with the prod profile
 * switches Logback to JSON for every later test (logging is configured once per JVM, not per cached context).
 */
@ExtendWith(OutputCaptureExtension.class)
class LoggingSupportIntegrationTests extends DocumentTestBase {

	private static final Pattern ID = Pattern.compile("[A-Z0-9]{12}");

	@Autowired
	private PurchaseValidationService purchaseValidation;

	@Test
	void unexpectedErrorAnswers500WithTheRequestIdAsReferenceAndIsLoggedOnce(CapturedOutput output) throws Exception {
		Api owner = owner(onboard("Log Erreur"));

		MvcResult result = owner.raw(FailingTestController.PATH);

		assertThat(result.getResponse().getStatus()).isEqualTo(500);
		String id = result.getResponse().getHeader(RequestIdFilter.HEADER);
		assertThat(id).matches(ID);
		JsonNode body = json.readTree(result.getResponse().getContentAsByteArray());
		assertThat(body.get("code").asString()).isEqualTo("INTERNAL_ERROR");
		assertThat(body.get("message").asString()).isEqualTo("Une erreur inattendue s'est produite.");
		assertThat(body.at("/details/reference").asString()).isEqualTo(id);
		assertThat(body.toString()).doesNotContain("test-only failure");     // no internal detail to the client

		List<String> errorLines = linesOf(output, id).filter(LoggingSupportIntegrationTests::isError).toList();
		assertThat(errorLines).hasSize(1);
		assertThat(errorLines.getFirst()).contains("unexpected error: GET " + FailingTestController.PATH);
		assertThat(output.getOut()).contains("java.lang.IllegalStateException: test-only failure");   // stack trace
		assertThat(linesOf(output, id)).anyMatch(l -> l.contains("GET " + FailingTestController.PATH + " 500 "));
	}

	@Test
	void everyResponseHasARequestIdAndApiRequestsAreLoggedWithoutQueryString(CapturedOutput output) {
		Api owner = owner(onboard("Log Normal"));

		MvcResult first = owner.raw("/api/auth/me?secret=abc");
		MvcResult second = owner.raw("/api/auth/me");

		String id = first.getResponse().getHeader(RequestIdFilter.HEADER);
		assertThat(first.getResponse().getStatus()).isEqualTo(200);
		assertThat(id).matches(ID);
		assertThat(second.getResponse().getHeader(RequestIdFilter.HEADER)).matches(ID).isNotEqualTo(id);
		assertThat(linesOf(output, id)).anyMatch(l -> l.matches(".*INFO.*GET /api/auth/me 200 \\d+ms.*"));
		assertThat(output.getOut()).doesNotContain("secret=abc");
	}

	@Test
	void anIncomingRequestIdHeaderIsIgnored() throws Exception {
		MvcResult faked = mvc.perform(get("/api/health").header(RequestIdFilter.HEADER, "FAKEFAKEFAKE")).andReturn();
		assertThat(faked.getResponse().getHeader(RequestIdFilter.HEADER)).matches(ID).isNotEqualTo("FAKEFAKEFAKE");
	}

	@Test
	void anUnknownApiPathStillAnswers404(CapturedOutput output) throws Exception {
		Api owner = owner(onboard("Log 404"));

		MvcResult result = owner.raw("/api/does-not-exist");

		assertThat(result.getResponse().getStatus()).isEqualTo(404);
		String id = result.getResponse().getHeader(RequestIdFilter.HEADER);
		JsonNode body = json.readTree(result.getResponse().getContentAsByteArray());
		assertThat(body.get("code").asString()).isEqualTo("HTTP_404");
		assertThat(linesOf(output, id)).noneMatch(LoggingSupportIntegrationTests::isError);
	}

	@Test
	void aSuccessfulLoginWritesTheLoginLine(CapturedOutput output) {
		var tenant = onboard("Log Login");
		long userId = db.sql("SELECT id FROM app_user WHERE tenant_id = ? AND is_owner").param(tenant.tenantId())
			.query(Long.class).single();

		owner(tenant);

		assertThat(output.getOut()).contains("event=login userId=" + userId + " tenantId=" + tenant.tenantId());
	}

	@Test
	void aRefusedLoginWritesOnlyTheReasonCode(CapturedOutput output) {
		var tenant = onboard("Log Refus");
		MvcResult res = new ApiClient(mvc, json).post("/api/auth/login",
				json.writeValueAsString(Map.of("login", tenant.phone(), "password", "Wrong-123")));

		assertThat(res.getResponse().getStatus()).isEqualTo(401);
		assertThat(output.getOut()).contains("event=login_refused reason=INVALID_CREDENTIALS ip=")
			.doesNotContain("Wrong-123");
	}

	@Test
	void aRolledBackValidationWritesNoBusinessLine(CapturedOutput output) {
		Shop s = shop("Log Rollback");
		long product = product(s, "LOGP1", s.tva19());
		Res draft = createDoc(s.owner(), doc("RECEIPT", s, List.of(line(product, "5", "100"))));
		assertThat(draft.status()).isEqualTo(201);
		String line = "event=document_validated type=RECEIPT id=" + draft.id() + " ";
		CurrentUser owner = ownerUser(s);

		assertThatThrownBy(() -> inTransaction(owner, () -> {
			purchaseValidation.validate(draft.id());                  // validated inside the transaction...
			throw new IllegalStateException("rollback");             // ...then rolled back
		})).hasMessage("rollback");
		assertThat(output.getOut()).doesNotContain(line);
		assertThat(stock(s.depotId(), product)).isZero();

		// the same validation, committed: the line is there (so the check above is not empty)
		assertThat(validate(s.owner(), draft.id()).status()).isEqualTo(200);
		assertThat(output.getOut()).contains(line + "number=");
	}

	/** Lines of one request: dev {@code LEVEL [id]} or prod JSON {@code "requestId":"id"}. */
	private static Stream<String> linesOf(CapturedOutput output, String id) {
		return output.getOut().lines()
			.filter(l -> l.contains("[" + id + "]") || l.contains("\"requestId\":\"" + id + "\""));
	}

	private static boolean isError(String line) {
		return line.contains(" ERROR [") || line.contains("\"level\":\"ERROR\"");
	}

}
