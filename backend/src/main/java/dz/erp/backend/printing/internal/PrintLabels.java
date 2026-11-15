package dz.erp.backend.printing.internal;

import java.util.Map;

import static java.util.Map.entry;

/**
 * The ordinary labels of the printed documents (column titles, field names), French and Arabic. The legal texts are
 * NOT here: they are in {@code printing.LegalMentions}. Templates call {@code t.fr('key')} / {@code t.ar('key')}; an
 * unknown key fails the print (a typo in a template is seen at once by the tests).
 */
public final class PrintLabels {

	private record Label(String fr, String ar) {
	}

	private static final Map<String, Label> LABELS = Map.ofEntries(
			// document titles (also used for the references "Proforma N° ...")
			entry("SALES_INVOICE", new Label("Facture", "فاتورة")),
			entry("SALES_DELIVERY", new Label("Bon de livraison", "وصل التسليم")),
			entry("SALES_PROFORMA", new Label("Facture proforma", "فاتورة شكلية")),
			entry("SALES_CREDIT_NOTE", new Label("Avoir", "إشعار دائن")),
			entry("PURCHASE_ORDER", new Label("Bon de commande", "سند الطلب")),
			entry("ticket", new Label("Ticket de caisse", "وصل الصندوق")),
			// header / meta
			entry("number", new Label("N°", "رقم")),
			entry("date", new Label("Date", "التاريخ")),
			entry("time", new Label("Heure", "الساعة")),
			entry("dueDate", new Label("Échéance", "تاريخ الاستحقاق")),
			entry("depot", new Label("Dépôt", "المخزن")),
			entry("references", new Label("Réf.", "المرجع")),
			entry("customer", new Label("Client", "الزبون")),
			entry("supplier", new Label("Fournisseur", "المورد")),
			entry("phone", new Label("Tél.", "الهاتف")),
			entry("email", new Label("E-mail", "البريد الإلكتروني")),
			entry("rc", new Label("RC", "السجل التجاري")),
			entry("nif", new Label("NIF", "رقم التعريف الجبائي")),
			entry("nis", new Label("NIS", "رقم التعريف الإحصائي")),
			entry("ai", new Label("AI", "رقم المادة")),
			entry("rib", new Label("RIB", "الهوية البنكية")),
			entry("bank", new Label("Banque", "البنك")),
			entry("capitalSocial", new Label("Capital social", "رأس المال الاجتماعي")),
			// lines
			entry("lineNo", new Label("N°", "رقم")),
			entry("code", new Label("Code", "الرمز")),
			entry("designation", new Label("Désignation", "التعيين")),
			entry("lot", new Label("Lot", "الحصة")),
			entry("expiry", new Label("Pér.", "الصلاحية")),
			entry("quantity", new Label("Qté", "الكمية")),
			entry("unit", new Label("Unité", "الوحدة")),
			entry("unitPrice", new Label("P.U. HT", "سعر الوحدة خ.ر")),
			entry("discount", new Label("Remise", "التخفيض")),
			entry("tva", new Label("TVA", "ر.ق.م")),
			entry("amountHt", new Label("Montant HT", "المبلغ خارج الرسم")),
			// totals
			entry("subtotalHt", new Label("Total HT brut", "المجموع خارج الرسم الخام")),
			entry("globalDiscount", new Label("Remise globale", "التخفيض الإجمالي")),
			entry("totalHt", new Label("Total HT", "المجموع خارج الرسم")),
			entry("totalTva", new Label("Total TVA", "مجموع الرسم على القيمة المضافة")),
			entry("totalTtc", new Label("Total TTC", "المجموع بكل الرسوم")),
			entry("tvaBreakdown", new Label("Détail de la TVA", "تفصيل الرسم على القيمة المضافة")),
			entry("rate", new Label("Taux", "النسبة")),
			entry("baseHt", new Label("Base HT", "الأساس خارج الرسم")),
			entry("tvaAmount", new Label("Montant TVA", "مبلغ الرسم")),
			// bottom
			entry("notes", new Label("Observations", "ملاحظات")),
			entry("signature", new Label("Cachet et signature", "الختم والإمضاء")),
			entry("receivedBy", new Label("Reçu par (nom et signature)", "استلمه (الاسم والإمضاء)")),
			entry("thanks", new Label("Merci de votre visite", "شكرا لزيارتكم")),
			entry("page", new Label("Page", "صفحة")));

	public String fr(String key) {
		return label(key).fr();
	}

	public String ar(String key) {
		return label(key).ar();
	}

	private static Label label(String key) {
		Label label = LABELS.get(key);
		if (label == null) {
			throw new IllegalArgumentException("unknown print label: " + key);
		}
		return label;
	}

}
