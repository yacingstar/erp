package dz.erp.backend.reports;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

import static java.util.Map.entry;

/**
 * Texts of the Excel files, in French and Arabic (the user's language, {@code ?lang=fr|ar}; any other value, such as
 * the English interface's {@code en}, gives French: exports stay French / Arabic for legal use). The Arabic texts reuse
 * the screens' / printed documents' words where they exist; the others are to be checked by a native speaker
 * (BLUEPRINT "Arabic review"). {@code {0}}, {@code {1}}: values put in by {@link #get(String, Object...)}.
 */
final class ReportLabels {

	private record Text(String fr, String ar) {
	}

	private static final Map<String, Text> TEXTS = Map.ofEntries(
			// titles
			entry("title.sales", new Text("Ventes", "المبيعات")),
			entry("title.margins", new Text("Marges", "الهوامش")),
			entry("title.purchases", new Text("Achats", "المشتريات")),
			entry("title.stockMoves", new Text("Mouvements de stock", "حركات المخزون")),
			entry("title.cashJournal", new Text("Journal de caisse", "يومية الصندوق")),
			entry("title.salesJournal", new Text("Journal des ventes", "يومية المبيعات")),
			entry("title.purchaseJournal", new Text("Journal des achats", "يومية المشتريات")),
			entry("title.paymentsJournal", new Text("Journal des encaissements / décaissements", "يومية المقبوضات / المدفوعات")),
			entry("title.vat", new Text("État de TVA", "كشف الرسم على القيمة المضافة")),
			entry("title.customersYear", new Text("État clients annuel", "الكشف السنوي للزبائن")),
			entry("period", new Text("Période : du {0} au {1}", "الفترة: من {0} إلى {1}")),
			entry("year", new Text("Année : {0}", "السنة: {0}")),
			entry("company", new Text("Société : {0}", "الشركة: {0}")),
			entry("depots", new Text("Dépôts : {0}", "المستودعات: {0}")),
			entry("groupedBy", new Text("Regroupé par : {0}", "مجمعة حسب: {0}")),
			// dimensions
			entry("dim.DAY", new Text("Jour", "اليوم")),
			entry("dim.MONTH", new Text("Mois", "الشهر")),
			entry("dim.CUSTOMER", new Text("Client", "الزبون")),
			entry("dim.PRODUCT", new Text("Produit", "المنتج")),
			entry("dim.FAMILY", new Text("Famille", "العائلة")),
			entry("dim.DEPOT", new Text("Dépôt", "المستودع")),
			entry("dim.CREATED_BY", new Text("Créé par", "أنشئ بواسطة")),
			entry("dim.VALIDATED_BY", new Text("Validé par", "صودق عليه بواسطة")),
			entry("dim.SUPPLIER", new Text("Fournisseur", "المورد")),
			entry("dim.TYPE", new Text("Type de mouvement", "نوع الحركة")),
			entry("noFamily", new Text("Sans famille", "بدون عائلة")),
			entry("unknown", new Text("Inconnu", "غير معروف")),
			// columns
			entry("code", new Text("Code", "الرمز")),
			entry("quantity", new Text("Quantité", "الكمية")),
			entry("unit", new Text("Unité", "الوحدة")),
			entry("documents", new Text("Nb documents", "عدد الوثائق")),
			entry("ht", new Text("Montant HT", "المبلغ خارج الرسم")),
			entry("tva", new Text("TVA", "ر.ق.م")),
			entry("ttc", new Text("TTC (hors timbre)", "بكل الرسوم (دون الطابع)")),
			entry("salesHt", new Text("CA HT", "رقم الأعمال خارج الرسم")),
			entry("cost", new Text("Coût", "التكلفة")),
			entry("margin", new Text("Marge", "الهامش")),
			entry("marginPct", new Text("Marge %", "الهامش %")),
			entry("moves", new Text("Nb mouvements", "عدد الحركات")),
			entry("qtyIn", new Text("Qté entrée", "الكمية الداخلة")),
			entry("qtyOut", new Text("Qté sortie", "الكمية الخارجة")),
			entry("qtyNet", new Text("Qté nette", "صافي الكمية")),
			entry("valueIn", new Text("Valeur entrée", "قيمة الداخل")),
			entry("valueOut", new Text("Valeur sortie", "قيمة الخارج")),
			entry("valueNet", new Text("Valeur nette", "صافي القيمة")),
			entry("total", new Text("Total", "المجموع")),
			// cash journal
			entry("at", new Text("Date / heure", "التاريخ / الساعة")),
			entry("type", new Text("Type", "النوع")),
			entry("label", new Text("Libellé", "البيان")),
			entry("reference", new Text("Référence", "المرجع")),
			entry("partner", new Text("Tiers", "الطرف")),
			entry("amountIn", new Text("Entrée", "مدخول")),
			entry("amountOut", new Text("Sortie", "مخروج")),
			entry("balance", new Text("Solde", "الرصيد")),
			entry("openingAmount", new Text("Fond d'ouverture", "رصيد الافتتاح")),
			entry("expected", new Text("Attendu", "المتوقع")),
			entry("counted", new Text("Compté", "المعدود")),
			entry("difference", new Text("Écart", "الفرق")),
			entry("cashBox", new Text("Caisse : {0}", "الصندوق: {0}")),
			entry("openingBalance", new Text("Solde au début de la période", "الرصيد في بداية الفترة")),
			entry("closingBalance", new Text("Solde à la fin de la période", "الرصيد في نهاية الفترة")),
			entry("row.SESSION_OPEN", new Text("Ouverture de session", "فتح الحصة")),
			entry("row.SESSION_CLOSE", new Text("Clôture de session", "غلق الحصة")),
			entry("adjustment", new Text("Écart de caisse", "فرق الصندوق")),
			entry("reversal", new Text("Annulation", "إلغاء")),
			entry("kind.PAYMENT_IN", new Text("Encaissement", "تحصيل")),
			entry("kind.PAYMENT_OUT", new Text("Décaissement", "دفع")),
			entry("kind.TRANSFER_IN", new Text("Virement reçu", "تحويل وارد")),
			entry("kind.TRANSFER_OUT", new Text("Virement émis", "تحويل صادر")),
			entry("kind.EXPENSE", new Text("Dépense", "مصروف")),
			entry("kind.OTHER_IN", new Text("Autre entrée", "مدخول آخر")),
			entry("kind.OTHER_OUT", new Text("Autre sortie", "مخروج آخر")),
			// stock move types (same words as the stock screens)
			entry("move.PURCHASE_IN", new Text("Entrée achat", "دخول شراء")),
			entry("move.SALE_RETURN_IN", new Text("Retour client", "إرجاع زبون")),
			entry("move.INITIAL_IN", new Text("Stock initial", "مخزون أولي")),
			entry("move.ADJUSTMENT_IN", new Text("Ajustement +", "تسوية +")),
			entry("move.TRANSFER_IN", new Text("Transfert entrant", "تحويل وارد")),
			entry("move.PURCHASE_RETURN_OUT", new Text("Retour fournisseur", "إرجاع للمورد")),
			entry("move.SALE_OUT", new Text("Sortie vente", "خروج بيع")),
			entry("move.TRANSFER_OUT", new Text("Transfert sortant", "تحويل صادر")),
			entry("move.ADJUSTMENT_OUT", new Text("Ajustement −", "تسوية −")),
			// journals
			entry("date", new Text("Date", "التاريخ")),
			entry("number", new Text("N°", "الرقم")),
			entry("doc.INVOICE", new Text("Facture", "فاتورة")),
			entry("doc.CREDIT_NOTE", new Text("Avoir", "إشعار دائن")),
			entry("sourceInvoice", new Text("Facture d'origine", "الفاتورة الأصلية")),
			entry("customer", new Text("Client", "الزبون")),
			entry("supplier", new Text("Fournisseur", "المورد")),
			entry("nif", new Text("NIF", "رقم التعريف الجبائي")),
			entry("rc", new Text("RC", "السجل التجاري")),
			entry("ai", new Text("AI", "رقم المادة")),
			entry("address", new Text("Adresse", "العنوان")),
			entry("htRate", new Text("HT {0} %", "خارج الرسم {0} %")),
			entry("tvaRate", new Text("TVA {0} %", "ر.ق.م {0} %")),
			entry("stampDuty", new Text("Droit de timbre", "حق الطابع")),
			entry("totalHt", new Text("Total HT", "المجموع خارج الرسم")),
			entry("totalTva", new Text("Total TVA", "مجموع ر.ق.م")),
			entry("totalTtc", new Text("Total TTC", "المجموع بكل الرسوم")),
			entry("paymentMethod", new Text("Mode de paiement", "طريقة الدفع")),
			entry("supplierInvoiceNumber", new Text("N° facture fournisseur", "رقم فاتورة المورد")),
			entry("supplierInvoiceDate", new Text("Date facture fournisseur", "تاريخ فاتورة المورد")),
			entry("deductible", new Text("TVA déductible", "رسم قابل للخصم")),
			entry("yes", new Text("Oui", "نعم")),
			entry("no", new Text("Non (IFU)", "لا (ض.ج.و)")),
			entry("method.CASH", new Text("Espèces", "نقدا")),
			entry("method.CHEQUE", new Text("Chèque", "شيك")),
			entry("method.TRAITE", new Text("Traite", "سفتجة")),
			entry("method.TRANSFER", new Text("Virement", "تحويل")),
			entry("method.CARD", new Text("Carte", "بطاقة")),
			entry("method.TERM", new Text("À terme", "لأجل")),
			// payments journal
			entry("direction", new Text("Sens", "الاتجاه")),
			entry("direction.IN", new Text("Encaissement", "تحصيل")),
			entry("direction.OUT", new Text("Décaissement", "دفع")),
			entry("method", new Text("Mode", "الطريقة")),
			entry("instrumentNumber", new Text("N° chèque / traite", "رقم الشيك / السفتجة")),
			entry("instrumentBank", new Text("Banque", "البنك")),
			entry("dueDate", new Text("Échéance", "تاريخ الاستحقاق")),
			entry("instrumentStatus", new Text("État", "الحالة")),
			entry("status.IN_HAND", new Text("En portefeuille", "في المحفظة")),
			entry("status.DEPOSITED", new Text("Remis à l'encaissement", "مودع للتحصيل")),
			entry("status.CLEARED", new Text("Encaissé", "محصل")),
			entry("status.BOUNCED", new Text("Impayé", "غير مدفوع")),
			entry("amount", new Text("Montant", "المبلغ")),
			entry("account", new Text("Compte", "الحساب")),
			entry("allocations", new Text("Factures réglées", "الفواتير المسددة")),
			entry("allocatedOpening", new Text("Solde initial", "الرصيد الافتتاحي")),
			entry("totalIn", new Text("Total encaissements (hors impayés)", "مجموع المقبوضات (دون غير المدفوعة)")),
			entry("totalOut", new Text("Total décaissements (hors impayés)", "مجموع المدفوعات (دون غير المدفوعة)")),
			// TVA summary
			entry("rate", new Text("Taux %", "النسبة %")),
			entry("salesBase", new Text("Base HT ventes", "أساس المبيعات خارج الرسم")),
			entry("collected", new Text("TVA collectée", "الرسم المحصل")),
			entry("purchasesBase", new Text("Base HT achats", "أساس المشتريات خارج الرسم")),
			entry("deductibleTva", new Text("TVA déductible", "الرسم القابل للخصم")),
			entry("rateBalance", new Text("Solde", "الرصيد")),
			entry("netToPay", new Text("TVA nette à payer", "الرسم الصافي الواجب دفعه")),
			entry("vatCredit", new Text("Crédit de TVA (à reporter)", "فائض الرسم (يرحل)")),
			entry("stampCollected", new Text("Droit de timbre collecté (pour information)", "حق الطابع المحصل (للعلم)")),
			entry("regime", new Text("Régime fiscal : {0}", "النظام الجبائي: {0}")),
			entry("regime.NORMAL", new Text("réel (NORMAL)", "النظام الحقيقي")),
			entry("regime.IFU", new Text("IFU (impôt forfaitaire unique)", "الضريبة الجزافية الوحيدة")),
			entry("ifu", new Text("Société soumise au régime de l'IFU : la TVA ne s'applique pas (aucune TVA collectée, aucune TVA déductible). Rien à déclarer au titre de la TVA pour ce mois.",
					"الشركة خاضعة لنظام الضريبة الجزافية الوحيدة: الرسم على القيمة المضافة لا يطبق (لا رسم محصل ولا رسم قابل للخصم). لا شيء يصرح به لهذا الشهر بعنوان هذا الرسم.")),
			entry("vatNote", new Text("Ventes : factures - avoirs validés du mois. Achats : factures - avoirs fournisseurs validés du mois, TVA déductible seulement pour les documents validés au régime NORMAL. À vérifier par le comptable.",
					"المبيعات: الفواتير - الإشعارات الدائنة المصادق عليها خلال الشهر. المشتريات: فواتير - إشعارات الموردين المصادق عليها، الرسم قابل للخصم فقط للوثائق المصادق عليها في النظام الحقيقي. يراجعه المحاسب.")),
			entry("ttcWithStamp", new Text("TTC", "بكل الرسوم")));

