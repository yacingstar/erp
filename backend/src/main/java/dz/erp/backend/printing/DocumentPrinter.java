package dz.erp.backend.printing;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.thymeleaf.ITemplateEngine;
import org.thymeleaf.context.Context;

import dz.erp.backend.platform.CompanyDirectory;
import dz.erp.backend.platform.CompanyDirectory.PrintHeader;
import dz.erp.backend.printing.LegalMentions.Text;
import dz.erp.backend.printing.internal.GotenbergClient;
import dz.erp.backend.printing.internal.PrintFormat;
import dz.erp.backend.printing.internal.PrintLabels;
import dz.erp.backend.printing.internal.PrintView;
import dz.erp.backend.shared.time.AlgeriaTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

/**
 * Prints a document as a PDF (public API of the printing module, BLUEPRINT "PDF": Thymeleaf HTML → Gotenberg):
 * <ol>
 *   <li>our company's header (with the logo and the default language) from the platform module;</li>
 *   <li>the {@link PrintDocument} turned into a {@link PrintView} (everything formatted: Latin digits, "1 234,56");
 *       legal mentions from {@link LegalMentions}, amount in words from {@link AmountInWords};</li>
 *   <li>the Thymeleaf template {@code templates/print/document.html} (A4) or {@code ticket.html} (80 mm), with the
 *       shared fragments of {@code layout.html};</li>
 *   <li>the HTML + CSS + embedded fonts (+ logo) sent to Gotenberg, which answers the PDF.</li>
 * </ol>
 * The caller (sales, purchases) checks the permissions and the depot access before calling this.
 * <p>
 * Not {@code @Transactional} on purpose: the company header is read in its own short transaction
 * ({@link CompanyDirectory}), and no database connection is held while Gotenberg works (up to the timeout).
 */
@Service
public class DocumentPrinter {

	/** Files sent with every page (resources/print/...): fonts and stylesheets. */
	private static final List<String> ASSETS = List.of("fonts/NotoSans-Regular.ttf", "fonts/NotoSans-Bold.ttf",
			"fonts/NotoNaskhArabic-Regular.ttf", "fonts/NotoNaskhArabic-Bold.ttf", "print.css", "ticket.css");

	private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm");

	private static final PrintFormat FORMAT = new PrintFormat();

	private static final PrintLabels LABELS = new PrintLabels();

	private static final PrintView.Mentions MENTIONS = new PrintView.Mentions(LegalMentions.DRAFT,
			LegalMentions.CANCELLED, LegalMentions.PAYMENT_METHOD, LegalMentions.STAMP_DUTY);

	private final CompanyDirectory companies;

	private final ITemplateEngine templates;

	private final GotenbergClient gotenberg;

	private final Map<String, byte[]> assets;

	DocumentPrinter(CompanyDirectory companies, ITemplateEngine templates,
			@Value("${erp.gotenberg.url}") String gotenbergUrl,
			@Value("${erp.gotenberg.timeout:30s}") Duration timeout) {
		this.companies = companies;
		this.templates = templates;
		this.gotenberg = new GotenbergClient(gotenbergUrl, timeout);
		this.assets = loadAssets();
	}

	/** An A4 PDF. {@code language} null = the company's default (company.document_language). */
	public byte[] a4(PrintDocument doc, PrintLanguage language) {
		return print(doc, language, "print/document", Map.of("preferCssPageSize", "true", "printBackground", "true"));
	}

	/** An 80 mm counter ticket, one page as long as its content. */
	public byte[] ticket(PrintDocument doc, PrintLanguage language) {
		return print(doc, language, "print/ticket", Map.of("paperWidth", "80mm", "paperHeight", "297mm",
				"singlePage", "true", "marginTop", "0", "marginBottom", "0", "marginLeft", "0", "marginRight", "0",
				"printBackground", "true"));
	}

	/** The HTML only (no Gotenberg): what {@link #a4} would send. For tests and template work. */
	public String html(PrintDocument doc, PrintLanguage language) {
		PrintHeader header = companies.currentPrintHeader();
		return render("print/document", view(doc, header, resolve(language, header)));
	}

