package com.custoking.ims.schoolcoreservice.catalog.domain;

import java.util.List;
import java.util.Set;

/**
 * The quotation money formula, in integer paise, rounding half up. The authoritative copy: the screen's live preview
 * ({@code frontend/src/features/catalog/quotation/money.ts}) must agree with it, pinned by
 * {@code contracts/fixtures/quotation-math-vectors.json}.
 *
 * <p>Discount: a positive {@code discountPaise} wins, otherwise round(subtotal x basis points / 10000); capped at the
 * subtotal. CGST and SGST are each round(taxable x rate / 200), IGST is round(taxable x rate / 100). Shipping is added
 * after GST and is never taxed. Mode {@code NONE} forces rate 0. Overflow throws {@link ArithmeticException}.
 */
public final class QuotationMath {
    public static final Set<Integer> RATES = Set.of(0, 5, 12, 18, 28);
    public static final Set<String> MODES = Set.of("NONE", "CGST_SGST", "IGST");

    public record Line(long quantity, long ratePaise) { }

    public record Totals(long subtotalPaise, long discountValuePaise, long taxablePaise, long cgstPaise, long sgstPaise,
                         long igstPaise, long gstTotalPaise, long shippingPaise, long grandTotalPaise) { }

    private QuotationMath() { }

    public static long lineAmount(Line line) {
        return Math.multiplyExact(line.quantity(), line.ratePaise());
    }

    public static Totals compute(List<Line> lines, long discountBasisPoints, long discountPaise, String gstMode, int gstRate,
                                 long shippingPaise) {
        if (!MODES.contains(gstMode)) throw new IllegalArgumentException("Unknown GST mode " + gstMode);
        if (!RATES.contains(gstRate)) throw new IllegalArgumentException("Unsupported GST rate " + gstRate);
        if (discountBasisPoints < 0 || discountPaise < 0 || shippingPaise < 0) throw new IllegalArgumentException("Amounts cannot be negative");
        long subtotal = 0;
        for (Line line : lines) {
            if (line.quantity() < 0 || line.ratePaise() < 0) throw new IllegalArgumentException("Amounts cannot be negative");
            subtotal = Math.addExact(subtotal, lineAmount(line));
        }
        long discount = discountPaise > 0 ? discountPaise : divideHalfUp(Math.multiplyExact(subtotal, discountBasisPoints), 10_000);
        discount = Math.min(discount, subtotal);
        long taxable = subtotal - discount;
        int rate = "NONE".equals(gstMode) ? 0 : gstRate;
        long cgst = 0;
        long sgst = 0;
        long igst = 0;
        if ("CGST_SGST".equals(gstMode)) {
            cgst = divideHalfUp(Math.multiplyExact(taxable, rate), 200);
            sgst = cgst;
        } else if ("IGST".equals(gstMode)) {
            igst = divideHalfUp(Math.multiplyExact(taxable, rate), 100);
        }
        long gst = Math.addExact(Math.addExact(cgst, sgst), igst);
        long grand = Math.addExact(Math.addExact(taxable, gst), shippingPaise);
        return new Totals(subtotal, discount, taxable, cgst, sgst, igst, gst, shippingPaise, grand);
    }

    /** round-half-up of n / d for non-negative n and positive d. */
    private static long divideHalfUp(long n, long d) {
        return Math.addExact(Math.multiplyExact(n, 2), d) / Math.multiplyExact(d, 2);
    }
}
