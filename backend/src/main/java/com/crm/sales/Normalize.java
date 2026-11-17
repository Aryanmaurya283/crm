package com.crm.sales;

import com.crm.shared.Text;
import com.crm.shared.web.ApiException;
import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.PhoneNumberUtil.PhoneNumberFormat;
import com.google.i18n.phonenumbers.Phonenumber.PhoneNumber;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Turns what people type into one canonical form, so duplicates are caught however they were
 * written: "https://www.Acme.com/about" and "acme.com" are the same company, and "098765 43210"
 * and "+91 98765-43210" are the same phone.
 */
public final class Normalize {

    private static final PhoneNumberUtil PHONES = PhoneNumberUtil.getInstance();
    private static final Pattern DOMAIN = Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

    private Normalize() {
    }

    /** {@code https://www.Acme.co.in/contact} → {@code acme.co.in}; rejects things that are not domains. */
    public static String domain(String input) {
        String s = Text.clean(input);
        if (s == null) {
            return null;
        }
        s = s.toLowerCase(Locale.ROOT).replaceFirst("^[a-z]+://", "");
        s = s.replaceFirst("[/?#].*$", "").replaceFirst(":\\d+$", "").replaceFirst("^www\\.", "");
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        if (!DOMAIN.matcher(s).matches()) {
            throw ApiException.badRequest("INVALID_DOMAIN", "\"" + input.trim() + "\" is not a valid web domain.");
        }
        return s;
    }

    /**
     * The phone in E.164 ({@code +919876543210}), reading numbers without a country code as local
     * to {@code defaultRegion}. Returns {@code null} for input that is not a valid number (an
     * extension, a typo): the typed text is still kept for display, it just cannot be matched.
     */
    public static String phoneE164(String input, String defaultRegion) {
        String s = Text.clean(input);
        if (s == null) {
            return null;
        }
        try {
            PhoneNumber number = PHONES.parse(s, defaultRegion);
            return PHONES.isValidNumber(number) ? PHONES.format(number, PhoneNumberFormat.E164) : null;
        } catch (NumberParseException e) {
            return null;
        }
    }

    /** The country of a locale such as {@code en-IN} → {@code IN}, used as the default phone region. */
    public static String regionOf(String locale) {
        String country = Locale.forLanguageTag(locale).getCountry();
        return country.isEmpty() ? "IN" : country;
    }
}
