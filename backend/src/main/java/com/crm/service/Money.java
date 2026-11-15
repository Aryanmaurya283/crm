package com.crm.service;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Formats rupee amounts with Indian digit grouping, e.g. "₹1,25,000" and "₹1,25,00,000".
 *
 * <p>Written by hand because java.text.DecimalFormat supports only one grouping size, so even the
 * en-IN locale renders "₹125,000". The frontend uses Intl.NumberFormat('en-IN'), which does group
 * correctly, so both sides print the same text.
 */
public final class Money {

    private Money() {}

    public static String format(BigDecimal amount) {
        BigDecimal value = (amount == null ? BigDecimal.ZERO : amount).setScale(2, RoundingMode.HALF_UP);
        String sign = value.signum() < 0 ? "-" : "";
        value = value.abs();

        String rupees = groupIndian(value.toBigInteger().toString());
        int paise = value.remainder(BigDecimal.ONE).movePointRight(2).intValueExact();
        return sign + "₹" + rupees + (paise == 0 ? "" : String.format(".%02d", paise));
    }

    /** "12500000" → "1,25,00,000": the last three digits, then groups of two. */
    private static String groupIndian(String digits) {
        if (digits.length() <= 3) {
            return digits;
        }
        String head = digits.substring(0, digits.length() - 3);
        StringBuilder out = new StringBuilder();
        int firstGroup = head.length() % 2 == 0 ? 2 : 1;
        out.append(head, 0, firstGroup);
        for (int i = firstGroup; i < head.length(); i += 2) {
            out.append(',').append(head, i, i + 2);
        }
        return out.append(',').append(digits.substring(digits.length() - 3)).toString();
    }
}
