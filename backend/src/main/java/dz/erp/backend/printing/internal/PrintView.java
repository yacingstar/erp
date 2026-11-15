package dz.erp.backend.printing.internal;

import java.util.List;

import dz.erp.backend.printing.LegalMentions.Text;

/**
 * What the templates see (variable {@code v}): one document, ALREADY formatted (strings), so the templates have no
 * logic beyond "show this section or not". Built by {@code printing.DocumentPrinter}.
 *
 * @param titleKey    label key of the title (SALES_INVOICE...)
 * @param number      null on a draft (a draft has no legal number)
 * @param cancelled   a cancelled document: "ANNULÉ / ملغى" watermark (it keeps its number)
 * @param time        HH:mm of the validation (counter ticket), may be null
 * @param showTva     the document charges TVA (no TVA % column nor breakdown for an exempt / IFU document)
 * @param showLots    a line has a lot (the lot is printed under the designation)
 * @param wordsIntro  null = no amount in words (no prices shown)
 * @param receivedBy  a "received by" signature box (delivery notes)
 * @param footerLeft  bottom of every page: company + document; {@code pageLabel} = "Page" / "صفحة" / both
 */
public record PrintView(Lang lang, Company company, String titleKey, boolean draft, boolean cancelled, String number, String date,
		String time, String dueDate, String depot, Party party, List<Ref> references, boolean showPrices,
		boolean showDiscount, boolean showTva, boolean showLots, List<Line> lines, Totals totals, Text paymentMethod,
		Text wordsIntro, String wordsFr, String wordsAr, List<Text> mentions, String notes, boolean receivedBy,
		String footerLeft, String pageLabel) {

	/** @param fr show French texts; {@code ar} Arabic ones (both = bilingual); dir = ltr / rtl */
	public record Lang(boolean fr, boolean ar, boolean bilingual, String htmlLang, String dir) {
	}

	/**
	 * @param logoFile      name of the logo file sent with the page (logo.png / logo.jpg), or null
	 * @param capitalSocial "1 000 000,00 DA" (formatted with its currency word), or null = not printed
	 */
	public record Company(String legalName, String legalForm, String tradeName, String address, String phone,
			String email, String rc, String nif, String nis, String ai, String rib, String bank, String logoFile,
			String capitalSocial) {
	}

	/** @param labelKey customer / supplier */
	public record Party(String labelKey, String name, String address, String rc, String nif, String nis, String ai) {
	}

	/** @param kindKey label key of the referenced document's type */
	public record Ref(String kindKey, String number) {
	}

	/**
	 * @param description   the designation in the page language (Arabic page: the Arabic name, else the French one)
	 * @param descriptionAr bilingual pages only: the Arabic name under the French one (null = none)
	 */
	public record Line(String no, String code, String description, String descriptionAr, String lot, String expiry, String quantity,
			String unit, String unitPrice, String discount, String tva, String total) {
	}

	public record Totals(String subtotalHt, String discountPct, String discountAmount, boolean hasDiscount,
			String totalHt, List<Tax> taxes, String totalTva, String stampDuty, boolean hasStampDuty, String totalTtc,
			String currency) {
	}

	public record Tax(String rate, String base, String tva) {
	}

	/** The fixed legal texts the templates need (variable {@code mentions}). */
	public record Mentions(Text draft, Text cancelled, Text paymentMethod, Text stampDuty) {
	}

}
