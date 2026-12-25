import { describe, expect, it } from 'vitest';
// A copy of contracts/fixtures/quotation-math-vectors.json inside frontend/, which is all the image build has (frontend/Dockerfile
// copies e2e/fixtures for the type check). QuotationMathTest.frontendCopyMatchesContract keeps the copy equal to the contract.
import vectors from '../../../../e2e/fixtures/quotation-math-vectors.json';
import { computeQuotationTotals, formatRupees, parseRupeesToPaise, type QuotationInput, type QuotationTotals } from './money';

// JSON infers gstMode as a plain string; the cases are exactly the formula's input with a name and the expected totals.
const cases = vectors as (QuotationInput & { name: string; expected: QuotationTotals })[];

describe('quotation money', () => {
  it('matches shared vectors', () => {
    expect(cases).toHaveLength(5);
    for (const v of cases) {
      expect(computeQuotationTotals(v), v.name).toEqual(v.expected);
    }
  });

  it('forces rate 0 when the mode is NONE', () => {
    const t = computeQuotationTotals({ lines: [{ quantity: 1, ratePaise: 1000 }], discountBasisPoints: 0, discountPaise: 0, gstMode: 'NONE', gstRate: 18, shippingPaise: 0 });
    expect(t.gstTotalPaise).toBe(0);
    expect(t.grandTotalPaise).toBe(1000);
  });

  it('parses rupees to paise', () => {
    expect(parseRupeesToPaise('12')).toBe(1200);
    expect(parseRupeesToPaise('12.5')).toBe(1250);
    expect(parseRupeesToPaise('12.50')).toBe(1250);
    for (const bad of ['', '12.345', '1,200', '-5', 'abc']) expect(parseRupeesToPaise(bad), bad).toBeNull();
  });

  it('formats rupees in en-IN', () => {
    expect(formatRupees(320810)).toBe('₹3,208.10');
    expect(formatRupees(12345678)).toBe('₹1,23,456.78');
  });
});
