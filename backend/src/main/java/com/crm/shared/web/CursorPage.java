package com.crm.shared.web;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.function.Function;

/**
 * One page of a list, plus an opaque cursor for the next page ({@code null} on the last page).
 *
 * <p>Lists use keyset pagination: the next page is "rows after (timestamp, id) of the last row
 * seen". Unlike {@code OFFSET}, it costs the same on page 1 and page 1,000, and rows inserted while
 * someone scrolls do not shift the pages and cause duplicates or gaps.
 */
public record CursorPage<T>(List<T> items, String nextCursor) {

    public static final int DEFAULT_SIZE = 50;
    public static final int MAX_SIZE = 100;

    public static int size(Integer requested) {
        if (requested == null) {
            return DEFAULT_SIZE;
        }
        return Math.max(1, Math.min(requested, MAX_SIZE));
    }

    /**
     * Builds the page from up to {@code size + 1} rows (the extra row only tells whether there is a
     * next page), converting each row and deriving the cursor from the last row kept.
     */
    public static <E, T> CursorPage<T> of(List<E> rows, int size, Function<E, Cursor> cursorOf, Function<E, T> view) {
        boolean more = rows.size() > size;
        List<E> kept = more ? rows.subList(0, size) : rows;
        String next = more ? cursorOf.apply(kept.get(kept.size() - 1)).encode() : null;
        return new CursorPage<>(kept.stream().map(view).toList(), next);
    }

    /** Position after a row: its sort timestamp (microsecond precision, as PostgreSQL stores it) and id. */
    public record Cursor(Instant at, long id) {

        public String encode() {
            long micros = ChronoUnit.MICROS.between(Instant.EPOCH, at);
            return Base64.getUrlEncoder().withoutPadding().encodeToString((micros + "_" + id).getBytes());
        }

        public static Cursor decode(String value) {
            if (value == null || value.isBlank()) {
                return null;
            }
            try {
                String raw = new String(Base64.getUrlDecoder().decode(value));
                int sep = raw.indexOf('_');
                long micros = Long.parseLong(raw.substring(0, sep));
                return new Cursor(Instant.EPOCH.plus(micros, ChronoUnit.MICROS), Long.parseLong(raw.substring(sep + 1)));
            } catch (RuntimeException e) {
                throw ApiException.badRequest("INVALID_CURSOR", "The page cursor is invalid. Start from the first page.");
            }
        }
    }
}
