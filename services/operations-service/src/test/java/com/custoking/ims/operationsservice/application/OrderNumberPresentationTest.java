package com.custoking.ims.operationsservice.application;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class OrderNumberPresentationTest {
    @Test void compactAndLegacyAcceptTheSameNumberIncludingWideSerials() {
        assertEquals(List.of("NB-SCS_HYD-2612100010", "NB-SCS_HYD-26-12-10-0010"),
                OrderNumberPresentation.aliases(" nb-scs_hyd-26-12-10-0010 "));
        assertEquals("NB-SCS_HYD-26121010000", OrderNumberPresentation.compact("NB-SCS_HYD-26-12-10-10000"));
        assertEquals(List.of("NB-SCS_HYD-26121010000", "NB-SCS_HYD-26-12-10-10000"),
                OrderNumberPresentation.aliases("NB-SCS_HYD-26121010000"));
    }
    @Test void unrelatedTextAndMalformedNumbersAreNeverRewrittenOrAliased() {
        for (String text : List.of("NB-SCS_HYD-26-02-30-0010", "NB-SCS_HYD-2602300010",
                "NB-SCS_HYD-26-1210-0010", "NB-SCS_HYD-2612100000", "CK-123", "Free-text NB-SCS_HYD-26-12-10-0010")) {
            assertTrue(OrderNumberPresentation.aliases(text).isEmpty(), text);
            assertEquals(text, OrderNumberPresentation.compact(text));
        }
        assertNull(OrderNumberPresentation.compact(null));
    }
}
