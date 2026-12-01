package com.example.artifacts;

import java.time.Instant;
import java.util.Comparator;

/**
 * Эпик с ключом в стиле Jira (STRLP-123) и человекочитаемым названием.
 * Принадлежит чату, в котором создан: у каждого чата (рабочего, тестового) свои эпики.
 */
public record Epic(long id, long chatId, String key, String name, Instant archivedAt) {

    /** STRLP-2 &lt; STRLP-10: сначала по префиксу, затем по номеру. */
    public static final Comparator<Epic> BY_KEY = Comparator
            .comparing((Epic e) -> e.prefix())
            .thenComparingLong(Epic::number);

    public boolean archived() {
        return archivedAt != null;
    }

    public String prefix() {
        int dash = key.lastIndexOf('-');
        return dash >= 0 ? key.substring(0, dash) : key;
    }

    public long number() {
        int dash = key.lastIndexOf('-');
        try {
            return Long.parseLong(key.substring(dash + 1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** «STRLP-123 · Название» */
    public String title() {
        return key + " · " + name;
    }
}
