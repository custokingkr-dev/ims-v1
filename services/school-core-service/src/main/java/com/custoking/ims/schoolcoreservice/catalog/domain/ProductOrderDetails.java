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
    private static final Map<String, List<Field>> FIELDS = new java.util.LinkedHashMap<>(Map.of(
            "FLIERS", List.of(new Field("SIZE", "Size", null, Source.TEXT),
                    new Field("GSM", "Paper GSM", "gsm", Source.NUMBER)),
            "FLEX", List.of(new Field("FLEX_TYPE", "Type of flex", null, Source.CHOICE),
                    new Field("LENGTH_FT", "Length", "ft", Source.NUMBER),
                    new Field("BREADTH_FT", "Breadth", "ft", Source.NUMBER)),
            "BELTS", List.of(new Field("BELT_TYPE", "Belt type", null, Source.CHOICE),
                    new Field("BUCKLE_TYPE", "Buckle type", null, Source.CHOICE),
                    new Field("LENGTH", "Length", null, Source.CHOICE)),
            "TIES", List.of(new Field("CATEGORY_TEXT", "Category / class wording", null, Source.TEXT),new Field("TIE_TYPE", "Tie type", null, Source.CHOICE),
                    new Field("LENGTH", "Length", null, Source.CHOICE)),
            "FLUTE_BOARDS", List.of(new Field("HEIGHT_FT", "Height", "ft", Source.NUMBER),
                    new Field("WIDTH_FT", "Width", "ft", Source.NUMBER)),
            "CERTIFICATES", List.of(new Field("CATEGORY", "Category", null, Source.CHOICE),
                    new Field("SIZE", "Size", null, Source.CHOICE), new Field("GSM", "Card (GSM)", null, Source.CHOICE)),
            "REPORT_CARDS", List.of(new Field("SIZE", "After folding size", null, Source.CHOICE),
                    new Field("INNER_PAGES", "Pages inside", null, Source.CHOICE), new Field("FOLDING", "Folding required", null, Source.CHOICE)),
            "BROCHURES", List.of(new Field("HEIGHT_AFTER_FOLDING", "Height after folding", null, Source.TEXT),
                    new Field("WIDTH_AFTER_FOLDING", "Width after folding", null, Source.TEXT),
                    new Field("BROCHURE_TYPE", "Brochure type", null, Source.TEXT),
                    new Field("HEIGHT_BEFORE_FOLDING", "Height before folding", null, Source.TEXT),
                    new Field("WIDTH_BEFORE_FOLDING", "Width before folding", null, Source.TEXT),
                    new Field("INNER_PAPER_GSM", "Inner paper GSM", null, Source.TEXT),
                    new Field("INNER_PAGES", "Pages inside", null, Source.TEXT),
                    new Field("FOLD_COUNT", "Number of foldings", null, Source.TEXT),
                    new Field("OUTER_PAPER_TYPE", "Outer paper type", null, Source.TEXT),
                    new Field("OUTER_PAPER_THICKNESS", "Outer paper thickness", null, Source.TEXT)),
            "STANDEES", List.of(new Field("STANDEE_TYPE", "Standee type", null, Source.TEXT),
                    new Field("HEIGHT_FT", "Height", "ft", Source.NUMBER), new Field("WIDTH_FT", "Width", "ft", Source.NUMBER),
                    new Field("FLEX_TYPE", "Flex type", null, Source.TEXT))));

    static {
        FIELDS.put("TROPHIES",List.of(new Field("VARIANT","Trophy model and size",null,Source.CHOICE),new Field("AWARD_TEXT","Award wording",null,Source.TEXT),new Field("STICKER_ONLY","Only stickers needed",null,Source.CHOICE)));
        var medals=new java.util.ArrayList<Field>();medals.add(new Field("AWARD_TEXT","Award wording",null,Source.TEXT));
        for(String color:List.of("GOLD","SILVER","BRONZE")) {
            medals.add(new Field(color+"_QTY",color+" quantity",null,Source.NUMBER));
            medals.add(new Field(color+"_STICKER_ONLY",color+": only stickers needed",null,Source.CHOICE));
        }
        medals.add(new Field("RIBBON_TYPE","Ribbon type",null,Source.CHOICE));medals.add(new Field("HOOK_NEEDED","Ribbon hook needed",null,Source.CHOICE));
        medals.add(new Field("RIBBON_SOURCE","Ribbons supplied by (school-provided medals)",null,Source.CHOICE));medals.add(new Field("HOOK_SOURCE","Hooks supplied by (school-provided medals)",null,Source.CHOICE));
        FIELDS.put("MEDALS",List.copyOf(medals));
    }

    public static ProductOrderDetails from(String category, Map<String, Object> orderSelections,
                                           List<Map<String, Object>> orderLines) {
        if("TROPHIES".equals(category)&&orderLines.stream().noneMatch(l->map(l.get("attributes")).containsKey("AWARD_TEXT")))return null;
        List<Field> fields = FIELDS.get(category);
        if (fields == null) return null;
        String designFileLink = switch (category) {
            case "FLIERS", "FLEX", "FLUTE_BOARDS", "CERTIFICATES", "REPORT_CARDS", "BROCHURES", "STANDEES" -> text(orderSelections.get("DESIGN_FILE_LINK"));
            default -> null;
        };
        return new ProductOrderDetails(designFileLink, orderLines.stream().map(line -> {
            Map<?, ?> selections = map(line.get("optionSelections"));
            Map<?, ?> attributes = map(line.get("attributes"));
            return new ProductLine(((Number) line.get("lineNo")).intValue(), ((Number) line.get("bookCount")).intValue(),
                    fields.stream().filter(field->!"CATEGORY_TEXT".equals(field.code())||attributes.containsKey("CATEGORY_TEXT")).map(field -> new ProductField(field.code(), field.label(), switch (field.source()) {
                        case TEXT -> text(attributes.get(field.code()));
                        case NUMBER -> number(attributes.get(field.code()));
                        case CHOICE -> choice(field.code().endsWith("_SOURCE")?orderSelections.get(field.code()):selections.get(field.code()));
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
