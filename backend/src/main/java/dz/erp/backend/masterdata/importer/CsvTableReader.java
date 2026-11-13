package dz.erp.backend.masterdata.importer;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;

/**
 * Reads a CSV file, guessing what Excel / LibreOffice users actually produce:
 * <ul>
 *   <li>encoding: UTF-8 with BOM (Excel "CSV UTF-8"), UTF-8 without BOM, else Windows-1252 (Excel "CSV" on a
 *       French Windows). Rule: BOM → UTF-8; bytes that are valid UTF-8 → UTF-8; otherwise Windows-1252. Arabic only
 *       exists in UTF-8 (Windows-1252 has no Arabic letters);</li>
 *   <li>separator: ";" (French Excel) or "," — whichever appears more often in the header line, outside quotes
 *       (";" when equal).</li>
 * </ul>
 * Row numbers are the line numbers (header = 1), as long as no quoted value spans several lines.
 */
final class CsvTableReader {

	static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

	private CsvTableReader() {
	}

	static ImportTable read(byte[] content, int maxRows) {
		String text = decode(content);
		char separator = guessSeparator(firstLine(text));
		CSVFormat format = CSVFormat.DEFAULT.builder()
			.setDelimiter(separator)
			.setIgnoreEmptyLines(false)                       // keeps record numbers = line numbers
			.get();
		List<String> headers = null;
		List<ImportTable.Row> rows = new ArrayList<>();
		try (CSVParser parser = CSVParser.parse(new StringReader(text), format)) {
			for (CSVRecord record : parser) {
				List<String> cells = record.toList();
				if (headers == null) {
					headers = cells;
					continue;
				}
				if (ImportTable.Row.isBlank(cells)) {
					continue;
				}
				rows.add(new ImportTable.Row((int) record.getRecordNumber(), cells));
				if (rows.size() > maxRows) {
					throw ImportFiles.tooManyRows();
				}
			}
		}
		catch (IOException | RuntimeException ex) {
			if (ex instanceof dz.erp.backend.shared.web.ApiException api) {
				throw api;
			}
			throw ImportFiles.unsupported();                   // e.g. a quote never closed
		}
		return new ImportTable(headers == null ? List.of() : headers, rows);
	}

	static String decode(byte[] content) {
		if (content.length >= 3 && (content[0] & 0xFF) == 0xEF && (content[1] & 0xFF) == 0xBB
				&& (content[2] & 0xFF) == 0xBF) {
			return new String(content, 3, content.length - 3, StandardCharsets.UTF_8);
		}
		try {
			return StandardCharsets.UTF_8.newDecoder()
				.onMalformedInput(CodingErrorAction.REPORT)
				.onUnmappableCharacter(CodingErrorAction.REPORT)
				.decode(ByteBuffer.wrap(content))
				.toString();
		}
		catch (CharacterCodingException notUtf8) {
			return new String(content, WINDOWS_1252);
		}
	}

	static char guessSeparator(String headerLine) {
		int semicolons = 0;
		int commas = 0;
		boolean inQuotes = false;
		for (char c : headerLine.toCharArray()) {
			if (c == '"') {
				inQuotes = !inQuotes;
			}
			else if (!inQuotes && c == ';') {
				semicolons++;
			}
			else if (!inQuotes && c == ',') {
				commas++;
			}
		}
		return commas > semicolons ? ',' : ';';
	}

	private static String firstLine(String text) {
		int end = text.indexOf('\n');
		return end < 0 ? text : text.substring(0, end);
	}

}
