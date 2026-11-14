package dz.erp.backend.printing.internal;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import dz.erp.backend.shared.web.ApiException;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Talks to Gotenberg (compose.yaml service "gotenberg", headless Chromium): one HTML page + its files (CSS, fonts,
 * logo) in, one PDF out. Route {@code POST /forms/chromium/convert/html}: the page must be called index.html; the
 * other files are put next to it, so the HTML refers to them by name ({@code href="print.css"}).
 * <p>
 * Gotenberg down, too slow or answering an error: 503 PRINT_UNAVAILABLE (the details are logged, not sent to the user).
 */
public final class GotenbergClient {

	private static final Log logger = LogFactory.getLog(GotenbergClient.class);

	private final RestClient http;

	public GotenbergClient(String baseUrl, Duration timeout) {
		// HTTP/1.1: no "h2c" upgrade on a plain http:// connection (some servers handle it badly with multipart)
		HttpClient client = HttpClient.newBuilder()
			.version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(Duration.ofSeconds(5))
			.build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(client);
		factory.setReadTimeout(timeout);
		this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
	}

	/**
	 * @param html    the page (UTF-8), sent as index.html
	 * @param files   other files by name (print.css, fonts, logo.png...)
	 * @param options Gotenberg form fields (preferCssPageSize, printBackground, paperWidth, singlePage...)
	 */
	public byte[] htmlToPdf(byte[] html, Map<String, byte[]> files, Map<String, String> options) {
		MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
		body.add("files", file("index.html", html, MediaType.TEXT_HTML));
		files.forEach((name, content) -> body.add("files", file(name, content, MediaType.APPLICATION_OCTET_STREAM)));
		options.forEach(body::add);
		try {
			byte[] pdf = http.post()
				.uri("/forms/chromium/convert/html")
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(body)
				.retrieve()
				.body(byte[].class);
			if (pdf == null || pdf.length == 0) {
				throw unavailable(null);
			}
			return pdf;
		}
		catch (RestClientException ex) {
			throw unavailable(ex);
		}
	}

	/** One file part of the form: Content-Disposition: form-data; name="files"; filename="..." */
	private static HttpEntity<byte[]> file(String name, byte[] content, MediaType type) {
		HttpHeaders headers = new HttpHeaders();
		headers.setContentDisposition(ContentDisposition.formData().name("files").filename(name).build());
		headers.setContentType(type);
		return new HttpEntity<>(content, headers);
	}

	private static ApiException unavailable(Exception cause) {
		logger.warn("Gotenberg did not produce the PDF", cause);
		return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PRINT_UNAVAILABLE",
				"Le service d'impression ne répond pas. Réessayez dans un instant.");
	}

}