	private byte[] print(PrintDocument doc, PrintLanguage language, String template, Map<String, String> options) {
		PrintHeader header = companies.currentPrintHeader();
		PrintView view = view(doc, header, resolve(language, header));
		Map<String, byte[]> files = new LinkedHashMap<>(assets);
		if (view.company().logoFile() != null) {
			files.put(view.company().logoFile(), header.logo());
		}
		return gotenberg.htmlToPdf(render(template, view).getBytes(StandardCharsets.UTF_8), files, options);
	}

	private String render(String template, PrintView view) {
		Context context = new Context(Locale.FRENCH, Map.of("v", view, "t", LABELS, "mentions", MENTIONS));
		return templates.process(template, context);
	}

	private static PrintLanguage resolve(PrintLanguage requested, PrintHeader header) {
		return requested != null ? requested : PrintLanguage.ofSetting(header.documentLanguage());
	}

	// ---------- PrintDocument → PrintView ----------

	static PrintView view(PrintDocument d, PrintHeader h, PrintLanguage language) {
		boolean ar = language != PrintLanguage.FR;
		boolean fr = language != PrintLanguage.AR;
		PrintView.Lang lang = new PrintView.Lang(fr, ar, fr && ar, language == PrintLanguage.AR ? "ar" : "fr",
				language == PrintLanguage.AR ? "rtl" : "ltr");

		String logoFile = h.logo() == null ? null : "image/jpeg".equals(h.logoContentType()) ? "logo.jpg" : "logo.png";
		String address = join(", ", h.address(), h.commune(), h.wilaya());
		PrintView.Company company = new PrintView.Company(h.legalName(), legalForm(h), h.tradeName(), address,
				h.phone(), h.email(), h.rc(), h.nif(), h.nis(), h.ai(), h.rib(), h.bankName(), logoFile,
				h.capitalSocial() == null ? null : FORMAT.amount(h.capitalSocial()) + (fr ? " DA" : " دج"));

		PrintDocument.Party p = d.party();
		PrintView.Party party = new PrintView.Party(d.kind().isSales() ? "customer" : "supplier", p.name(),
				join(", ", p.address(), p.wilaya()), p.rc(), p.nif(), p.nis(), p.ai());

		List<PrintView.Ref> refs = d.references().stream()
			.map(r -> new PrintView.Ref(r.kind().name(), r.number()))
			.toList();

		boolean showDiscount = d.showPrices() && d.lines().stream().anyMatch(l -> FORMAT.nonZero(l.discountPct()));
		boolean showLots = d.lines().stream().anyMatch(l -> l.lotNumber() != null);
		List<PrintView.Line> lines = d.lines().stream()
			.map(l -> new PrintView.Line(String.valueOf(l.lineNo()), l.productCode(),
					fr || blank(l.descriptionAr()) ? l.description() : l.descriptionAr(),
					lang.bilingual() && !blank(l.descriptionAr()) && !l.descriptionAr().equals(l.description())
							? l.descriptionAr() : null,
					l.lotNumber(),
					l.expiryDate() == null ? null : FORMAT.date(l.expiryDate()),
					FORMAT.quantity(l.quantity()), l.unit(), FORMAT.price(l.unitPriceHt()), FORMAT.pct(l.discountPct()),
					FORMAT.pct(l.taxRatePct()), FORMAT.amount(l.lineTotalHt())))
			.toList();

		PrintDocument.Totals t = d.totals();
		PrintView.Totals totals = new PrintView.Totals(FORMAT.amount(t.subtotalHt()), FORMAT.pct(t.globalDiscountPct()),
				FORMAT.amount(t.globalDiscountAmount()), FORMAT.nonZero(t.globalDiscountAmount()),
				FORMAT.amount(t.totalHt()),
				t.taxes().stream()
					.map(x -> new PrintView.Tax(FORMAT.pct(x.ratePct()), FORMAT.amount(x.baseHt()), FORMAT.amount(x.tva())))
					.toList(),
				FORMAT.amount(t.totalTva()), FORMAT.amount(t.stampDuty()), FORMAT.nonZero(t.stampDuty()),
				FORMAT.amount(t.totalTtc()), d.currency() == null ? "DZD" : d.currency());

		// legal mentions (sales documents we issue), then the draft notice
		List<Text> mentions = new ArrayList<>();
		if (d.creditedInvoice() != null) {
			Text of = LegalMentions.CREDIT_NOTE_OF_INVOICE;
			mentions.add(new Text(of.fr() + " " + d.creditedInvoice(), of.ar() + " " + d.creditedInvoice()));
		}
		if (d.kind().isSales()) {
			String regime = d.companyTaxRegime() != null ? d.companyTaxRegime() : h.taxRegime();
			if ("IFU".equals(regime)) {
				mentions.add(LegalMentions.COMPANY_IFU);
			}
			if (p.tvaExempt()) {
				mentions.add(LegalMentions.CUSTOMER_TVA_EXEMPT);
			}
			else if ("IFU".equals(p.taxRegime())) {
				mentions.add(LegalMentions.CUSTOMER_IFU);
			}
		}
		if (d.draft()) {
			mentions.add(LegalMentions.DRAFT_NOTICE);
		}
		if (d.cancelled()) {
			mentions.add(LegalMentions.CANCELLED_NOTICE);
		}

		Text payment = d.paymentMethod() == null ? null : LegalMentions.PAYMENT_METHODS.get(d.paymentMethod());
		BigDecimal words = d.showPrices() ? t.totalTtc() : null;

		String title = fr ? LABELS.fr(d.kind().name()) : LABELS.ar(d.kind().name());
		String footer = join(" · ", h.legalName(), d.draft() ? (fr ? LegalMentions.DRAFT.fr() : LegalMentions.DRAFT.ar())
				: join(" ", title, d.number()));
		// bilingual: "Page 1 / 2" (mixing both words around the numbers reads badly in either direction)
		String page = fr ? LABELS.fr("page") : LABELS.ar("page");

		return new PrintView(lang, company, d.kind().name(), d.draft(), d.cancelled(), d.draft() ? null : d.number(),
				FORMAT.date(d.docDate()),
				d.validatedAt() == null ? null : TIME.format(d.validatedAt().atZone(AlgeriaTime.ZONE)),
				d.dueDate() == null ? null : FORMAT.date(d.dueDate()), d.depotName(), party, refs, d.showPrices(),
				showDiscount, !t.taxes().isEmpty(), showLots, lines, totals, payment,
				words == null ? null : LegalMentions.amountInWordsIntro(d.kind()),
				words == null ? null : AmountInWords.french(words), words == null ? null : AmountInWords.arabic(words),
				List.copyOf(mentions), d.notes(), d.kind() == PrintDocument.Kind.SALES_DELIVERY, footer, page);
	}

