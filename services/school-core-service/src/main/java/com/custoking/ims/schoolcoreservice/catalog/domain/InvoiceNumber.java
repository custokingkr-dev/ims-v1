package com.custoking.ims.schoolcoreservice.catalog.domain;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.regex.Pattern;

/** Tax invoice numbers: {@code CK/<Indian financial year>/<sequence>}, e.g. {@code CK/2026-27/0001}. */
public final class InvoiceNumber {
    static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");
    private static final Pattern FINANCIAL_YEAR = Pattern.compile("^[0-9]{4}-[0-9]{2}$");

    private InvoiceNumber() {}

    /** The calendar date in India, which decides the financial year an invoice belongs to. */
    public static LocalDate indianDate(Instant instant) {
        return instant.atZone(INDIA).toLocalDate();
    }

    /** April to March: 2027-03-31 is {@code 2026-27}; 2027-04-01 is {@code 2027-28}. */
    public static String financialYear(LocalDate indianDate) {
        int start = indianDate.getMonthValue() >= 4 ? indianDate.getYear() : indianDate.getYear() - 1;
        return "%04d-%02d".formatted(start, (start + 1) % 100);
    }

    /** Four digits at least; a fifth digit appears naturally from 10000. */
    public static String format(String financialYear, long sequence) {
        if (financialYear == null || !FINANCIAL_YEAR.matcher(financialYear).matches()) {
            throw new IllegalArgumentException("financialYear must look like 2026-27");
        }
        if (sequence <= 0) throw new IllegalArgumentException("sequence must be positive");
        return "CK/%s/%04d".formatted(financialYear, sequence);
    }
}
