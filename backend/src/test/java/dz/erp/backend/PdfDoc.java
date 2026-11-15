package dz.erp.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;

import org.springframework.test.web.servlet.MvcResult;

/**
 * A PDF answered by the API, read with PDFBox (test dependency): status, content type, bytes, the extracted text
 * (no-break spaces turned into spaces, whitespace collapsed, so "1 234,56" can be searched), pages, images.
 */
public record PdfDoc(int status, String contentType, String contentDisposition, byte[] bytes, String text, int pages,
		int images, String error) {

	public static PdfDoc of(MvcResult result) {
		int status = result.getResponse().getStatus();
		byte[] bytes = result.getResponse().getContentAsByteArray();
		String type = result.getResponse().getContentType();
		String disposition = result.getResponse().getHeader("Content-Disposition");
		if (status != 200 || type == null || !type.startsWith("application/pdf")) {
			return new PdfDoc(status, type, disposition, bytes, null, 0, 0, new String(bytes, StandardCharsets.UTF_8));
		}
		try (PDDocument doc = Loader.loadPDF(bytes)) {
			String text = new PDFTextStripper().getText(doc);
			int images = 0;
			for (PDPage page : doc.getPages()) {
				images += images(page.getResources());
			}
			return new PdfDoc(status, type, disposition, bytes, normalize(text), doc.getNumberOfPages(), images, null);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** A 200 application/pdf answer with content. */
	public PdfDoc assertPdf() {
		assertThat(status).as("status (%s)", error).isEqualTo(200);
		assertThat(contentType).startsWith("application/pdf");
		assertThat(bytes.length).isGreaterThan(1000);
		assertThat(new String(bytes, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
		return this;
	}

	/** The error code of a JSON error answer. */
	public String code() {
		if (error == null) {
			return null;
		}
		int i = error.indexOf("\"code\":\"");
		return i < 0 ? null : error.substring(i + 8, error.indexOf('"', i + 8));
	}

	/** True if the text contains Arabic letters (base block or presentation forms). */
	public boolean hasArabic() {
		return text != null && text.codePoints().anyMatch(c -> (c >= 0x0600 && c <= 0x06FF)
				|| (c >= 0xFB50 && c <= 0xFDFF) || (c >= 0xFE70 && c <= 0xFEFF));
	}

	/**
	 * The amount next to the Arabic currency word « دج » (report 20, PART 0). PDFBox writes a right-to-left run in any
	 * order (the word before or after the number, its two letters in either order): spaces are removed and the four
	 * orders accepted. {@code amount} without spaces, e.g. "1442,28".
	 */
	public boolean hasArabicAmount(String amount) {
		String compact = text == null ? "" : text.replace(" ", "");
		return compact.contains("دج" + amount) || compact.contains(amount + "دج") || compact.contains("جد" + amount)
				|| compact.contains(amount + "جد");
	}

	public static String normalize(String text) {
		return text.replace(' ', ' ').replace(' ', ' ').replaceAll("\\s+", " ").trim();
	}

	private static int images(PDResources resources) throws IOException {
		if (resources == null) {
			return 0;
		}
		int count = 0;
		for (COSName name : resources.getXObjectNames()) {
			var object = resources.getXObject(name);
			if (object instanceof PDImageXObject) {
				count++;
			}
			else if (object instanceof org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject form) {
				count += images(form.getResources());
			}
		}
		return count;
	}

}