	/** The legal form, unless the legal name already ends with it ("Démo SARL" + "SARL" → printed once). */
	private static String legalForm(PrintHeader h) {
		String form = h.legalForm();
		if (form == null || form.isBlank() || h.legalName() == null) {
			return form;
		}
		String name = h.legalName().trim().toUpperCase(Locale.ROOT);
		String upper = form.trim().toUpperCase(Locale.ROOT);
		return name.equals(upper) || name.endsWith(" " + upper) || name.startsWith(upper + " ") ? null : form;
	}

	private static boolean blank(String value) {
		return value == null || value.isBlank();
	}

	/** The non-blank values joined, or null when there are none. */
	private static String join(String separator, String... values) {
		List<String> present = new ArrayList<>();
		for (String value : values) {
			if (value != null && !value.isBlank()) {
				present.add(value.trim());
			}
		}
		return present.isEmpty() ? null : String.join(separator, present);
	}

	private static Map<String, byte[]> loadAssets() {
		Map<String, byte[]> files = new LinkedHashMap<>();
		for (String path : ASSETS) {
			try (InputStream in = new ClassPathResource("print/" + path).getInputStream()) {
				files.put(path.substring(path.lastIndexOf('/') + 1), in.readAllBytes());
			}
			catch (IOException ex) {
				throw new UncheckedIOException("print asset missing: " + path, ex);
			}
		}
		return Map.copyOf(files);
	}

}
