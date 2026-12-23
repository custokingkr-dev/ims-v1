package com.custoking.ims.schoolcoreservice.catalog.domain;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Order numbers: {@code <ItemCode>-<SchoolOrderCode>-<YYMMDD><NNNN>}, for example
 * {@code NB-DPS_GUR-2611130042}. Legacy hyphenated numbers remain lookup aliases. The date is the placement date in the school's time zone; NNNN is a running counter per
 * item code per calendar year of that date, which widens past 9999 and stays unique. Catalog V37 backfilled with the same
 * format. The CK id stays the key everywhere; this is what people see.
 */
public final class OrderNumbers {
    public static final Pattern ITEM_CODE = Pattern.compile("^[A-Z]{2,4}$");
    /** Characters an order number can contain, for lookups by a pasted number. */
    public static final Pattern LOOKUP = Pattern.compile("^[A-Za-z0-9_-]{1,40}$");
    public static final int MAX_LENGTH = 40;
    private static final String FALLBACK_ZONE = "Asia/Kolkata";
    private static final Pattern NUMBER = Pattern.compile("^([A-Z]{2,4})-([A-Z0-9]{2,8}_[A-Z0-9]{2,6})-(\\d{2})-?(\\d{2})-?(\\d{2})-?(\\d{4,})$");

    private OrderNumbers() { }

    /** The calendar day of the placement in the school's time zone: 00:30 IST on the 13th is the 13th, not the UTC 12th. */
    public static LocalDate placementDate(Instant placedAt, String timeZone) {
        return LocalDate.ofInstant(placedAt, zone(timeZone));
    }

    /** The counter's year: the calendar year of the placement date. */
    public static int counterYear(LocalDate placementDate) {
        return placementDate.getYear();
    }

    public static String format(String itemCode, String schoolOrderCode, LocalDate placementDate, long counter) {
        if (itemCode == null || !ITEM_CODE.matcher(itemCode).matches()) throw new IllegalArgumentException("Invalid item code");
        if (schoolOrderCode == null || !SchoolOrderCode.FORMAT.matcher(schoolOrderCode).matches()) {
            throw new IllegalArgumentException("Invalid school order code");
        }
        if (counter < 1) throw new IllegalArgumentException("A running number starts at 1");
        String number = "%s-%s-%02d%02d%02d%04d".formatted(itemCode, schoolOrderCode, placementDate.getYear() % 100,
                placementDate.getMonthValue(), placementDate.getDayOfMonth(), counter);
        if (number.length() > MAX_LENGTH) throw new IllegalArgumentException("Order number is too long");
        return number;
    }

    /** Both representations of an issued number. Malformed dates, zero serials and partial delimiters grant no alias. */
    public static List<String> aliases(String value) {
        if (value == null) return List.of();
        String number = value.strip().toUpperCase(Locale.ROOT);
        if (number.length() > MAX_LENGTH) return List.of();
        var match = NUMBER.matcher(number);
        if (!match.matches()) return List.of();
        try {
            LocalDate.of(2000 + Integer.parseInt(match.group(3)), Integer.parseInt(match.group(4)), Integer.parseInt(match.group(5)));
            if (Long.parseLong(match.group(6)) < 1) return List.of();
            String head = match.group(1) + "-" + match.group(2) + "-";
            String compact = head + match.group(3) + match.group(4) + match.group(5) + match.group(6);
            String legacy = head + match.group(3) + "-" + match.group(4) + "-" + match.group(5) + "-" + match.group(6);
            return number.equals(compact) || number.equals(legacy) ? List.of(compact, legacy) : List.of();
        } catch (DateTimeException | NumberFormatException invalid) {
            return List.of();
        }
    }

    /** Presentation only: never changes the stored immutable number or arbitrary user text. */
    public static String compact(String value) {
        List<String> aliases = aliases(value);
        return aliases.isEmpty() ? value : aliases.getFirst();
    }

    private static ZoneId zone(String timeZone) {
        try {
            return ZoneId.of(timeZone == null || timeZone.isBlank() ? FALLBACK_ZONE : timeZone.strip());
        } catch (DateTimeException invalid) {
            return ZoneId.of(FALLBACK_ZONE);
        }
    }
}
