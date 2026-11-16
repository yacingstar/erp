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
			entry("page", new Label("Page", "صفحة")),
			// payments (report 20): receipt / disbursement voucher
			entry("PAYMENT_IN", new Label("Reçu de paiement", "وصل تسديد")),
			entry("PAYMENT_OUT", new Label("Bon de décaissement", "سند صرف")),
			entry("receivedFrom", new Label("Reçu de", "استلمنا من")),
			entry("paidTo", new Label("Payé à", "دفع إلى")),
			entry("amount", new Label("Montant", "المبلغ")),
			entry("account", new Label("Compte", "الحساب")),
			entry("instrumentNumber", new Label("N° chèque / traite", "رقم الصك / السفتجة")),
			entry("drawer", new Label("Tireur", "الساحب")),
			entry("instrumentStatus", new Label("Situation", "الوضعية")),
			entry("instr.IN_HAND", new Label("En portefeuille", "في المحفظة")),
			entry("instr.DEPOSITED", new Label("Remis à l'encaissement", "مودع للتحصيل")),
			entry("instr.CLEARED", new Label("Encaissé", "محصل")),
			entry("instr.BOUNCED", new Label("Impayé", "غير مدفوع")),
			entry("allocations", new Label("Pièces réglées", "الوثائق المسددة")),
			entry("document", new Label("Pièce", "الوثيقة")),
			entry("PURCHASE_INVOICE", new Label("Facture fournisseur", "فاتورة المورد")),
			entry("openingBalance", new Label("Solde initial", "الرصيد الافتتاحي")),
			entry("allocatedTotal", new Label("Total affecté", "مجموع المبالغ المخصصة")),
			entry("unallocated", new Label("Non affecté (avance)", "غير مخصص (تسبيق)")),
			entry("cashierSignature", new Label("Signature du caissier", "إمضاء أمين الصندوق")),
			entry("partySignature", new Label("Signature du client / fournisseur", "إمضاء الزبون / المورد")),
			// statements (relevés de compte)
			entry("STATEMENT_CUSTOMER", new Label("Relevé de compte client", "كشف حساب الزبون")),
			entry("STATEMENT_SUPPLIER", new Label("Relevé de compte fournisseur", "كشف حساب المورد")),
			entry("period", new Label("Période", "الفترة")),
			entry("debit", new Label("Débit", "مدين")),
			entry("credit", new Label("Crédit", "دائن")),
			entry("balance", new Label("Solde", "الرصيد")),
			entry("openingLine", new Label("Solde au début de la période", "الرصيد في بداية الفترة")),
			entry("closingLine", new Label("Solde à la fin de la période", "الرصيد في نهاية الفترة")),
			entry("totals", new Label("Totaux de la période", "مجاميع الفترة")),
			entry("stmt.OPENING_BALANCE", new Label("Solde initial", "الرصيد الافتتاحي")),
			entry("stmt.INVOICE", new Label("Facture", "فاتورة")),
			entry("stmt.CREDIT_NOTE", new Label("Avoir", "إشعار دائن")),
			entry("stmt.PAYMENT", new Label("Règlement", "تسديد")),
			entry("stmt.REFUND", new Label("Remboursement", "استرداد")),
			entry("stmt.BOUNCE", new Label("Impayé", "عدم الدفع")),
			entry("stmt.CANCELLATION", new Label("Annulation de règlement", "إلغاء التسديد")));

	/**
	 * THE place that says how a currency is written on a printed document: DZD = « DA » in French (and on bilingual
	 * pages, whose amounts follow the French side) and « دج » on Arabic pages. Every amount with a currency (totals,
	 * capital social, receipts, statements) goes through here. Another currency prints its ISO code.
	 */
	private static final Map<String, Label> CURRENCIES = Map.of("DZD", new Label("DA", "دج"));

	public String fr(String key) {
		return label(key).fr();
	}

	/** "DA" / "دج" for DZD ({@code arabicPage} = a page in Arabic only); other currencies: their code. */
	public String currency(String code, boolean arabicPage) {
		String iso = code == null ? "DZD" : code;
		Label label = CURRENCIES.get(iso);
		if (label == null) {
			return iso;
		}
		return arabicPage ? label.ar() : label.fr();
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
