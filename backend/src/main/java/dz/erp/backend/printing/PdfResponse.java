package dz.erp.backend.printing;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The HTTP answer of every PDF endpoint: application/pdf, shown in the browser (inline), never cached. */
public final class PdfResponse {

	private PdfResponse() {
	}

	/** @param fileName the name the browser proposes when the user saves it ("FA-2026-000012.pdf") */
	public static ResponseEntity<byte[]> inline(byte[] pdf, String fileName) {
		return ResponseEntity.ok()
			.contentType(MediaType.APPLICATION_PDF)
			.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(fileName).build().toString())
			.cacheControl(CacheControl.noStore())
			.body(pdf);
	}

	/** "FA-2026-000012.pdf", or "brouillon-42.pdf" for a draft (no number). */
	public static String fileName(PrintDocument doc, long id) {
		return (doc.draft() || doc.number() == null ? "brouillon-" + id : doc.number()) + ".pdf";
	}

}
