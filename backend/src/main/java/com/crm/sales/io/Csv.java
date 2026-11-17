package com.crm.sales.io;

/** CSV details shared by import and export. */
final class Csv {

    private Csv() {
    }

    /**
     * Neutralises spreadsheet formulas. A cell starting with {@code = + - @} (or a tab / carriage
     * return) is run as a formula when the file is opened in Excel, so a contact named
     * {@code =HYPERLINK("http://evil", "click")} could attack whoever opens the export. Prefixing
     * an apostrophe makes the spreadsheet show it as text.
     */
    static String safe(String value) {
        if (value == null || value.isEmpty()) {
            return value;
        }
        char first = value.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r' ? "'" + value : value;
    }

    /** "First Name", "first_name" and "FIRSTNAME" are all the same column. */
    static String headerKey(String header) {
        return header.replace("\uFEFF", "").toLowerCase().replaceAll("[^a-z0-9]", "");
    }
}
