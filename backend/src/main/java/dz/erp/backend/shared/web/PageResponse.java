package dz.erp.backend.shared.web;

import java.util.List;
import java.util.function.Function;

import org.springframework.data.domain.Page;

/**
 * One page of a list, as JSON: {@code {"items": [...], "page": 0, "size": 50, "totalItems": 123, "totalPages": 3}}.
 * (Spring's own Page object is not serialized directly: its JSON shape is not stable.)
 *
 * @param page 0-based page number
 */
public record PageResponse<T>(List<T> items, int page, int size, long totalItems, int totalPages) {

	public static <E, T> PageResponse<T> of(Page<E> page, Function<? super E, ? extends T> mapper) {
		List<T> items = page.getContent().stream().<T>map(mapper).toList();
		return new PageResponse<>(items, page.getNumber(), page.getSize(), page.getTotalElements(),
				page.getTotalPages());
	}

}
