package com.custoking.ims.schoolcoreservice.catalog.domain;

import java.util.List;
import java.util.Map;

/** Whitelisted bill-book specifications from the saved form, independent of current catalog labels and display text. */
public record BillBookDetails(String designFileLink, List<BillBookLine> lines) {
    public record BillBookLine(int lineNo, String size, Integer pagesPerBook, Integer pageCopies,
                               String paperColorFirstPage, String paperColorFirstCopy, String paperColorSecondCopy,
                               Integer slipsPerPage, String printColorFirstPage, String printColorFirstCopy,
                               String printColorSecondCopy, int bookCount, Boolean numberingRequired,
                               Integer numberingStart, String numberingBasedOn) { }

    public static BillBookDetails from(Map<String, Object> orderSelections, List<Map<String, Object>> orderLines) {
        return new BillBookDetails(text(orderSelections.get("DESIGN_FILE_LINK")), orderLines.stream().map(line -> {
            Map<?, ?> selections = map(line.get("optionSelections"));
            Map<?, ?> typed = map(line.get("attributes"));
            return new BillBookLine(((Number) line.get("lineNo")).intValue(), label(selections.get("SIZE")),
                    numberChoice(selections.get("PAGES"), typed, "PAGES_CUSTOM"), integer(typed.get("PAGE_COPIES")),
                    text(typed.get("COLOR_FIRST_PAGE")), text(typed.get("COLOR_FIRST_COPY_PAGE")),
                    text(typed.get("COLOR_SECOND_COPY_PAGE")), numberChoice(selections.get("SLIPS_PER_PAGE"), typed, "SLIPS_PER_PAGE_CUSTOM"),
                    text(typed.get("PRINT_COLOR_FIRST_PAGE")), text(typed.get("PRINT_COLOR_FIRST_COPY_PAGE")),
                    text(typed.get("PRINT_COLOR_SECOND_COPY_PAGE")), ((Number) line.get("bookCount")).intValue(),
                    numbering(selections.get("NUMBERING_REQUIRED")), integer(typed.get("NUMBERING_START")),
                    label(selections.get("NUMBERING_BASED_ON")));
        }).toList());
    }

    private static String label(Object selection) {
        return text(selection instanceof Map<?, ?> snapshot ? snapshot.get("label") : selection);
    }

    private static Integer numberChoice(Object selection, Map<?, ?> typed, String companion) {
        Object code = selection instanceof Map<?, ?> snapshot ? snapshot.get("code") : selection;
        if (!"CUSTOM".equals(code)) return selectedInteger(selection);
        Integer value = integer(typed.get(companion));
        return value != null && value > 0 ? value : null;
    }

    /** PAGES and SLIPS_PER_PAGE store numeric labels in their frozen option snapshots, not in generic page_count. */
    private static Integer selectedInteger(Object selection) {
        String label = label(selection);
        if (label == null) return null;
        try {
            int number = Integer.parseInt(label);
            return number > 0 ? number : null;
        } catch (NumberFormatException ignored) { return null; }
    }

    private static Integer integer(Object value) {
        if (!(value instanceof Number number)) return null;
        try { return new java.math.BigDecimal(number.toString()).intValueExact(); }
        catch (ArithmeticException | NumberFormatException ignored) { return null; }
    }

    private static Boolean numbering(Object selection) {
        Object code = selection instanceof Map<?, ?> snapshot ? snapshot.get("code") : selection;
        if ("YES".equals(code)) return true;
        if ("NO".equals(code)) return false;
        return null;
    }

    private static String text(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }
}
