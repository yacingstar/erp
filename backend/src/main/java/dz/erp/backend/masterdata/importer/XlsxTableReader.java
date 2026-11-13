package dz.erp.backend.masterdata.importer;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.util.XMLHelper;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler;
import org.apache.poi.xssf.usermodel.XSSFComment;
import org.xml.sax.InputSource;
import org.xml.sax.XMLReader;

/**
 * Reads the FIRST sheet of a .xlsx file with Apache POI's streaming ("event") API: the sheet XML is read row by row
 * instead of building the whole workbook in memory, and reading stops as soon as there are too many rows.
 * <p>
 * Numbers are returned as plain text ("12.5", "6130000000017"), not as Excel displays them ("12,50", "6,13E+12"),
 * so the import parses them the same way as CSV values. Text cells (including Arabic) come back as written.
 */
final class XlsxTableReader {

	/** Zip-bomb guard: no part of the file may expand above 200 MB (POI also refuses extreme compression ratios). */
	private static final long MAX_ENTRY_BYTES = 200L * 1024 * 1024;

	static {
		ZipSecureFile.setMaxEntrySize(MAX_ENTRY_BYTES);
	}

	private XlsxTableReader() {
	}

	static ImportTable read(byte[] content, int maxRows) {
		Path temp = null;
		try {
			// From a file, POI reads the ZIP entries on demand (from a stream it would load them all in memory).
			temp = Files.createTempFile("erp-import-", ".xlsx");
			Files.write(temp, content);
			try (OPCPackage pkg = OPCPackage.open(temp.toFile(), PackageAccess.READ)) {
				XSSFReader reader = new XSSFReader(pkg);
				Collector collector = new Collector(maxRows);
				Iterator<InputStream> sheets = reader.getSheetsData();
				if (!sheets.hasNext()) {
					return new ImportTable(List.of(), List.of());
				}
				try (InputStream sheet = sheets.next()) {
					XMLReader parser = XMLHelper.newXMLReader();      // secure parser (no external entities)
					parser.setContentHandler(new XSSFSheetXMLHandler(reader.getStylesTable(), null,
							new ReadOnlySharedStringsTable(pkg), collector, new PlainNumberFormatter(), false));
					parser.parse(new InputSource(sheet));
				}
				catch (TooManyRows stop) {
					throw ImportFiles.tooManyRows();
				}
				return new ImportTable(collector.headers, collector.rows);
			}
		}
		catch (dz.erp.backend.shared.web.ApiException ex) {
			throw ex;
		}
		catch (Exception ex) {                                     // corrupt file, not really an xlsx, zip bomb...
			throw ImportFiles.unsupported();
		}
		finally {
			if (temp != null) {
				try {
					Files.deleteIfExists(temp);
				}
				catch (IOException ignored) {
					// a temp file left behind is harmless
				}
			}
		}
	}

	/** Thrown from inside the SAX parsing to stop it early. */
	private static final class TooManyRows extends RuntimeException {

		TooManyRows() {
			super(null, null, false, false);
		}

	}

	/** Receives the cells row by row; the first row is the header. */
	private static final class Collector implements XSSFSheetXMLHandler.SheetContentsHandler {

		private final int maxRows;

		private List<String> headers;

		private final List<ImportTable.Row> rows = new ArrayList<>();

		private List<String> current;

		private int nextColumn;

		Collector(int maxRows) {
			this.maxRows = maxRows;
		}

		@Override
		public void startRow(int rowNum) {
			current = new ArrayList<>();
			nextColumn = 0;
		}

		@Override
		public void endRow(int rowNum) {
			if (headers == null) {
				headers = current;
				return;
			}
			if (ImportTable.Row.isBlank(current)) {
				return;
			}
			rows.add(new ImportTable.Row(rowNum + 1, List.copyOf(current)));   // POI counts from 0, Excel from 1
			if (rows.size() > maxRows) {
				throw new TooManyRows();
			}
		}

		@Override
		public void cell(String cellReference, String formattedValue, XSSFComment comment) {
			int column = cellReference == null ? nextColumn : new CellReference(cellReference).getCol();
			while (current.size() < column) {
				current.add("");                                  // empty cells are not in the XML
			}
			current.add(formattedValue == null ? "" : formattedValue);
			nextColumn = column + 1;
		}

	}

	/** Numbers as plain text, whatever the cell's display format (no thousands separator, no rounding). */
	private static final class PlainNumberFormatter extends DataFormatter {

		@Override
		public String formatRawCellContents(double value, int formatIndex, String formatString) {
			return plain(value);
		}

		@Override
		public String formatRawCellContents(double value, int formatIndex, String formatString,
				boolean use1904Windowing) {
			return plain(value);
		}

		private static String plain(double value) {
			return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString();
		}

	}

}
