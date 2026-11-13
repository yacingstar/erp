package dz.erp.backend.masterdata.importer;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import dz.erp.backend.shared.web.ApiException;
import dz.erp.backend.shared.web.Errors;

import org.springframework.http.HttpStatus;

/**
 * Reads an uploaded file into an {@link ImportTable}, with the file-level checks:
 * <ul>
 *   <li>FILE_TOO_LARGE (413) above {@value #MAX_BYTES} bytes (10 MB);</li>
 *   <li>UNSUPPORTED_FORMAT: only .xlsx (a real xlsx = a ZIP file) and .csv / .txt; old .xls is refused;</li>
 *   <li>EMPTY_FILE: no header line;</li>
 *   <li>TOO_MANY_ROWS above {@value #MAX_ROWS} data rows (the xlsx reader stops reading as soon as it knows).</li>
 * </ul>
 */
final class ImportFiles {

	static final long MAX_BYTES = 10L * 1024 * 1024;

	static final int MAX_ROWS = 20_000;

	private ImportFiles() {
	}

	static ImportTable read(String fileName, byte[] content) {
		if (content.length > MAX_BYTES) {
			throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "Fichier trop volumineux (10 Mo maximum).",
					Map.of("maxBytes", MAX_BYTES));
		}
		String name = fileName == null ? "" : fileName.toLowerCase(Locale.ROOT);
		ImportTable table;
		if (name.endsWith(".xlsx")) {
			if (!isZip(content)) {
				throw unsupported();                       // e.g. an .xls renamed, or not a spreadsheet at all
			}
			table = XlsxTableReader.read(content, MAX_ROWS);
		}
		else if (name.endsWith(".csv") || name.endsWith(".txt")) {
			table = CsvTableReader.read(content, MAX_ROWS);
		}
		else {
			throw unsupported();
		}
		if (table.headers().isEmpty() || ImportTable.Row.isBlank(table.headers())) {
			throw Errors.badRequest("EMPTY_FILE", "Le fichier est vide (pas de ligne d'en-tête).", Map.of());
		}
		return table;
	}

	static ApiException tooManyRows() {
		return Errors.badRequest("TOO_MANY_ROWS", "Trop de lignes : " + MAX_ROWS + " au maximum par fichier.",
				Map.of("maxRows", MAX_ROWS));
	}

	static ApiException unsupported() {
		return Errors.badRequest("UNSUPPORTED_FORMAT", "Format non pris en charge : utilisez .xlsx ou .csv.",
				Map.of("allowed", List.of("xlsx", "csv")));
	}

	/** A .xlsx file is a ZIP archive: it starts with "PK\3\4". */
	private static boolean isZip(byte[] content) {
		return content.length >= 4 && content[0] == 'P' && content[1] == 'K' && content[2] == 3 && content[3] == 4;
	}

}