	private ReportLabels() {
	}

	/** "ar" = Arabic, anything else = French. */
	static boolean isArabic(String lang) {
		return lang != null && lang.trim().equalsIgnoreCase("ar");
	}

	static String get(String lang, String key, Object... values) {
		Text text = TEXTS.get(key);
		if (text == null) {
			throw new IllegalArgumentException("no report label " + key);
		}
		String result = isArabic(lang) ? text.ar() : text.fr();
		for (int i = 0; i < values.length; i++) {
			result = result.replace("{" + i + "}", String.valueOf(values[i]));
		}
		return result;
	}

	/** A label that may not exist ({@code prefix.value}); null for a null value, the value itself when unknown. */
	static String of(String lang, String prefix, String value) {
		if (value == null) {
			return null;
		}
		return TEXTS.containsKey(prefix + "." + value) ? get(lang, prefix + "." + value) : value;
	}

	/** 1234.5 → "1 234,50" (French way, also used in Arabic files: Latin digits, as on the screens). */
	static String amount(BigDecimal value) {
		String plain = value.setScale(2, RoundingMode.HALF_UP).toPlainString();
		boolean negative = plain.startsWith("-");
		String digits = negative ? plain.substring(1) : plain;
		String integer = digits.substring(0, digits.indexOf('.'));
		String grouped = integer.replaceAll("\\B(?=(\\d{3})+(?!\\d))", " ");
		return (negative ? "-" : "") + grouped + "," + digits.substring(digits.indexOf('.') + 1);
	}

	/** 19.00 → "19", 9.50 → "9,5". */
	static String rate(BigDecimal value) {
		return value.stripTrailingZeros().toPlainString().replace('.', ',');
	}

	/** 2026-11-03 → "03/11/2026". */
	static String date(java.time.LocalDate value) {
		return value.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
	}

}
