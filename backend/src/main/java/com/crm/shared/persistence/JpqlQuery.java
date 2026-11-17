package com.crm.shared.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.TypedQuery;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds a JPQL query from optional filters. Being JPQL, Hibernate still adds the tenant condition
 * to it, so dynamic list queries cannot escape tenant isolation the way hand-written SQL could.
 */
public final class JpqlQuery {

    private final String select;
    private final List<String> conditions = new ArrayList<>();
    private final Map<String, Object> params = new HashMap<>();

    public JpqlQuery(String select) {
        this.select = select;
    }

    public JpqlQuery where(String condition) {
        conditions.add(condition);
        return this;
    }

    public JpqlQuery where(String condition, String param, Object value) {
        conditions.add(condition);
        params.put(param, value);
        return this;
    }

    /** Adds the condition only when the filter value was supplied. */
    public JpqlQuery whereIfPresent(Object value, String condition, String param) {
        return value == null ? this : where(condition, param, value);
    }

    public JpqlQuery param(String name, Object value) {
        params.put(name, value);
        return this;
    }

    public <T> List<T> fetch(EntityManager em, Class<T> type, String orderBy, int limit) {
        String jpql = select + (conditions.isEmpty() ? "" : " where " + String.join(" and ", conditions)) + " order by " + orderBy;
        TypedQuery<T> query = em.createQuery(jpql, type).setMaxResults(limit);
        params.forEach(query::setParameter);
        return query.getResultList();
    }

    /**
     * A {@code LIKE} pattern matching {@code text} anywhere, lower-cased, with the user's own
     * {@code %} and {@code _} escaped. Use with {@code like :param escape '!'}.
     */
    public static String contains(String text) {
        String escaped = text.trim().toLowerCase().replace("!", "!!").replace("%", "!%").replace("_", "!_");
        return "%" + escaped + "%";
    }
}
