package com.custoking.ims.schoolcoreservice.catalog.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** A bounded presentation of saved product specifications, independent of current catalog labels and display text. */
public record ProductOrderDetails(String designFileLink, List<ProductLine> lines) {
    public record ProductLine(int lineNo, int quantity, List<ProductField> fields) { }
    public record ProductField(String code, String label, String value, String unit) { }

    private enum Source { TEXT, NUMBER, CHOICE }
    private record Field(String code, String label, String unit, Source source) { }
    private static final Map<String, List<Field>> FIELDS = Map.of(
            "FLIERS", List.of(new Field("SIZE", "Size", null, Source.TEXT),
                    new Field("GSM", "Paper GSM", "gsm", Source.NUMBER)),
            "FLEX", List.of(new Field("FLEX_TYPE", "Type of flex", null, Source.CHOICE),
                    new Field("LENGTH_FT", "Length", "ft", Source.NUMBER),
                    new Field("BREADTH_FT", "Breadth", "ft", Source.NUMBER)),
            "BELTS", List.of(new Field("BELT_TYPE", "Belt type", null, Source.CHOICE),
                    new Field("BUCKLE_TYPE", "Buckle type", null, Source.CHOICE),
                    new Field("LENGTH", "Length", null, Source.CHOICE)),
            "TIES", List.of(new Field("TIE_TYPE", "Tie type", null, Source.CHOICE),
                    new Field("LENGTH", "Length", null, Source.CHOICE)),
            "FLUTE_BOARDS", List.of(new Field("HEIGHT_FT", "Height", "ft", Source.NUMBER),
                    new Field("WIDTH_FT", "Width", "ft", Source.NUMBER)));

    public static ProductOrderDetails from(String category, Map<String, Object> orderSelections,
                                           List<Map<String, Object>> orderLines) {
        List<Field> fields = FIELDS.get(category);
        if (fields == null) return null;
        String designFileLink = switch (category) {
            case "FLIERS", "FLEX", "FLUTE_BOARDS" -> text(orderSelections.get("DESIGN_FILE_LINK"));
            default -> null;
        };
        return new ProductOrderDetails(designFileLink, orderLines.stream().map(line -> {
            Map<?, ?> selections = map(line.get("optionSelections"));
            Map<?, ?> attributes = map(line.get("attributes"));
            return new ProductLine(((Number) line.get("lineNo")).intValue(), ((Number) line.get("bookCount")).intValue(),
                    fields.stream().map(field -> new ProductField(field.code(), field.label(), switch (field.source()) {
                        case TEXT -> text(attributes.get(field.code()));
                        case NUMBER -> number(attributes.get(field.code()));
                        case CHOICE -> choice(selections.get(field.code()));
                    }, field.unit())).toList());
        }).toList());
    }

    private static String choice(Object selection) {
        if (!(selection instanceof Map<?, ?> saved)) return text(selection);
        String label = text(saved.get("label"));
        if (label == null) label = text(saved.get("code"));
        String spec = text(saved.get("spec"));
        if (spec == null) spec = text(saved.get("specText"));
        if (label == null) return spec;
        return spec == null || label.equals(spec) ? label : label + " · " + spec;
    }

    private static String number(Object value) {
        if (!(value instanceof Number number)) return null;
        try { return new BigDecimal(number.toString()).stripTrailingZeros().toPlainString(); }
        catch (NumberFormatException ignored) { return null; }
    }

    private static String text(Object value) {
        return value instanceof String text && !text.isBlank() ? text : null;
    }

    private static Map<?, ?> map(Object value) {
        return value instanceof Map<?, ?> map ? map : Map.of();
    }
}
