package dz.erp.backend.masterdata.importer;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import dz.erp.backend.masterdata.PartnerOpeningBalances;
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
			Columns.Spec.optional("notes", "Notes"),
			Columns.Spec.optional("openingBalance", "Solde initial"),
			Columns.Spec.optional("openingBalanceDate", "Date solde initial"));

	/** Largest opening balance accepted (NUMERIC(18,2): 16 digits before the decimal point). */
	private static final BigDecimal MIN_OPENING = new BigDecimal("-9999999999999999.99");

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

	/**
	 * The opening balance of a row (columns "Solde initial" / "Date solde initial", report 20), or null when the
	 * amount cell is empty (nothing changes). Positive = the partner owes us (customer) / we owe it (supplier);
	 * negative = the opposite; 0 = remove the existing opening balance. Date empty = today for a new balance, the
	 * current date for an existing one. An existing partner's balance must stay >= the payments allocated to it.
	 */
	static Opening readOpening(RowChecker check, PartnerOpeningBalances balances, PartnerOpeningBalances.Partner kind,
			Long existingId) {
		BigDecimal amount = check.decimal("openingBalance", MIN_OPENING, false, 2, 16);
		LocalDate date = check.date("openingBalanceDate");
		if (amount == null) {
			if (date != null) {
				check.error("openingBalanceDate", "OPENING_BALANCE_REQUIRED", null);
			}
			return null;
		}
		if (existingId != null) {
			Optional<String> refused = balances.checkChange(kind, existingId, amount);
			if (refused.isPresent()) {
				BigDecimal allocated = balances.current(kind, existingId).map(PartnerOpeningBalances.Current::allocated)
					.orElse(BigDecimal.ZERO);
				check.error("openingBalance", refused.get(), RowChecker.params("value", amount, "allocated", allocated));
				return null;
			}
		}
		return new Opening(amount, date);
	}

	/** @param date null = today (new) / unchanged (existing) */
	record Opening(BigDecimal amount, LocalDate date) {
	}

	static <T> T pick(T fromFile, T current) {
		return fromFile != null ? fromFile : current;
	}

}
