package dz.erp.backend.shared.web;

import java.util.Locale;
import java.util.Map;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

/**
 * Builds the page + sort of a list from the query parameters {@code page} (0-based, default 0), {@code size}
 * (default 50, max 200) and {@code sort} ({@code "name"} or {@code "name,desc"}).
 * <p>
 * Only the sort fields listed by the endpoint are accepted (API name → entity property), anything else is a 400:
 * users can't sort on columns we did not plan (or index). {@code id} is always added last, so rows with the same
 * value keep a stable order from one page to the next.
 */
public final class PageRequests {

	public static final int DEFAULT_SIZE = 50;

	public static final int MAX_SIZE = 200;

	private PageRequests() {
	}

	/**
	 * @param sortable    allowed API sort names → entity property names
	 * @param defaultSort used when {@code sort} is absent, e.g. "code"
	 */
	public static Pageable of(Integer page, Integer size, String sort, Map<String, String> sortable,
			String defaultSort) {
		int p = page == null ? 0 : page;
		int s = size == null ? DEFAULT_SIZE : size;
		if (p < 0) {
			throw Errors.validation("page", "doit être >= 0");
		}
		if (s < 1 || s > MAX_SIZE) {
			throw Errors.validation("size", "entre 1 et " + MAX_SIZE);
		}
		String requested = sort == null || sort.isBlank() ? defaultSort : sort.trim();
		String[] parts = requested.split(",");
		String property = sortable.get(parts[0].trim());
		if (property == null || parts.length > 2) {
			throw Errors.validation("sort", "valeurs possibles : " + String.join(", ", sortable.keySet().stream().sorted().toList())
					+ " (suivi de ,asc ou ,desc)");
		}
		Sort.Direction direction = Sort.Direction.ASC;
		if (parts.length == 2) {
			String dir = parts[1].trim().toLowerCase(Locale.ROOT);
			if (!dir.equals("asc") && !dir.equals("desc")) {
				throw Errors.validation("sort", "direction asc ou desc");
			}
			direction = dir.equals("desc") ? Sort.Direction.DESC : Sort.Direction.ASC;
		}
		Sort order = Sort.by(direction, property);
		if (!property.equals("id")) {
			order = order.and(Sort.by(Sort.Direction.ASC, "id"));
		}
		return PageRequest.of(p, s, order);
	}

}
