package com.custoking.ims.schoolcoreservice.catalog.domain;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * A quotation as submitted by staff, validated against every storage limit. {@link #parse} throws
 * {@link IllegalArgumentException} with a field-specific message; numbers must be JSON integers (a fractional number or a
 * string is rejected, so money can never carry a fractional paisa).
 */
public record QuotationDraft(String buyerName, String buyerCode, String billingAddress, String buyerGstin, List<DraftLine> lines,
                             long discountBasisPoints, long discountPaise, long shippingPaise, String gstMode, int gstRate,
                             String notes) {
    /** The order form's own line limit, so a prefill from any valid order can be saved. */
    public static final int MAX_LINES = 200;
    private static final long MAX_PAISE = 1_000_000_000L;
    private static final Pattern GSTIN = Pattern.compile("^[0-9]{2}[A-Z]{5}[0-9]{4}[A-Z][1-9A-Z]Z[0-9A-Z]$");

    public record DraftLine(String description, long quantity, long ratePaise) { }

    public static QuotationDraft parse(Map<String, Object> body) {
        if (body == null) throw new IllegalArgumentException("A quotation body is required");
        String buyerName = text(body, "buyerName", 200, true);
        String buyerCode = text(body, "buyerCode", 50, false);
        String billingAddress = text(body, "billingAddress", 500, false);
        String notes = text(body, "notes", 1000, false);
        String gstin = text(body, "buyerGstin", 15, false).toUpperCase(Locale.ROOT);
        if (!gstin.isEmpty() && !GSTIN.matcher(gstin).matches()) throw new IllegalArgumentException("buyerGstin is not a valid GSTIN");
        long discountBasisPoints = integer(body.get("discountBasisPoints"), "discountBasisPoints", 0, 10_000, 0L);
        long discountPaise = integer(body.get("discountPaise"), "discountPaise", 0, MAX_PAISE, 0L);
        long shippingPaise = integer(body.get("shippingPaise"), "shippingPaise", 0, MAX_PAISE, 0L);
        Object modeValue = body.get("gstMode");
        String mode = modeValue instanceof String s ? s.trim().toUpperCase(Locale.ROOT) : "";
        if (!QuotationMath.MODES.contains(mode)) throw new IllegalArgumentException("gstMode must be NONE, CGST_SGST or IGST");
        int rate = (int) integer(body.get("gstRate"), "gstRate", 0, 28, 0L);
        if (!QuotationMath.RATES.contains(rate)) throw new IllegalArgumentException("gstRate must be one of 0, 5, 12, 18, 28");
        if ("NONE".equals(mode)) rate = 0;
        if (!(body.get("lines") instanceof List<?> raw) || raw.isEmpty()) throw new IllegalArgumentException("lines must contain at least one line");
        if (raw.size() > MAX_LINES) throw new IllegalArgumentException("lines can hold at most " + MAX_LINES + " lines");
        List<DraftLine> lines = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            String at = "lines[" + (i + 1) + "]";
            if (!(raw.get(i) instanceof Map<?, ?> line)) throw new IllegalArgumentException(at + " must be an object");
            Object description = line.get("description");
            String trimmed = description instanceof String s ? s.trim() : "";
            if (trimmed.isEmpty() || trimmed.length() > 300) throw new IllegalArgumentException(at + ".description must be 1 to 300 characters");
            long quantity = integer(line.get("quantity"), at + ".quantity", 1, 1_000_000, null);
            long rateValue = integer(line.get("ratePaise"), at + ".ratePaise", 0, MAX_PAISE, null);
            lines.add(new DraftLine(trimmed, quantity, rateValue));
        }
        return new QuotationDraft(buyerName, buyerCode, billingAddress, gstin, List.copyOf(lines), discountBasisPoints, discountPaise,
                shippingPaise, mode, rate, notes);
    }

    private static String text(Map<String, Object> body, String field, int max, boolean required) {
        Object value = body.get(field);
        if (value != null && !(value instanceof String)) throw new IllegalArgumentException(field + " must be text");
        String text = value == null ? "" : ((String) value).trim();
        if (required && text.isEmpty()) throw new IllegalArgumentException(field + " is required");
        if (text.length() > max) throw new IllegalArgumentException(field + " can be at most " + max + " characters");
        return text;
    }

    /** A JSON integer within [min, max]; {@code absent} is returned for a missing value, or the field is required when null. */
    private static long integer(Object value, String field, long min, long max, Long absent) {
        if (value == null) {
            if (absent == null) throw new IllegalArgumentException(field + " is required");
            return absent;
        }
        long number;
        if (value instanceof Integer || value instanceof Long || value instanceof Short || value instanceof Byte) {
            number = ((Number) value).longValue();
        } else if (value instanceof BigInteger big) {
            if (big.bitLength() > 62) throw new IllegalArgumentException(field + " is out of range");
            number = big.longValue();
        } else {
            throw new IllegalArgumentException(field + " must be a whole number");
        }
        if (number < min || number > max) throw new IllegalArgumentException(field + " must be between " + min + " and " + max);
        return number;
    }
}
