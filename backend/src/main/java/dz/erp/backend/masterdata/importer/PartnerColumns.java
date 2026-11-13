package dz.erp.backend.masterdata.importer;

import java.util.ArrayList;
import java.util.List;

import dz.erp.backend.masterdata.partner.PartnerFields;
import dz.erp.backend.shared.web.FieldLimits;

/** The columns shared by the customer and supplier imports, and how to read them. */
final class PartnerColumns {

	static final List<Columns.Spec> COMMON = List.of(
			Columns.Spec.required("code", "Code"),
			Columns.Spec.required("name", "Nom"),
			Columns.Spec.optional("contactName", "Contact"),
			Columns.Spec.optional("address", "Adresse"),
			Columns.Spec.optional("wilaya", "Wilaya"),
			Columns.Spec.optional("commune", "Commune"),
			Columns.Spec.optional("phone", "Téléphone"),
			Columns.Spec.optional("phone2", "Téléphone 2"),
			Columns.Spec.optional("email", "Email"),
			Columns.Spec.optional("rc", "RC"),
			Columns.Spec.optional("nif", "NIF"),
			Columns.Spec.optional("nis", "NIS"),
			Columns.Spec.optional("ai", "AI"));

	static final List<Columns.Spec> TAIL = List.of(
			Columns.Spec.optional("paymentTermsDays", "Délai de paiement (jours)"),
			Columns.Spec.optional("notes", "Notes"));

	private PartnerColumns() {
	}

	static List<Columns.Spec> with(List<Columns.Spec> middle) {
		List<Columns.Spec> all = new ArrayList<>(COMMON);
		all.addAll(middle);
		all.addAll(TAIL);
		return List.copyOf(all);
	}

	/**
	 * The shared fields of one row. {@code current} = the existing partner on update (empty cells keep its values),
	 * null on create. Code is read by the caller.
	 */
	static PartnerFields read(RowChecker check, String code, boolean creating, PartnerFields current) {
		String name = creating ? check.requiredText("name", FieldLimits.NAME) : check.text("name", FieldLimits.NAME);
		String contactName = check.text("contactName", FieldLimits.NAME);
		String address = check.text("address", FieldLimits.TEXT);
		String wilaya = check.text("wilaya", FieldLimits.NAME);
		String commune = check.text("commune", FieldLimits.NAME);
		String phone = check.text("phone", FieldLimits.CODE);
		String phone2 = check.text("phone2", FieldLimits.CODE);
		String email = check.email("email", FieldLimits.TEXT);
		String rc = check.text("rc", FieldLimits.CODE);
		String nif = check.text("nif", FieldLimits.CODE);
		String nis = check.text("nis", FieldLimits.CODE);
		String ai = check.text("ai", FieldLimits.CODE);
		Integer terms = check.wholeNumber("paymentTermsDays", 3650);
		String notes = check.text("notes", FieldLimits.NOTES);
		if (current == null) {
			return new PartnerFields(code, name, contactName, address, wilaya, commune, phone, phone2, email, rc, nif,
					nis, ai, terms == null ? 0 : terms, notes);
		}
		return new PartnerFields(current.code(), pick(name, current.name()), pick(contactName, current.contactName()),
				pick(address, current.address()), pick(wilaya, current.wilaya()), pick(commune, current.commune()),
				pick(phone, current.phone()), pick(phone2, current.phone2()), pick(email, current.email()),
				pick(rc, current.rc()), pick(nif, current.nif()), pick(nis, current.nis()), pick(ai, current.ai()),
				terms == null ? current.paymentTermsDays() : terms, pick(notes, current.notes()));
	}

	static <T> T pick(T fromFile, T current) {
		return fromFile != null ? fromFile : current;
	}

}
