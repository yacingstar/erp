package dz.erp.backend.platform;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * A tiny "browser" over MockMvc for tests: it keeps the cookies it receives (SESSION, XSRF-TOKEN) and sends them
 * back, and for POSTs it does what the SPA does: reads the XSRF-TOKEN cookie (fetching GET /api/auth/csrf first if
 * there is none) and copies it into the X-XSRF-TOKEN header. So the tests go through the REAL session and CSRF code.
 */
public final class ApiClient {

	public static final String CSRF_HEADER = "X-XSRF-TOKEN";

	private final MockMvc mvc;

	private final JsonMapper json;

	private final Map<String, String> cookies = new LinkedHashMap<>();

	public ApiClient(MockMvc mvc, JsonMapper json) {
		this.mvc = mvc;
		this.json = json;
	}

	public MvcResult get(String url) {
		return perform(MockMvcRequestBuilders.get(url));
	}

	/** POST with the CSRF header, like the SPA. */
	public MvcResult post(String url, String jsonBody) {
		if (!cookies.containsKey("XSRF-TOKEN")) {
			get("/api/auth/csrf");
		}
		return perform(MockMvcRequestBuilders.post(url).contentType(MediaType.APPLICATION_JSON)
			.content(jsonBody)
			.header(CSRF_HEADER, cookies.get("XSRF-TOKEN")));
	}

	/** PUT with the CSRF header, like the SPA. */
	public MvcResult put(String url, String jsonBody) {
		if (!cookies.containsKey("XSRF-TOKEN")) {
			get("/api/auth/csrf");
		}
		return perform(MockMvcRequestBuilders.put(url).contentType(MediaType.APPLICATION_JSON)
			.content(jsonBody)
			.header(CSRF_HEADER, cookies.get("XSRF-TOKEN")));
	}

	/** DELETE with the CSRF header, like the SPA. */
	public MvcResult delete(String url) {
		if (!cookies.containsKey("XSRF-TOKEN")) {
			get("/api/auth/csrf");
		}
		return perform(MockMvcRequestBuilders.delete(url).header(CSRF_HEADER, cookies.get("XSRF-TOKEN")));
	}

	/** PUT without any CSRF header. */
	public MvcResult putWithoutCsrf(String url, String jsonBody) {
		return perform(MockMvcRequestBuilders.put(url).contentType(MediaType.APPLICATION_JSON).content(jsonBody));
	}

	/** POST without any CSRF header (what a forged cross-site request looks like). */
	public MvcResult postWithoutCsrf(String url, String jsonBody) {
		return perform(MockMvcRequestBuilders.post(url).contentType(MediaType.APPLICATION_JSON).content(jsonBody));
	}

	public MvcResult postWithCsrfToken(String url, String jsonBody, String token) {
		return perform(MockMvcRequestBuilders.post(url).contentType(MediaType.APPLICATION_JSON).content(jsonBody).header(CSRF_HEADER, token));
	}

	/** POST without a body (archive / unarchive...), with the CSRF header. */
	public MvcResult post(String url) {
		return post(url, "");
	}

	/** Multipart upload of one file in the part "file", with the CSRF header, like the SPA. */
	public MvcResult upload(String url, String fileName, byte[] content) {
		if (!cookies.containsKey("XSRF-TOKEN")) {
			get("/api/auth/csrf");
		}
		MockMultipartFile file = new MockMultipartFile("file", fileName, "application/octet-stream", content);
		return perform(MockMvcRequestBuilders.multipart(url).file(file).header(CSRF_HEADER, cookies.get("XSRF-TOKEN")));
	}

	/** Replaces a cookie, e.g. to replay an old SESSION id. */
	public ApiClient withCookie(String name, String value) {
		cookies.put(name, value);
		return this;
	}

	public MvcResult login(String login, String password) {
		return post("/api/auth/login", "{\"login\":" + quote(login) + ",\"password\":" + quote(password) + "}");
	}

	public MvcResult selectCompany(long companyId) {
		return post("/api/auth/select-company", "{\"companyId\":" + companyId + "}");
	}

	public String cookie(String name) {
		return cookies.get(name);
	}

	public JsonNode body(MvcResult result) {
		try {
			return json.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
		}
		catch (UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private MvcResult perform(AbstractMockHttpServletRequestBuilder<?> request) {
		cookies.forEach((name, value) -> request.cookie(new Cookie(name, value)));
		try {
			MvcResult result = mvc.perform(request).andReturn();
			for (Cookie cookie : result.getResponse().getCookies()) {
				if (cookie.getMaxAge() == 0) {
					cookies.remove(cookie.getName());          // expired by the server
				}
				else {
					cookies.put(cookie.getName(), cookie.getValue());
				}
			}
			return result;
		}
		catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private String quote(String value) {
		return json.writeValueAsString(value);
	}

}
