package dz.erp.backend.printing;

import java.util.Map;

/**
 * THE place for the legal texts printed on documents, in French and Arabic. Change a text here only (the templates
 * use these keys). Every text here is in the BLUEPRINT accountant checklist ("check the legal mentions printed on
 * invoices"): to be confirmed by the accountant before the first real invoice.
 * <ul>
 *   <li>{@link #COMPANY_IFU}: our company is under the IFU regime (it charges no TVA);</li>
 *   <li>{@link #CUSTOMER_TVA_EXEMPT}: the customer is TVA-exempt;</li>
 *   <li>{@link #CUSTOMER_IFU}: the customer is under the IFU regime (no TVA charged, BLUEPRINT Group 3);</li>
 *   <li>the "amount in words" sentence of each document ({@link #amountInWordsIntro(PrintDocument.Kind)});</li>
 *   <li>the label of the payment method line ({@link #PAYMENT_METHOD}) and of the stamp duty line
 *       ({@link #STAMP_DUTY}, printed only when the duty is above 0);</li>
 *   <li>the reference of a credit note to its invoice ({@link #CREDIT_NOTE_OF_INVOICE});</li>
 *   <li>the draft watermark ({@link #DRAFT}): a draft is not a legal document and has no number;</li>
 *   <li>the cancelled watermark ({@link #CANCELLED}): a cancelled proforma / delivery note / order printed again;</li>
 *   <li>payments (report 20): the amount-in-words sentences of a receipt / disbursement voucher
 *       ({@link #RECEIPT_IN_WORDS}, {@link #RECEIPT_OUT_WORDS}) and the bounced notice ({@link #RECEIPT_BOUNCED}).</li>
 * </ul>
 */
public final class LegalMentions {

	/** One text in both languages. */
	public record Text(String fr, String ar) {
	}

	public static final Text COMPANY_IFU = new Text(
			"Non assujetti à la TVA – régime de l'impôt forfaitaire unique (IFU)",
			"غير خاضع للرسم على القيمة المضافة – نظام الضريبة الجزافية الوحيدة (IFU)");

	public static final Text CUSTOMER_TVA_EXEMPT = new Text(
			"Client exonéré de TVA : vente en exonération de la TVA",
			"زبون معفى من الرسم على القيمة المضافة: بيع معفى من الرسم على القيمة المضافة");

	public static final Text CUSTOMER_IFU = new Text(
			"Client soumis au régime de l'IFU : TVA non facturée",
			"زبون خاضع لنظام الضريبة الجزافية الوحيدة: الرسم على القيمة المضافة غير مفوتر");

	public static final Text PAYMENT_METHOD = new Text("Mode de règlement", "طريقة الدفع");

	public static final Text STAMP_DUTY = new Text("Droit de timbre", "حق الطابع");

	public static final Text CREDIT_NOTE_OF_INVOICE = new Text("Avoir sur la facture N°", "إشعار دائن عن الفاتورة رقم");

	public static final Text DRAFT = new Text("BROUILLON", "مسودة");

	/** Watermark of a cancelled document (printed again, e.g. for the archive): it has no value any more. */
	public static final Text CANCELLED = new Text("ANNULÉ", "ملغى");

	public static final Text CANCELLED_NOTICE = new Text("Document annulé – sans valeur", "وثيقة ملغاة – بدون قيمة");

	public static final Text DRAFT_NOTICE = new Text("Document non validé – sans valeur légale",
			"وثيقة غير مؤكدة – بدون قيمة قانونية");

	/** Payment methods (sales_document.payment_method / purchase_document.payment_method). */
	public static final Map<String, Text> PAYMENT_METHODS = Map.of(
			"CASH", new Text("Espèces", "نقدا"),
			"CHEQUE", new Text("Chèque", "صك"),
			"TRANSFER", new Text("Virement", "تحويل بنكي"),
			"CARD", new Text("Carte bancaire", "بطاقة بنكية"),
			"TRAITE", new Text("Traite", "سفتجة"),
			"TERM", new Text("À terme", "لأجل"));

	/** The amount-in-words sentence of a payment receipt (IN) / disbursement voucher (OUT), report 20. */
	public static final Text RECEIPT_IN_WORDS = new Text("Arrêté le présent reçu à la somme de :",
			"أوقف هذا الوصل على مبلغ:");

	public static final Text RECEIPT_OUT_WORDS = new Text("Arrêté le présent bon de décaissement à la somme de :",
			"أوقف سند الصرف هذا على مبلغ:");

	/** Printed on a receipt whose cheque / traite bounced: the payment no longer counts. */
	public static final Text RECEIPT_BOUNCED = new Text("Chèque / traite impayé : ce règlement est sans effet",
			"صك / سفتجة غير مدفوعة: هذا التسديد بدون أثر");

	private static final Map<PrintDocument.Kind, Text> AMOUNT_IN_WORDS = Map.of(
			PrintDocument.Kind.SALES_INVOICE, new Text("Arrêtée la présente facture à la somme de :",
					"أوقفت هذه الفاتورة على مبلغ:"),
			PrintDocument.Kind.SALES_PROFORMA, new Text("Arrêtée la présente facture proforma à la somme de :",
					"أوقفت هذه الفاتورة الشكلية على مبلغ:"),
			PrintDocument.Kind.SALES_DELIVERY, new Text("Arrêté le présent bon de livraison à la somme de :",
					"أوقف وصل التسليم هذا على مبلغ:"),
			PrintDocument.Kind.SALES_CREDIT_NOTE, new Text("Arrêté le présent avoir à la somme de :",
					"أوقف هذا الإشعار الدائن على مبلغ:"),
			PrintDocument.Kind.PURCHASE_ORDER, new Text("Arrêté le présent bon de commande à la somme de :",
					"أوقف سند الطلب هذا على مبلغ:"));

	private LegalMentions() {
	}

	/** "Arrêtée la présente facture à la somme de :" and the like, followed by the amount in words. */
	public static Text amountInWordsIntro(PrintDocument.Kind kind) {
		return AMOUNT_IN_WORDS.get(kind);
	}

}
