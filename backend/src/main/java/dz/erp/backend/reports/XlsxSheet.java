package dz.erp.backend.reports;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import org.apache.poi.ss.usermodel.BorderStyle;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.DataFormat;
import org.apache.poi.ss.usermodel.FillPatternType;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.IndexedColors;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.xssf.streaming.SXSSFSheet;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;

import dz.erp.backend.shared.time.AlgeriaTime;

/**
 * One Excel sheet written with POI's STREAMING writer ({@link SXSSFWorkbook}): only the last 100 rows stay in
 * memory, the others go to a temporary file, so a journal of 50 000 lines costs the same memory as one of
 * 50. Cells are typed (numbers stay numbers in Excel: amounts {@code #,##0.00}, quantities {@code #,##0.###}, dates
 * {@code dd/mm/yyyy}). An Arabic file is written right to left.
 * <pre>
 * title, subtitle lines      (bold title)
 * header row                 (bold, grey, frozen)
 * data rows                  {@link #row(Object...)}
 * totals row                 {@link #totals(Object...)} (bold, top border)
 * </pre>
 * Values: String = text, BigDecimal = number with the column's format, Long / Integer = whole number, LocalDate /
 * OffsetDateTime (shown in Algiers time) = date, null = empty cell.
 */
final class XlsxSheet implements AutoCloseable {

	/** How a column's numbers are shown. */
	enum Kind {
		TEXT, AMOUNT, QUANTITY, PERCENT, INTEGER, DATE, DATETIME
	}

	/** One column: its header text, kind, width in characters. */
	record Column(String header, Kind kind, int width) {
	}

	private static final int WINDOW = 100;

	private final SXSSFWorkbook workbook = new SXSSFWorkbook(WINDOW);

	private final SXSSFSheet sheet;

	private final CellStyle title;

	private final CellStyle header;

	private final CellStyle[] data = new CellStyle[Kind.values().length];

	private final CellStyle[] total = new CellStyle[Kind.values().length];

	private List<Column> columns = List.of();

	private int next;

	XlsxSheet(String name, boolean rightToLeft) {
		// temporary files NOT gzipped: measured faster (report 23); they are deleted when the file is written
		sheet = workbook.createSheet(safeName(name));
		sheet.setRightToLeft(rightToLeft);
		DataFormat format = workbook.createDataFormat();
		Font bold = workbook.createFont();
		bold.setBold(true);
		Font big = workbook.createFont();
		big.setBold(true);
		big.setFontHeightInPoints((short) 14);
		title = workbook.createCellStyle();
		title.setFont(big);
		header = workbook.createCellStyle();
		header.setFont(bold);
		header.setFillForegroundColor(IndexedColors.GREY_25_PERCENT.getIndex());
		header.setFillPattern(FillPatternType.SOLID_FOREGROUND);
		header.setBorderBottom(BorderStyle.THIN);
		header.setWrapText(true);
		for (Kind kind : Kind.values()) {
			data[kind.ordinal()] = style(format, kind, null);
			total[kind.ordinal()] = style(format, kind, bold);
		}
	}

	private CellStyle style(DataFormat format, Kind kind, Font font) {
		CellStyle style = workbook.createCellStyle();
		String pattern = switch (kind) {
			case TEXT -> null;
			case AMOUNT -> "#,##0.00";
			case QUANTITY -> "#,##0.###";
			case PERCENT -> "0.00";
			case INTEGER -> "0";
			case DATE -> "dd/mm/yyyy";
			case DATETIME -> "dd/mm/yyyy hh:mm";
		};
		if (pattern != null) {
			style.setDataFormat(format.getFormat(pattern));
		}
		if (font != null) {
			style.setFont(font);
			style.setBorderTop(BorderStyle.THIN);
		}
		return style;
	}

	/** A title line (bold, larger) at the top. */
	XlsxSheet title(String text) {
		Cell cell = sheet.createRow(next++).createCell(0);
		cell.setCellValue(text);
		cell.setCellStyle(title);
		return this;
	}

	/** A plain text line (period, company, notes). */
	XlsxSheet line(String text) {
		sheet.createRow(next++).createCell(0).setCellValue(text);
		return this;
	}

	/** A label and a value on one line ("Solde au début" | 1 234,00). */
	XlsxSheet labelled(String label, BigDecimal amount) {
		Row row = sheet.createRow(next++);
		row.createCell(0).setCellValue(label);
		put(row.createCell(1), amount, Kind.AMOUNT, total);
		return this;
	}

	XlsxSheet blank() {
		next++;
		return this;
	}

	/** The header row; the rows above it and it stay visible when scrolling. */
	XlsxSheet header(List<Column> cols) {
		this.columns = List.copyOf(cols);
		Row row = sheet.createRow(next++);
		for (int i = 0; i < cols.size(); i++) {
			Cell cell = row.createCell(i);
			cell.setCellValue(cols.get(i).header());
			cell.setCellStyle(header);
			sheet.setColumnWidth(i, Math.min(255, cols.get(i).width()) * 256);
		}
		sheet.createFreezePane(0, next);
		return this;
	}

	/** One data row, values in column order. */
	void row(Object... values) {
		write(values, data);
	}

	/** The totals row (bold). */
	void totals(Object... values) {
		write(values, total);
	}

	private void write(Object[] values, CellStyle[] styles) {
		Row row = sheet.createRow(next++);
		for (int i = 0; i < values.length; i++) {
			Kind kind = i < columns.size() ? columns.get(i).kind() : Kind.TEXT;
			put(row.createCell(i), values[i], kind, styles);
		}
	}

	private static void put(Cell cell, Object value, Kind kind, CellStyle[] styles) {
		switch (value) {
			case null -> {
				return;
			}
			case String s -> {
				cell.setCellValue(s);
				cell.setCellStyle(styles[Kind.TEXT.ordinal()]);
				return;
			}
			case BigDecimal d -> cell.setCellValue(d.doubleValue());
			case Long l -> cell.setCellValue(l);
			case Integer n -> cell.setCellValue(n);
			case LocalDate d -> cell.setCellValue(d);
			case OffsetDateTime t -> cell.setCellValue(t.atZoneSameInstant(AlgeriaTime.ZONE).toLocalDateTime());
			default -> {
				cell.setCellValue(value.toString());
				return;
			}
		}
		Kind effective = value instanceof LocalDate && kind != Kind.DATETIME ? Kind.DATE
				: value instanceof OffsetDateTime ? Kind.DATETIME : kind;
		cell.setCellStyle(styles[effective.ordinal()]);
	}

	/** Writes the whole file (the rows on disk are zipped into {@code out}). */
	void write(OutputStream out) {
		try {
			workbook.write(out);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Deletes the temporary files. */
	@Override
	public void close() {
		try {
			workbook.close();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** Excel sheet names: at most 31 characters, none of : \ / ? * [ ]. */
	private static String safeName(String name) {
		String clean = name.replaceAll("[:\\\\/?*\\[\\]]", "-");
		return clean.length() > 31 ? clean.substring(0, 31) : clean;
	}

}
