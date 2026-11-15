package dz.erp.backend.masterdata.importer;

import java.util.List;
import java.util.Map;

/**
 * The answer of POST /api/masterdata/import/{type} (preview and commit).
 *
 * @param totalRows       data rows read (empty rows not counted)
 * @param toCreate        rows that create a new product / customer / supplier
 * @param toUpdate        rows that update an existing one (only with onExisting=update)
 * @param rowsWithErrors  rows with at least one error
 * @param errorCount      all errors
 * @param errors          the first {@value #MAX_LISTED_ERRORS} errors, in row order
 * @param errorsTruncated true if more errors exist than listed
 * @param newFamilies     product families that will be (preview) / were (commit) created
 * @param committed       true only after a successful commit
 */
public record ImportReport(String type, String mode, String onExisting, int totalRows, int toCreate, int toUpdate,
		int rowsWithErrors, int errorCount, List<RowError> errors, boolean errorsTruncated, List<String> newFamilies,
		boolean committed) {

	static final int MAX_LISTED_ERRORS = 1000;

	/**
	 * One problem in one cell.
	 *
	 * @param row    the row number as seen in Excel (header = 1)
	 * @param column the column header as written in the file
	 * @param code   REQUIRED, TOO_LONG, INVALID_NUMBER, OUT_OF_RANGE, TOO_MANY_DECIMALS, INVALID_VALUE,
	 *               INVALID_EMAIL, UNKNOWN_REFERENCE, ARCHIVED_REFERENCE, DUPLICATE_CODE, DUPLICATE_BARCODE,
	 *               DUPLICATE_IN_FILE, PACKAGING_INCOMPLETE, PERMISSION_REQUIRED; opening balances (report 20):
	 *               INVALID_DATE, OPENING_BALANCE_REQUIRED (a date without amount), OPENING_BALANCE_BELOW_ALLOCATED,
	 *               OPENING_BALANCE_ALLOCATED (params value + allocated)
	 * @param params details for the message (max length, the value, the first row of a duplicate...)
	 */
	public record RowError(int row, String column, String code, Map<String, Object> params) {
	}

}
