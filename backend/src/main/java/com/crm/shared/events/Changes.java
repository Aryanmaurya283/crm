package com.crm.shared.events;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Collects the fields an update actually changed, as {@code {"field": [old, new]}}, for the audit
 * trail. Unchanged fields are skipped so the stored payload stays small.
 */
public final class Changes {

    private final Map<String, Object> changed = new LinkedHashMap<>();

    public <T> T track(String field, T oldValue, T newValue) {
        if (!Objects.equals(oldValue, newValue)) {
            changed.put(field, Arrays.asList(oldValue, newValue));
        }
        return newValue;
    }

    public boolean isEmpty() {
        return changed.isEmpty();
    }

    public boolean has(String field) {
        return changed.containsKey(field);
    }

    public Map<String, Object> asPayload() {
        return Map.of("changes", changed);
    }
}
