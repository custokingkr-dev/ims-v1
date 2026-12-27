package com.custoking.ims.schoolcoreservice.catalog.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class InvoiceNumberTest {
    @Test
    void financialYearFollowsIndianDate() {
        assertEquals("2026-27", InvoiceNumber.financialYear(LocalDate.of(2027, 3, 31)));
        assertEquals("2027-28", InvoiceNumber.financialYear(LocalDate.of(2027, 4, 1)));
        assertEquals("2026-27", InvoiceNumber.financialYear(LocalDate.of(2026, 12, 31)));
        assertEquals("2026-27", InvoiceNumber.financialYear(LocalDate.of(2026, 4, 1)));
        assertEquals("2025-26", InvoiceNumber.financialYear(LocalDate.of(2026, 1, 1)));
        assertEquals("2099-00", InvoiceNumber.financialYear(LocalDate.of(2099, 4, 1)));
        // 2027-03-31T18:40Z is 1 April 00:10 in India.
        assertEquals("2027-28", InvoiceNumber.financialYear(InvoiceNumber.indianDate(Instant.parse("2027-03-31T18:40:00Z"))));
        assertEquals("2026-27", InvoiceNumber.financialYear(InvoiceNumber.indianDate(Instant.parse("2027-03-31T18:20:00Z"))));
    }

    @Test
    void formatsFourDigits() {
        assertEquals("CK/2026-27/0001", InvoiceNumber.format("2026-27", 1));
    }

    @Test
    void widensPastNineNineNineNine() {
        assertEquals("CK/2026-27/9999", InvoiceNumber.format("2026-27", 9999));
        assertEquals("CK/2026-27/10000", InvoiceNumber.format("2026-27", 10000));
    }

    @Test
    void rejectsBadInput() {
        assertThrows(IllegalArgumentException.class, () -> InvoiceNumber.format("2026-27", 0));
        assertThrows(IllegalArgumentException.class, () -> InvoiceNumber.format("2026-27", -3));
        assertThrows(IllegalArgumentException.class, () -> InvoiceNumber.format("2026/27", 1));
        assertThrows(IllegalArgumentException.class, () -> InvoiceNumber.format(null, 1));
    }
}
