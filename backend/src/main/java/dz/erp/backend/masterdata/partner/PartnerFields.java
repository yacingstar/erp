package dz.erp.backend.masterdata.partner;

/**
 * Contact and fiscal fields shared by customers and suppliers, already cleaned (trimmed, empty = null).
 * Built from the API request or from an import row.
 */
public record PartnerFields(String code, String name, String contactName, String address, String wilaya,
		String commune, String phone, String phone2, String email, String rc, String nif, String nis, String ai,
		int paymentTermsDays, String notes) {
}
