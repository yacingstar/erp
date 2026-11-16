package dz.erp.backend.shared.web;

import java.util.List;

/**
 * One page of a report, as JSON: {@code {"rows": [...], "page": 0, "size": 50, "totalRows": 123, "totalPages": 3,
 * "totals": {...}}}. {@code totals} is the totals row of the WHOLE report (every page), computed by the database,
 * never by adding up the rows of one page.
 *
 * @param page 0-based page number
 */
public record ReportPage<R>(List<R> rows, int page, int size, long totalRows, int totalPages, R totals) {

	public static <R> ReportPage<R> of(List<R> rows, Paging paging, long totalRows, R totals) {
		return new ReportPage<>(List.copyOf(rows), paging.page(), paging.size(), totalRows,
				(int) ((totalRows + paging.size() - 1) / paging.size()), totals);
	}

	/** The rows of one page out of a full list (reports grouped in Java, e.g. by family). */
	public static <R> ReportPage<R> slice(List<R> all, Paging paging, R totals) {
		int from = (int) Math.min(all.size(), paging.offset());
		int to = Math.min(all.size(), from + paging.size());
		return of(all.subList(from, to), paging, all.size(), totals);
	}

	/**
	 * Page number + size of a report screen ({@code page} 0-based, default 0; {@code size} default 50, 1..200, like the
	 * lists: {@link PageRequests}).
	 */
	public record Paging(int page, int size) {

		public static Paging of(Integer page, Integer size) {
			int p = page == null ? 0 : page;
			int s = size == null ? PageRequests.DEFAULT_SIZE : size;
			if (p < 0) {
				throw Errors.validation("page", "doit être >= 0");
			}
			if (s < 1 || s > PageRequests.MAX_SIZE) {
				throw Errors.validation("size", "entre 1 et " + PageRequests.MAX_SIZE);
			}
			return new Paging(p, s);
		}

		public long offset() {
			return (long) page * size;
		}

	}

}
