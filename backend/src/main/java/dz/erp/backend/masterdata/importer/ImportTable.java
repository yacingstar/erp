package dz.erp.backend.masterdata.importer;

import java.util.List;

import dz.erp.backend.shared.web.Inputs;

/**
 * A file read into memory, the same for .xlsx and .csv: the header line and the data rows (completely empty rows
 * are already skipped).
 *
 * @param headers the texts of the first row, as written in the file
 */
record ImportTable(List<String> headers, List<Row> rows) {

	/**
	 * One data row.
	 *
	 * @param number the row number the user sees in Excel / in a text editor (the header is row 1)
	 */
	record Row(int number, List<String> cells) {

		/** The cleaned text of column {@code index} (trimmed, empty = null); null if the row is shorter. */
		String cell(Integer index) {
			if (index == null || index >= cells.size()) {
				return null;
			}
			return Inputs.clean(cells.get(index));
		}

		static boolean isBlank(List<String> cells) {
			return cells.stream().allMatch(c -> Inputs.clean(c) == null);
		}

	}

}
