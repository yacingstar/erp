package dz.erp.backend.shared.web;

/**
 * Maximum lengths of text fields (the columns are TEXT, unlimited: these limits keep the data sane and are the same
 * for the API and the import). Used in {@code @Size(max = FieldLimits.NAME)}.
 */
public final class FieldLimits {

	public static final int CODE = 50;

	public static final int BARCODE = 50;

	public static final int NAME = 200;

	/** Address, contact, e-mail, fiscal ids... */
	public static final int TEXT = 500;

	public static final int NOTES = 2000;

	private FieldLimits() {
	}

}
