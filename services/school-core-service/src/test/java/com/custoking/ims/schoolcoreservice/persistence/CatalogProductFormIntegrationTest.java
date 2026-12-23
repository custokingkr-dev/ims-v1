package com.custoking.ims.schoolcoreservice.persistence;

import com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormValidationException;
import com.custoking.ims.schoolcoreservice.outbox.OutboxWriter;
import com.custoking.ims.schoolcoreservice.security.TenantContext;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;

import static com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormRuleEngine.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CatalogProductFormIntegrationTest {
    private static PostgreSQLContainer<?> pg;
    private static JdbcClient jdbc;
    private static TransactionTemplate transaction;
    private ProductCatalogRepository repository;
    private OutboxWriter outbox;

    @BeforeAll
    static void database() {
        Assumptions.assumeTrue(DockerClientFactory.instance().isDockerAvailable(), "Docker is required for catalog integration tests");
        pg = new PostgreSQLContainer<>("postgres:16").withUsername("owner").withPassword("owner");
        pg.start();
        Flyway.configure().dataSource(pg.getJdbcUrl(), "owner", "owner").schemas("catalog").defaultSchema("catalog")
                .locations("classpath:db/migration/catalog").load().migrate();
        var dataSource = new DriverManagerDataSource(pg.getJdbcUrl(), "owner", "owner");
        jdbc = JdbcClient.create(dataSource);
        transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
    }

    @BeforeEach
    void setup() {
        outbox = mock(OutboxWriter.class);
        repository = new ProductCatalogRepository(jdbc, new ObjectMapper(), outbox, true);
        TenantContext.set(new TenantContext(7L, "sa@example.test", "OPERATOR_SUPERADMIN", null, null, java.util.Set.of(), com.custoking.ims.schoolcoreservice.security.OperatorAdminTestPermissions.ALL));
    }
    @AfterEach void clear() { TenantContext.clear(); }
    @AfterAll static void stop() { if (pg != null) pg.stop(); }

    // The 2026-09-23 prototype lists "King" with no dimensions and "Jumbo King - 19x26 cm".
    @Test
    void trophiesHaveAllReviewedVariantsAndCanBeManagedLikeOtherCategories() {
        var definition = repository.form("TROPHIES", false);
        assertTrue(Boolean.TRUE.equals(map(definition.get("category")).get("formEnabled")));
        assertEquals(false, map(definition.get("category")).get("paged"));
        var variants = maps(group(definition, "VARIANT").get("options"));
        assertEquals(2420, variants.size());
        assertTrue(variants.stream().anyMatch(option -> "T_9001_AA".equals(option.get("code"))));
        transaction.execute(status -> repository.update("categories", "TROPHIES", Map.of("formEnabled", true)));
    }

    // V11 read that as King being 19x26 and confirmed it, which both invented a spec for King and
    // duplicated Jumbo King's. An option with no agreed size must stay visible but unorderable.
    @Test
    void kingHasNoAgreedSizeAndJumboKingCarriesTheNineteenBySixSpec() {
        var sizes = maps(group(repository.form("NOTEBOOKS", false), "SIZE").get("options"));
        var king = sizes.stream().filter(o -> "KING".equals(o.get("code"))).findFirst().orElseThrow();
        assertEquals("PENDING_SPEC", king.get("specStatus"));
        assertNull(king.get("widthMm"));
        assertNull(king.get("heightMm"));

        var jumboKing = sizes.stream().filter(o -> "JUMBO_KING".equals(o.get("code"))).findFirst().orElseThrow();
        assertEquals("CONFIRMED", jumboKing.get("specStatus"));
        assertEquals(190, jumboKing.get("widthMm"));
        assertEquals(260, jumboKing.get("heightMm"));
    }

    // The prototype labels the order-scope group "Category", with "Custom" and "Wholesale".
    @Test
    void customisationGroupUsesThePrototypeWording() {
        var definition = repository.form("NOTEBOOKS", false);
        var group = group(definition, "CUSTOMIZATION");
        assertEquals("Category", group.get("label"));
        assertEquals(java.util.List.of("Custom", "Wholesale"),
                maps(group.get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
    }

    // The prototypes present a group in one of four ways. Inferring that from option counts is
    // what produced a generic form none of them actually shows, so the definition states it.
    @Test
    void groupsCarryThePresentationTheProtypesUse() {
        var notebook = repository.form("NOTEBOOKS", false);
        assertEquals("SEGMENTED", group(notebook, "CUSTOMIZATION").get("render"));
        assertEquals("SELECT", group(notebook, "SIZE").get("render"));
        assertEquals("MATRIX", group(notebook, "RULING").get("render"));

        var belt = repository.form("BELTS", false);
        assertEquals("SEGMENTED", group(belt, "BELT_TYPE").get("render"));
        assertEquals("SEGMENTED", group(belt, "BUCKLE_TYPE").get("render"));
        assertEquals("MATRIX", group(belt, "LENGTH").get("render"));

        var billBook = repository.form("BILLBOOKS", false);
        assertEquals(java.util.List.of("SEGMENTED", "SEGMENTED", "SEGMENTED", "SEGMENTED", "SEGMENTED"),
                maps(billBook.get("groups")).subList(0, 5).stream().map(g -> String.valueOf(g.get("render"))).toList());
        assertEquals("FIELD", group(billBook, "PAGE_COPIES").get("render"));
        assertEquals("FIELD", group(billBook, "COLOR_FIRST_PAGE").get("render"));
        assertEquals("SEGMENTED", group(billBook, "NUMBERING_REQUIRED").get("render"));
        assertEquals("SELECT", group(billBook, "NUMBERING_BASED_ON").get("render"));

        // A typed group is a field wherever it appears.
        var flex = repository.form("FLEX", false);
        assertEquals("SEGMENTED", group(flex, "FLEX_TYPE").get("render"));
        assertEquals("FIELD", group(flex, "LENGTH_FT").get("render"));
        assertEquals("FIELD", group(flex, "BREADTH_FT").get("render"));
        var flier = repository.form("FLIERS", false);
        assertEquals("FIELD", group(flier, "SIZE").get("render"));
        assertEquals("FIELD", group(flier, "GSM").get("render"));
    }

    // 2026-09-25: artwork stops blocking a customised order, and the note stops appearing on every
    // category. Bill books were added back later the same day; see the decision test below.
    @Test
    void customisedArtworkIsOfferedNotRequiredAndTheNoteIsNotOnEveryCategory() {
        var notebook = repository.form("NOTEBOOKS", false);
        var rules = maps(notebook.get("rules"));
        assertTrue(rules.stream().noneMatch(r -> "REQUIRE_ASSET".equals(r.get("ruleType"))
                && "DESIGN".equals(map(r.get("params")).get("assetKind"))), "artwork must not block placement");
        // The upload itself stays, as the optional sample design.
        assertTrue(rules.stream().anyMatch(r -> "OFFER_ASSET".equals(r.get("ruleType"))
                && "DESIGN".equals(map(r.get("params")).get("assetKind"))));
        // The pre-delivery photo was untouched by that decision; the notebook order tracker retired it
        // later (V29), because the tracker records delivery itself.
        assertTrue(rules.stream().noneMatch(r -> "REQUIRE_ASSET".equals(r.get("ruleType"))
                && "PRE_DELIVERY_PHOTO".equals(map(r.get("params")).get("assetKind"))));

        // Which categories collect a note is asserted by the later decision's own test; here it is
        // enough that it is a deliberate subset rather than every category, which is what it was.
        for (var category : repository.categories(false)) {
            boolean expected = java.util.Set.of("FLIERS", "BILLBOOKS", "TROPHIES", "MEDALS").contains(String.valueOf(category.get("code")));
            assertEquals(expected, Boolean.TRUE.equals(category.get("notesEnabled")),
                    "notesEnabled for " + category.get("code"));
        }
        assertTrue(maps(repository.form("BILLBOOKS", false).get("groups")).stream()
                .noneMatch(g -> "PRINT_CONTENT".equals(g.get("code"))), "the duplicate note group is gone");
    }

    // Ties, from the prototype supplied 2026-09-25. Its source says Long Tie is "a subcategory
    // available under each of the 4 tie types, not a separate type", so it is a sixth length row
    // rather than a fifth type, and every type offers all six lengths with no dependency.
    @Test
    void tiesOfferFourTypesAndSixLengthsIncludingTheFixedLongTie() {
        var ties = repository.form("TIES", false);
        assertTrue(Boolean.TRUE.equals(ties.get("enabled")));
        assertEquals(false, ties.get("paged") == null ? map(ties.get("category")).get("paged") : null,
                "ties count units, not pages");

        assertEquals("SEGMENTED", group(ties, "TIE_TYPE").get("render"));
        assertEquals(List.of("Satin Tie with logo", "Satin Tie", "Cloth Tie", "Readymade ties"),
                maps(group(ties, "TIE_TYPE").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());

        assertEquals("MATRIX", group(ties, "LENGTH").get("render"));
        assertEquals(List.of("10 inch", "11 inch", "12 inch", "14 inch", "16 inch", "Long Tie"),
                maps(group(ties, "LENGTH").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals("48 inch", maps(group(ties, "LENGTH").get("options")).stream()
                .filter(o -> "LONG_TIE".equals(o.get("code"))).findFirst().orElseThrow().get("specText"));

        // Long Tie is not a tie type, and the lengths do not depend on the type.
        assertTrue(maps(group(ties, "TIE_TYPE").get("options")).stream()
                .noneMatch(o -> String.valueOf(o.get("label")).toLowerCase().contains("long")));
        assertTrue(maps(ties.get("dependencies")).isEmpty(), "every type offers every length");

        // Counts are plain entries, and the only rule is the optional image.
        assertEquals(List.of("OFFER_ASSET"),
                maps(ties.get("rules")).stream().map(r -> String.valueOf(r.get("ruleType"))).toList());
        assertEquals(false, Boolean.TRUE.equals(map(ties.get("category")).get("notesEnabled")));
    }

    // Certificates, from the prototype supplied 2026-09-25. Its minimum rejects rather than raising
    // ("Count must be at least 20 for a certificate order"), so it is MIN_VALUE like the flier's
    // 3000 and not the FLOOR_VALUE that silently raises a customised notebook line.
    @Test
    void certificatesBuildLinesFromThreeChoicesWithAMinimumOfTwenty() {
        var certificates = repository.form("CERTIFICATES", false);
        assertTrue(Boolean.TRUE.equals(certificates.get("enabled")));
        assertFalse(Boolean.TRUE.equals(group(certificates, "CATEGORY").get("required")),
                "the client certificate order sheet does not contain a category column");
        assertEquals(List.of("Category", "Size", "Card (GSM)"),
                maps(certificates.get("groups")).stream().filter(g -> "LINE".equals(g.get("scope")))
                        .map(g -> String.valueOf(g.get("label"))).toList());
        assertEquals(List.of("SEGMENTED", "SEGMENTED", "SEGMENTED"),
                maps(certificates.get("groups")).stream().filter(g -> "LINE".equals(g.get("scope")))
                        .map(g -> String.valueOf(g.get("render"))).toList());
        assertEquals("ORDER", group(certificates, "DESIGN_FILE_LINK").get("scope"));
        // No matrix: a certificate line is built one at a time, as bill books and fliers are.
        assertTrue(maps(certificates.get("groups")).stream().noneMatch(g -> "MATRIX".equals(g.get("render"))));

        assertEquals(List.of("Generic", "Individual customisation"),
                maps(group(certificates, "CATEGORY").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(List.of("A3", "A4", "A5"),
                maps(group(certificates, "SIZE").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(List.of("250", "300"),
                maps(group(certificates, "GSM").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(List.of("Slips", "Pages"),
                maps(group(repository.form("BILLBOOKS", false), "NUMBERING_BASED_ON").get("options")).stream()
                        .map(o -> String.valueOf(o.get("label"))).toList());

        var minimum = maps(certificates.get("rules")).stream()
                .filter(r -> "MIN_VALUE".equals(r.get("ruleType"))).findFirst().orElseThrow();
        assertEquals(20, map(minimum.get("params")).get("value"));
        assertTrue(maps(certificates.get("rules")).stream().noneMatch(r -> "FLOOR_VALUE".equals(r.get("ruleType"))),
                "the count is rejected below 20, never raised to it");
        // Both uploads the prototype offers, and neither blocks placement.
        assertEquals(List.of("DESIGN", "PRINT_REFERENCE"), maps(certificates.get("rules")).stream()
                .filter(r -> "OFFER_ASSET".equals(r.get("ruleType")))
                .map(r -> String.valueOf(map(r.get("params")).get("assetKind"))).sorted().toList());
    }

    // Report cards, 2026-09-25. The first category that shows a school a price; it is computed from
    // these seeded rates and never typed, and the superadmin quote stays the price of record.
    @Test
    void reportCardsCarryAMinimumOfFiftyAndTheSeededEstimateRates() {
        var cards = repository.form("REPORT_CARDS", false);
        assertEquals(List.of("After folding size", "Inner pages (multiple of 4)", "Folding required"),
                maps(cards.get("groups")).stream().filter(g -> "LINE".equals(g.get("scope")))
                        .map(g -> String.valueOf(g.get("label"))).toList());
        assertEquals("Report card file link (optional)", group(cards, "DESIGN_FILE_LINK").get("label"));
        assertEquals(List.of("A4", "A5"),
                maps(group(cards, "SIZE").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(List.of("0", "4", "8", "12", "16", "20", "24"),
                maps(group(cards, "INNER_PAGES").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(List.of("Yes", "No"),
                maps(group(cards, "FOLDING").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());

        var minimum = maps(cards.get("rules")).stream().filter(r -> "MIN_VALUE".equals(r.get("ruleType")))
                .findFirst().orElseThrow();
        assertEquals(50, map(minimum.get("params")).get("value"));

        var estimate = maps(cards.get("rules")).stream().filter(r -> "COST_ESTIMATE".equals(r.get("ruleType")))
                .findFirst().orElseThrow();
        var params = map(estimate.get("params"));
        assertEquals("SHEET_V1", params.get("model"));
        assertEquals(16, params.get("a4Base"));
        assertEquals(14, params.get("a4PerSignature"));
        assertEquals(250, params.get("foldingFee"));
        assertEquals(6, params.get("printRate"));
        assertEquals(150, params.get("printMinUnits"));
    }

    // Later on 2026-09-25: wholesale notebooks have no artwork to attach, and bill books collect a
    // note after all. The second reverses part of the flier-only decision taken earlier the same day.
    @Test
    void wholesaleNotebooksOfferNoUploadAndBillBooksCollectANote() {
        var offer = maps(repository.form("NOTEBOOKS", false).get("rules")).stream()
                .filter(r -> "OFFER_ASSET".equals(r.get("ruleType"))).findFirst().orElseThrow();
        assertEquals("CUSTOMIZED", map(offer.get("matchOptions")).get("CUSTOMIZATION"));

        var withNotes = repository.categories(false).stream()
                .filter(c -> Boolean.TRUE.equals(c.get("notesEnabled")))
                .map(c -> String.valueOf(c.get("code"))).sorted().toList();
        assertEquals(List.of("BILLBOOKS", "FLIERS", "MEDALS", "TROPHIES"), withNotes);
    }

    @Test
    void seedContainsAllConfirmedOptionsAndThreeRules() {
        var definition = repository.form("NOTEBOOKS", false);
        // Trophies and the three client printing categories extend the original fourteen.
        assertEquals(19, repository.categories(false).size());
        assertTrue(Boolean.TRUE.equals(definition.get("enabled")));
        assertEquals(3, maps(definition.get("groups")).size());
        assertEquals(23, maps(definition.get("groups")).stream().mapToInt(g -> maps(g.get("options")).size()).sum());
        assertEquals(15, maps(group(definition, "RULING").get("options")).size());
        // King and Drawing book: both are listed with no agreed size in the prototype.
        assertEquals(2, maps(group(definition, "SIZE").get("options")).stream().filter(o -> "PENDING_SPEC".equals(o.get("specStatus"))).count());
        assertEquals(1, maps(group(definition, "SIZE").get("options")).stream().filter(o -> "FA_A4".equals(o.get("code"))).count());
        // The per-line book floor, page rounding and the optional sample design. Artwork no longer
        // blocks placement, so there is no REQUIRE_ASSET for the design, and the notebook order
        // tracker retired the pre-delivery photo (V29).
        assertEquals(3, maps(definition.get("rules")).size());
        assertTrue(maps(definition.get("dependencies")).isEmpty());
    }

    @Test
    void createEditDeactivateAndHardDeleteUnusedOption() {
        transaction.executeWithoutResult(status -> {
            var ruling = group(repository.form("NOTEBOOKS", true), "RULING");
            var option = repository.create("options", row("groupId", ruling.get("id"), "code", "TEST_RULING", "label", "Test ruling"));
            var renamed = repository.update("options", option.get("id"), Map.of("label", "Revised ruling", "sortOrder", 99));
            assertEquals("Revised ruling", renamed.get("label"));
            assertThrows(ProductFormValidationException.class, () -> repository.update("options", option.get("id"), Map.of("code", "DIFFERENT")));
            repository.delete("options", option.get("id"), false);
            assertTrue(maps(group(repository.form("NOTEBOOKS", false), "RULING").get("options")).stream().noneMatch(o -> "TEST_RULING".equals(o.get("code"))));
            assertTrue(maps(group(repository.form("NOTEBOOKS", true), "RULING").get("options")).stream().anyMatch(o -> "TEST_RULING".equals(o.get("code"))));
            repository.delete("options", option.get("id"), true);
            status.setRollbackOnly();
        });
        verify(outbox, atLeastOnce()).append(eq("catalog-configuration.changed.v1"), anyString(), eq("catalog-configuration"), anyString(), isNull(), argThat(payload -> Long.valueOf(7).equals(payload.get("actorId"))));
    }

    @Test
    void billBookAndBeltFormsAreUsableThroughTheGenericPath() {
        // Seed-only categories: proof that a category with no rules and no bespoke code is served by
        // the same definition endpoint the notebook form uses.
        assertTrue(repository.formEnabled("BILLBOOKS"));
        assertTrue(repository.formEnabled("BELTS"));

        var billBook = repository.form("BILLBOOKS", false);
        assertTrue(Boolean.TRUE.equals(billBook.get("enabled")));
        // Existing choices and the additional client order-sheet fields use the same generic form path.
        assertEquals(18, maps(billBook.get("groups")).size());
        assertEquals(List.of("A3", "A4", "A5"),
                maps(group(billBook, "SIZE").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(List.of("50", "100", "200", "Custom"),
                maps(group(billBook, "PAGES").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(List.of("1", "2", "4", "6", "8", "Custom"),
                maps(group(billBook, "SLIPS_PER_PAGE").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals("INTEGER", group(billBook, "PAGES_CUSTOM").get("inputType"));
        assertEquals("INTEGER", group(billBook, "PAGE_COPIES").get("inputType"));
        assertEquals("TEXT", group(billBook, "COLOR_SECOND_COPY_PAGE").get("inputType"));
        assertEquals("ORDER", group(billBook, "DESIGN_FILE_LINK").get("scope"));
        assertFalse(Boolean.TRUE.equals(group(billBook, "DESIGN_FILE_LINK").get("required")));
        assertFalse(Boolean.TRUE.equals(group(billBook, "NUMBERING_START").get("required")));
        assertEquals(List.of("No", "Yes"), maps(group(billBook, "NUMBERING_REQUIRED").get("options")).stream()
                .map(o -> String.valueOf(o.get("label"))).toList());
        assertTrue(maps(billBook.get("rules")).stream().noneMatch(r -> String.valueOf(r.get("ruleType")).endsWith("_VALUE")
                || "ROUND_TO_MULTIPLE".equals(r.get("ruleType"))), "the prototype states counts have no minimum or rounding");

        var belt = repository.form("BELTS", false);
        assertEquals(3, maps(belt.get("groups")).size());
        assertEquals(List.of("Cloth Belt", "Satin Belt"),
                maps(group(belt, "BELT_TYPE").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(List.of("Bronze", "Plastic", "PC"),
                maps(group(belt, "BUCKLE_TYPE").get("options")).stream().map(o -> String.valueOf(o.get("label"))).toList());
        assertEquals(6, maps(group(belt, "LENGTH").get("options")).size());
        // Belts carry no quantity rule; the only rule is the optional belt image the prototype offers.
        assertEquals(List.of("OFFER_ASSET"),
                maps(belt.get("rules")).stream().map(r -> String.valueOf(r.get("ruleType"))).toList());
    }

    @Test
    void flexAndFlierCarryTypedLineValues() {
        var flex = repository.form("FLEX", false);
        assertTrue(Boolean.TRUE.equals(flex.get("enabled")));
        assertEquals("SELECT", group(flex, "FLEX_TYPE").get("inputType"));
        assertEquals("DECIMAL", group(flex, "LENGTH_FT").get("inputType"));
        assertEquals("ft", group(flex, "LENGTH_FT").get("unit"));
        assertEquals(5, maps(group(flex, "FLEX_TYPE").get("options")).size());
        assertTrue(maps(flex.get("rules")).stream().noneMatch(r -> String.valueOf(r.get("ruleType")).endsWith("_VALUE")
                || "ROUND_TO_MULTIPLE".equals(r.get("ruleType"))), "flex has no minimum or rounding");

        var flier = repository.form("FLIERS", false);
        assertEquals("TEXT", group(flier, "SIZE").get("inputType"));
        assertEquals("INTEGER", group(flier, "GSM").get("inputType"));
        // The prototype rejects a count under 3000 rather than raising it, unlike the notebook floor.
        var minimum = maps(flier.get("rules")).stream().filter(r -> "MIN_VALUE".equals(r.get("ruleType"))).findFirst().orElseThrow();
        assertEquals(3000, map(minimum.get("params")).get("value"));
    }

    @Test
    void clientPrintingCategoriesHaveStructuredForms() {
        var brochure = repository.form("BROCHURES", false);
        assertTrue(Boolean.TRUE.equals(brochure.get("enabled")));
        assertEquals("TEXT", group(brochure, "INNER_PAGES").get("inputType"));
        assertEquals("ORDER", group(brochure, "DESIGN_FILE_LINK").get("scope"));
        assertFalse(Boolean.TRUE.equals(group(brochure, "DESIGN_FILE_LINK").get("required")));

        var flute = repository.form("FLUTE_BOARDS", false);
        assertTrue(Boolean.TRUE.equals(flute.get("enabled")));
        assertEquals("DECIMAL", group(flute, "HEIGHT_FT").get("inputType"));
        assertEquals("ft", group(flute, "WIDTH_FT").get("unit"));

        var standee = repository.form("STANDEES", false);
        assertTrue(Boolean.TRUE.equals(standee.get("enabled")));
        assertEquals("DECIMAL", group(standee, "HEIGHT_FT").get("inputType"));
        assertEquals("TEXT", group(standee, "FLEX_TYPE").get("inputType"));
        assertEquals("Card (GSM)", group(repository.form("CERTIFICATES", false), "GSM").get("label"));
        for (String code : List.of("CERTIFICATES", "REPORT_CARDS", "FLEX", "FLIERS")) {
            var link = group(repository.form(code, false), "DESIGN_FILE_LINK");
            assertEquals("ORDER", link.get("scope"), code);
            assertFalse(Boolean.TRUE.equals(link.get("required")), code);
        }
    }

    @Test
    void formEnablementIsReadFromTheCategoryRatherThanHardcoded() {
        // Any category the superadmin marks form_enabled must take the structured path. A literal
        // category name here would silently drop a new category onto the legacy order route.
        assertTrue(repository.formEnabled("NOTEBOOKS"));
        assertFalse(repository.formEnabled("UNIFORMS"));
        assertFalse(repository.formEnabled("NO_SUCH_CATEGORY"));

        transaction.executeWithoutResult(status -> {
            jdbc.sql("UPDATE catalog.product_categories SET form_enabled = true WHERE code = 'UNIFORMS'").update();
            assertTrue(repository.formEnabled("UNIFORMS"), "enabling the category must be enough");
            status.setRollbackOnly();
        });
    }

    @Test
    void inactiveCategoriesAreNeverFormEnabled() {
        transaction.executeWithoutResult(status -> {
            jdbc.sql("UPDATE catalog.product_categories SET active = false WHERE code = 'NOTEBOOKS'").update();
            assertFalse(repository.formEnabled("NOTEBOOKS"));
            status.setRollbackOnly();
        });
    }

    @Test
    void incompleteSizeCannotBecomeConfirmedWithoutDimensions() {
        transaction.executeWithoutResult(status -> {
            var definition = repository.form("NOTEBOOKS", true);
            var king = maps(group(definition, "SIZE").get("options")).stream().filter(o -> "DRAWING_BOOK".equals(o.get("code"))).findFirst().orElseThrow();
            assertThrows(ProductFormValidationException.class, () -> repository.update("options", king.get("id"), Map.of("specStatus", "CONFIRMED")));
            var confirmed = repository.update("options", king.get("id"), Map.of("specStatus", "CONFIRMED", "widthMm", 190, "heightMm", 250, "specText", "19 cm x 25 cm"));
            assertEquals("CONFIRMED", confirmed.get("specStatus"));
            status.setRollbackOnly();
        });
    }

    @Test
    void referencedOptionHardDeleteReportsOrdersAndSoftDeleteRetainsSnapshot() {
        transaction.executeWithoutResult(status -> {
            var definition = repository.form("NOTEBOOKS", true);
            var longSize = maps(group(definition, "SIZE").get("options")).stream().filter(o -> "LONG".equals(o.get("code"))).findFirst().orElseThrow();
            jdbc.sql("""
                    INSERT INTO catalog.catalog_orders (id,category,school_id,subtotal,gst,total_amount,form_version,order_selections,form_snapshot)
                    VALUES ('catalog-ref-test','NOTEBOOKS',10,0,0,0,2,'{"SIZE":{"code":"LONG","label":"Long"}}',:snapshot::jsonb)
                    """).param("snapshot", new ObjectMapper().writeValueAsString(definition)).update();
            var exception = assertThrows(ProductCatalogRepository.CatalogReferenceConflict.class, () -> repository.delete("options", longSize.get("id"), true));
            assertEquals(1, exception.referencingOrderCount());
            repository.delete("options", longSize.get("id"), false);
            assertEquals("Long", jdbc.sql("SELECT order_selections -> 'SIZE' ->> 'label' FROM catalog.catalog_orders WHERE id='catalog-ref-test'").query(String.class).single());
            status.setRollbackOnly();
        });
    }

    @Test
    void configurableQuantityAndRulesAreValidatedBeforeStorage() {
        transaction.executeWithoutResult(status -> {
            var definition = repository.form("NOTEBOOKS", true);
            var quantity = maps(definition.get("rules")).stream().filter(r -> "FLOOR_VALUE".equals(r.get("ruleType"))).findFirst().orElseThrow();
            var saved = repository.update("rules", quantity.get("id"), Map.of("params", Map.of("value", 500)));
            assertEquals(500, map(saved.get("params")).get("value"));
            assertThrows(ProductFormValidationException.class, () -> repository.update("rules", quantity.get("id"), Map.of("params", Map.of("value", -1))));
            assertThrows(ProductFormValidationException.class, () -> repository.update("rules", quantity.get("id"), Map.of("params", Map.of("value", 500, "unexpected", 1))));
            status.setRollbackOnly();
        });
    }

    @Test
    void createsCategoriesGroupsAndRulesWithTypedIdentifiers() {
        transaction.executeWithoutResult(status -> {
            var category = repository.create("categories", Map.of("code", "TEST_PRODUCT", "label", "Test product"));
            assertEquals("TEST_PRODUCT", category.get("code"));
            var group = repository.create("groups", Map.of("categoryCode", "TEST_PRODUCT", "code", "VARIANT", "label", "Variant", "scope", "LINE"));
            assertInstanceOf(Number.class, group.get("id"));
            var option = repository.create("options", Map.of("groupId", group.get("id"), "code", "STANDARD", "label", "Standard"));
            assertInstanceOf(Number.class, option.get("id"));
            var rule = repository.create("rules", row("categoryCode", "TEST_PRODUCT", "ruleType", "MIN_VALUE", "targetField", "BOOK_COUNT",
                    "matchOptions", Map.of("VARIANT", "STANDARD"), "params", Map.of("value", 10)));
            assertInstanceOf(Number.class, rule.get("id"));
            assertEquals(10, map(rule.get("params")).get("value"));
            assertThrows(ResponseStatusException.class, () -> repository.delete("options", option.get("id"), true));
            repository.delete("rules", rule.get("id"), true);
            repository.delete("options", option.get("id"), true);
            repository.delete("groups", group.get("id"), true);
            repository.delete("categories", category.get("code"), true);
            status.setRollbackOnly();
        });
    }

    private static Map<String, Object> group(Map<String, Object> definition, String code) {
        return maps(definition.get("groups")).stream().filter(g -> code.equals(g.get("code"))).findFirst().orElseThrow();
    }

    /** Design D3, D8: a category's item code, noun and template are admin-editable, validated, and the code is unique. */
    @Test
    void categoriesCarryAnItemCodeANounAndATemplate() {
        transaction.executeWithoutResult(status -> {
            var category = repository.create("categories", row("code", "CALENDARS", "label", "Calendars", "orderCode", "cal",
                    "itemNoun", " calendar ", "workflowDefinition", "GENERAL_ITEM_ORDER_WORKFLOW"));
            assertEquals("CAL", category.get("orderCode"));
            assertEquals("calendar", category.get("itemNoun"));
            assertEquals("GENERAL_ITEM_ORDER_WORKFLOW", category.get("workflowDefinition"));
            var cleared = repository.update("categories", "CALENDARS", row("workflowDefinition", ""));
            assertNull(cleared.get("workflowDefinition"));
            assertEquals("CAL", cleared.get("orderCode"));
            var noTemplateNeedsNoCode = repository.update("categories", "CALENDARS", row("orderCode", ""));
            assertNull(noTemplateNeedsNoCode.get("orderCode"));
            status.setRollbackOnly();
        });
        var needsCode = assertThrows(com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormValidationException.class,
                () -> transaction.executeWithoutResult(status ->
                repository.update("categories", "TIES", row("orderCode", "", "workflowDefinition", "GENERAL_ITEM_ORDER_WORKFLOW"))));
        assertTrue(needsCode.getMessage().contains("order code"));
        assertThrows(com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormValidationException.class,
                () -> transaction.executeWithoutResult(status -> repository.update("categories", "TIES", row("orderCode", "TOOLONG"))));
        assertThrows(com.custoking.ims.schoolcoreservice.catalog.domain.ProductFormValidationException.class,
                () -> transaction.executeWithoutResult(status -> repository.update("categories", "TIES", row("workflowDefinition", "SOMETHING_ELSE"))));
        var taken = assertThrows(ResponseStatusException.class, () -> transaction.executeWithoutResult(status ->
                repository.update("categories", "TIES", row("orderCode", "FE"))));
        assertEquals(409, taken.getStatusCode().value());
        assertEquals("TIE", repository.categories(true).stream().filter(c -> "TIES".equals(c.get("code"))).findFirst().orElseThrow().get("orderCode"));
    }
}
