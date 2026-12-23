package com.custoking.ims.operationsservice.application;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Public order-number aliases; mirrors School Core OrderNumbers without a service dependency. */
public final class OrderNumberPresentation {
    private static final int MAX_LENGTH = 40;
    private static final Pattern NUMBER = Pattern.compile("^([A-Z]{2,4})-([A-Z0-9]{2,8}_[A-Z0-9]{2,6})-(\\d{2})-?(\\d{2})-?(\\d{2})-?(\\d{4,})$");
    private OrderNumberPresentation() {}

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

}
