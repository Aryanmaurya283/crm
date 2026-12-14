package com.crm.shared;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Currency;
import java.util.Locale;

/** Amounts are stored in minor units (paise, cents); these turn them back into money. */
public final class Money {

    private Money() {}

    /** 185000000 INR -> 1850000.00 */
    public static BigDecimal decimal(long minor, String currency) {
        int digits = Math.max(0, Currency.getInstance(currency.trim()).getDefaultFractionDigits());
        return BigDecimal.valueOf(minor, digits);
    }

    /**
     * "₹18,50,000.00" for en-IN, "$1,850,000.00" for en-US. India groups lakhs and crores
     * (12,34,56,789), which Java's formatter does not do, so that grouping is applied here.
     */
    public static String format(long minor, String currency, Locale locale) {
        NumberFormat format = NumberFormat.getCurrencyInstance(locale);
        format.setCurrency(Currency.getInstance(currency.trim()));
        String text = format.format(decimal(minor, currency));
        return "IN".equals(locale.getCountry()) ? indianGrouping(text) : text;
    }

    /** Regroups the digits before the decimal point as 2-2-...-3: "1,850,000.00" becomes "18,50,000.00". */
    static String indianGrouping(String formatted) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[0-9][0-9,]*").matcher(formatted);
        if (!m.find()) {
            return formatted;
        }
        String digits = m.group().replace(",", "");
        if (digits.length() <= 3) {
            return formatted;
        }
        StringBuilder out = new StringBuilder(digits.substring(digits.length() - 3));
        String rest = digits.substring(0, digits.length() - 3);
        while (rest.length() > 2) {
            out.insert(0, rest.substring(rest.length() - 2) + ",");
            rest = rest.substring(0, rest.length() - 2);
        }
        out.insert(0, rest + ",");
        return formatted.substring(0, m.start()) + out + formatted.substring(m.end());
    }
}
