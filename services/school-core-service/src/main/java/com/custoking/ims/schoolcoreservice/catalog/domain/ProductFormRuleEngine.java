package com.custoking.ims.schoolcoreservice.catalog.domain;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class ProductFormRuleEngine {
    public record NormalisationResult(Map<String, Object> orderSelections, List<Map<String, Object>> lines,
                                      List<Map<String, Object>> aggregateResults, Map<String, String> violations) {}

    public NormalisationResult normalise(Map<String, Object> definition, Map<String, Object> orderSelections,
                                         List<Map<String, Object>> rawLines) {
        rawLines = AwardsOrderPolicy.prepare(definition, rawLines);
        var groups = maps(definition.get("groups"));
        var order = selections(groups, orderSelections, "ORDER", "orderSelections");
        order.putAll(typedValues(groups, orderSelections, "ORDER", "orderSelections"));
        if (rawLines == null || rawLines.isEmpty() || rawLines.size() > 500) {
            throw error("lines", "Include between 1 and 500 product lines");
        }
        var rules = rules(definition);
        var normalized = new ArrayList<Map<String, Object>>();
        for (int index = 0; index < rawLines.size(); index++) {
            var raw = rawLines.get(index);
            String path = "lines[" + index + "]";
            var selected = selections(groups, map(raw.get("selections")), "LINE", path + ".selections");
            var combined = new LinkedHashMap<>(order);
            combined.putAll(selected);
            checkDependencies(definition, groups, combined, path);
            int books = positiveInt(raw.get("bookCount"), path + ".bookCount");
            int pages = Boolean.FALSE.equals(map(definition.get("category")).get("paged"))
                    ? 1 : positiveInt(raw.get("pageCount"), path + ".pageCount");
            boolean billBook = "BILLBOOKS".equals(map(definition.get("category")).get("code"));
            // Companions matter only for Custom. Hidden stale values neither reject fixed choices nor enter attributes.
            var customChoices = billBook ? List.of("SLIPS_PER_PAGE", "PAGES") : List.<String>of();
            var typedGroups = groups.stream().filter(group -> customChoices.stream().noneMatch(choice ->
                    (choice + "_CUSTOM").equals(group.get("code")) && !"CUSTOM".equals(selectedCode(selected.get(choice))))).toList();
            var attributes = typedValues(typedGroups, map(raw.get("selections")), "LINE", path + ".selections");
            for (String choice : customChoices) {
                String companion = choice + "_CUSTOM";
                if ("CUSTOM".equals(selectedCode(selected.get(choice))) && !attributes.containsKey(companion)) {
                    throw error(path + ".selections." + companion, "Enter custom " + ("PAGES".equals(choice) ? "pages per book" : "slips per page"));
                }
            }
            var line = new LinkedHashMap<String, Object>();
            line.put("lineNo", index + 1);
            line.put("optionSelections", selected);
            line.put("attributes", attributes);
            line.put("requestedBookCount", books);
            line.put("bookCount", books);
            line.put("requestedPageCount", pages);
            line.put("pageCount", pages);
            var applied = new ArrayList<Map<String, Object>>();
            // Normalize before bounds and order totals, regardless of cross-phase priorities.
            for (var rule : rules) {
                if (!"ROUND_TO_MULTIPLE".equals(rule.get("ruleType")) || !matches(rule, combined)) continue;
                String field = "BOOK_COUNT".equals(rule.get("targetField")) ? "bookCount" : "pageCount";
                int from = ((Number) line.get(field)).intValue();
                var params = map(rule.get("params"));
                int to = round(from, positiveInt(params.get("multiple"), "params.multiple"),
                        String.valueOf(params.get("mode")), positiveInt(params.getOrDefault("minimum", 1), "params.minimum"));
                line.put(field, to);
                if (from != to) applied.add(row("ruleId", rule.get("id"), "type", rule.get("ruleType"),
                        "field", rule.get("targetField"), "from", from, "to", to));
            }
            // A floor raises a low count rather than rejecting it, so it belongs with rounding in the
            // normalisation phase and is recorded the same way.
            for (var rule : rules) {
                if (!"FLOOR_VALUE".equals(rule.get("ruleType")) || !matches(rule, combined)) continue;
                String field = "BOOK_COUNT".equals(rule.get("targetField")) ? "bookCount" : "pageCount";
                int from = ((Number) line.get(field)).intValue();
                int floor = positiveInt(map(rule.get("params")).get("value"), "params.value");
                if (from < floor) {
                    line.put(field, floor);
                    applied.add(row("ruleId", rule.get("id"), "type", "FLOOR_VALUE",
                            "field", rule.get("targetField"), "from", from, "to", floor));
                }
            }
            for (var rule : rules) {
                String type = String.valueOf(rule.get("ruleType"));
                if (!("MIN_VALUE".equals(type) || "MAX_VALUE".equals(type)) || !matches(rule, combined)) continue;
                String field = "BOOK_COUNT".equals(rule.get("targetField")) ? "bookCount" : "pageCount";
                int actual = ((Number) line.get(field)).intValue();
                int bound = positiveInt(map(rule.get("params")).get("value"), "params.value");
                if (("MIN_VALUE".equals(type) && actual < bound) || ("MAX_VALUE".equals(type) && actual > bound)) {
                    throw error(path + "." + field, message(rule, "Count does not meet the configured limit"));
                }
            }
            line.put("appliedRules", applied);
            normalized.add(line);
        }
        var aggregates = new ArrayList<Map<String, Object>>();
        var violations = new LinkedHashMap<String, String>();
        for (var rule : rules) {
            if (!"REQUIRE_QUANTITY_TOTAL".equals(rule.get("ruleType"))) continue;
            var participating = new ArrayList<Integer>();
            long actual = 0;
            long requested = 0;
            for (var line : normalized) {
                var combined = new LinkedHashMap<>(order);
                combined.putAll(map(line.get("optionSelections")));
                if (!matches(rule, combined)) continue;
                actual += ((Number) line.get("bookCount")).longValue();
                requested += ((Number) line.get("requestedBookCount")).longValue();
                participating.add(((Number) line.get("lineNo")).intValue());
            }
            if (participating.isEmpty()) continue;
            int target = positiveInt(map(rule.get("params")).get("value"), "params.value");
            boolean valid = actual == target;
            aggregates.add(row("ruleId", rule.get("id"), "type", "REQUIRE_QUANTITY_TOTAL", "scope", "ORDER",
                    "comparison", "EQ", "requiredTotal", target, "requestedTotal", requested, "actualTotal", actual,
                    "difference", target - actual, "lineNos", participating, "valid", valid,
                    "message", message(rule, "All sizes combined must total exactly " + target + " books")));
            if (!valid) violations.put("quantityTotal", "All sizes combined must total exactly " + target + " books; current total is " + actual);
        }
        AwardsOrderPolicy.validate(definition, order, normalized);
        return new NormalisationResult(order, normalized, aggregates, violations);
    }

    public void requireStage(Map<String, Object> definition, NormalisationResult result,
                             String stage, Set<String> assetKinds) {
        if (!Set.of("ON_PLACE", "BEFORE_DELIVERY").contains(stage)) throw error("stage", "Unsupported order stage");
        if ("ON_PLACE".equals(stage) && !result.violations().isEmpty()) {
            throw new ProductFormValidationException(result.violations());
        }
        for (var rule : rules(definition)) {
            var params = map(rule.get("params"));
            if (!"REQUIRE_ASSET".equals(rule.get("ruleType")) || !stage.equals(params.get("stage"))) continue;
            boolean applies = result.lines().stream().anyMatch(line -> {
                var combined = new LinkedHashMap<>(result.orderSelections());
                combined.putAll(map(line.get("optionSelections")));
                return matches(rule, combined);
            });
            String kind = String.valueOf(params.get("assetKind"));
            if (applies && !assetKinds.contains(kind)) throw error("assets." + kind, message(rule, "Upload " + kind + " before proceeding"));
        }
    }

    /** What the default artwork upload says and accepts. One order-level DESIGN upload, never required. */
    public static final String DEFAULT_ARTWORK_LABEL = "Sample design (optional)";
    public static final String DEFAULT_ARTWORK_ACCEPT = "image/png,image/jpeg,image/webp,application/pdf";
    public static final int DEFAULT_ARTWORK_MAX_BYTES = 5 * 1024 * 1024;
    public static final int DEFAULT_ARTWORK_PRIORITY = 50;

    /**
     * Every category offers one optional order-level artwork upload (decided 2026-11-12). It is derived here, not seeded, so
     * a category created or enabled later offers it too, and both the form a client receives and the server's upload check
     * read it from {@link #withDefaultArtwork}. A category that stores its own {@code OFFER_ASSET} rule for {@code DESIGN}
     * keeps that rule instead: an active one replaces the default (a different label, type list or cap), and one stored
     * inactive switches the upload off. The default carries no id because it is not a stored rule and cannot be edited.
     */
    public static Map<String, Object> defaultArtworkOffer(String categoryCode) {
        return row("categoryCode", categoryCode, "ruleType", "OFFER_ASSET", "targetField", null,
                "matchOptions", new LinkedHashMap<String, Object>(),
                "params", row("assetKind", "DESIGN", "label", DEFAULT_ARTWORK_LABEL, "accept", DEFAULT_ARTWORK_ACCEPT,
                        "maxBytes", DEFAULT_ARTWORK_MAX_BYTES),
                "priority", DEFAULT_ARTWORK_PRIORITY, "message", DEFAULT_ARTWORK_LABEL, "active", true);
    }

    /**
     * A category's stored rules (active and inactive) with the default artwork upload added when the category states no
     * {@code OFFER_ASSET} rule for {@code DESIGN} of its own, in whatever state. Inactive rules are kept, so the caller
     * decides what to show; an inactive stored offer is precisely what switches the default off.
     */
    public static List<Map<String, Object>> withDefaultArtwork(String categoryCode, List<Map<String, Object>> storedRules) {
        var rules = new ArrayList<>(storedRules == null ? List.<Map<String, Object>>of() : storedRules);
        boolean ownOffer = rules.stream().anyMatch(rule -> "OFFER_ASSET".equals(rule.get("ruleType"))
                && "DESIGN".equals(String.valueOf(map(rule.get("params")).get("assetKind"))));
        if (!ownOffer) rules.add(defaultArtworkOffer(categoryCode));
        return rules;
    }

    public static int round(int value, int multiple, String mode, int minimum) {
        if (value <= 0 || multiple <= 0 || minimum <= 0) throw error("pageCount", "Counts and rounding settings must be positive integers");
        long remainder = value % multiple;
        long down = value - remainder;
        long rounded = switch (mode) {
            case "NEAREST" -> remainder <= multiple / 2 ? down : down + multiple;
            case "UP" -> remainder == 0 ? value : down + multiple;
            case "DOWN" -> down;
            default -> throw error("params.mode", "Select NEAREST, UP or DOWN");
        };
        rounded = Math.max(rounded, minimum);
        if (rounded > Integer.MAX_VALUE) throw error("pageCount", "Rounded count is too large");
        return (int) rounded;
    }

    public static void validateRule(Map<String, Object> rule, List<Map<String, Object>> groups) {
        String type = String.valueOf(rule.get("ruleType"));
        var params = map(rule.get("params"));
        String target = String.valueOf(rule.get("targetField"));
        if (!Set.of("REQUIRE_QUANTITY_TOTAL", "ROUND_TO_MULTIPLE", "FLOOR_VALUE", "MIN_VALUE", "MAX_VALUE",
                "REQUIRE_ASSET", "OFFER_ASSET", "COST_ESTIMATE").contains(type)) {
            throw error("ruleType", "Unsupported rule type");
        }
        // Asset and estimate rules carry no numeric target; everything else works on a count.
        boolean untargeted = Set.of("REQUIRE_ASSET", "OFFER_ASSET", "COST_ESTIMATE").contains(type);
        if (!untargeted && !Set.of("BOOK_COUNT", "PAGE_COUNT").contains(target)) throw error("targetField", "Select books or printed pages");
        if (untargeted && rule.get("targetField") != null && !target.isBlank()) throw error("targetField", "This rule has no numeric target");
        switch (type) {
            case "REQUIRE_QUANTITY_TOTAL" -> {
                positiveInt(params.get("value"), "params.value");
                if (!"BOOK_COUNT".equals(target) || !"EQ".equals(params.get("comparison"))
                        || !"ORDER".equals(params.get("scope")) || !"ON_PLACE".equals(params.get("stage"))) {
                    throw error("params", "Quantity rules require BOOK_COUNT, EQ, ORDER and ON_PLACE");
                }
                exactKeys(params, Set.of("value", "comparison", "scope", "stage"));
            }
            case "ROUND_TO_MULTIPLE" -> {
                int multiple = positiveInt(params.get("multiple"), "params.multiple");
                int minimum = positiveInt(params.get("minimum"), "params.minimum");
                round(1, multiple, String.valueOf(params.get("mode")), minimum);
                if (minimum % multiple != 0) throw error("params.minimum", "Minimum must be a multiple of the rounding step");
                exactKeys(params, Set.of("multiple", "mode", "minimum"));
            }
            case "FLOOR_VALUE", "MIN_VALUE", "MAX_VALUE" -> {
                positiveInt(params.get("value"), "params.value");
                exactKeys(params, Set.of("value"));
            }
            case "REQUIRE_ASSET" -> {
                if (!Set.of("DESIGN", "PRE_DELIVERY_PHOTO").contains(String.valueOf(params.get("assetKind")))
                        || !Set.of("ON_PLACE", "BEFORE_DELIVERY").contains(String.valueOf(params.get("stage")))) {
                    throw error("params", "Choose a supported asset kind and stage");
                }
                exactKeys(params, Set.of("assetKind", "stage"));
            }
            // An optional upload. It never blocks placement, so it has no stage; it carries what the
            // field should say, what it accepts and how large a file may be.
            case "OFFER_ASSET" -> {
                if (!Set.of("DESIGN", "PRE_DELIVERY_PHOTO", "PRINT_REFERENCE").contains(String.valueOf(params.get("assetKind")))) {
                    throw error("params.assetKind", "Choose a supported asset kind");
                }
                if (params.get("maxBytes") != null) positiveInt(params.get("maxBytes"), "params.maxBytes");
                exactKeys(params, Set.of("assetKind", "label", "accept", "maxBytes", "multiple"));
            }
            // A read-only price estimate shown beside the lines. Every rate is a positive number so a
            // typo cannot silently produce a negative or zero price.
            case "COST_ESTIMATE" -> {
                if (!"SHEET_V1".equals(String.valueOf(params.get("model")))) throw error("params.model", "Unknown estimate model");
                for (var key : Set.of("a4Base", "a5Base", "a4PerSignature", "a5PerSignature", "foldingFee",
                        "band1Max", "band1", "band2Max", "band2", "band3", "printRate", "printMinUnits")) {
                    positiveInt(params.get(key), "params." + key);
                }
                exactKeys(params, Set.of("model", "a4Base", "a5Base", "a4PerSignature", "a5PerSignature", "foldingFee",
                        "band1Max", "band1", "band2Max", "band2", "band3", "printRate", "printMinUnits"));
            }
        }
        for (var entry : map(rule.get("matchOptions")).entrySet()) {
            var group = groups.stream().filter(g -> entry.getKey().equals(g.get("code"))).findFirst()
                    .orElseThrow(() -> error("matchOptions", "Unknown group: " + entry.getKey()));
            if (!(entry.getValue() instanceof String) || maps(group.get("options")).stream().noneMatch(o -> entry.getValue().equals(o.get("code")))) {
                throw error("matchOptions", "Unknown option for " + entry.getKey());
            }
            if ("REQUIRE_QUANTITY_TOTAL".equals(type) && !"ORDER".equals(group.get("scope"))) {
                throw error("matchOptions", "Order total rules may match order-level options only");
            }
        }
    }

    private static void exactKeys(Map<String, Object> params, Set<String> keys) {
        if (!keys.equals(params.keySet())) throw error("params", "Unexpected or missing rule parameters");
    }

    /**
     * Typed per-line values, keyed by group code, for groups that capture a measurement or free text
     * rather than a selection. Kept apart from option selections so rule matching stays exact.
     */
    private Map<String, Object> typedValues(List<Map<String, Object>> groups, Map<String, Object> raw, String scope, String path) {
        var values = new LinkedHashMap<String, Object>();
        for (var group : groups) {
            if (!active(group) || !scope.equals(group.get("scope")) || isSelect(group)) continue;
            String code = String.valueOf(group.get("code"));
            String type = String.valueOf(group.get("inputType"));
            Object input = raw.get(code);
            if (input == null || String.valueOf(input).isBlank()) {
                if (Boolean.TRUE.equals(group.get("required"))) throw error(path + "." + code, "Enter " + group.get("label"));
                continue;
            }
            String text = String.valueOf(input).trim();
            switch (type) {
                case "TEXT" -> {
                    if (code.endsWith("_LINK") || code.endsWith("_URL")) {
                        values.put(code, externalLink(text, path + "." + code));
                    } else {
                        if (text.length() > (Set.of("AWARD_TEXT", "CATEGORY_TEXT").contains(code) ? 2000 : 120)) throw error(path + "." + code, group.get("label") + " is too long");
                        values.put(code, text);
                    }
                }
                case "INTEGER" -> values.put(code, AwardsOrderPolicy.quantityField(code)
                        ? AwardsOrderPolicy.quantity(text, path + "." + code) : wholeNumber(text, path + "." + code));
                case "DECIMAL" -> {
                    java.math.BigDecimal number;
                    try {
                        number = new java.math.BigDecimal(text);
                    } catch (NumberFormatException e) {
                        throw error(path + "." + code, "Enter " + group.get("label") + " as a number");
                    }
                    if (number.signum() <= 0) throw error(path + "." + code, group.get("label") + " must be greater than zero");
                    if (number.scale() > 2) throw error(path + "." + code, group.get("label") + " allows at most two decimal places");
                    values.put(code, number);
                }
                default -> throw error(path + "." + code, "Unsupported input type");
            }
        }
        return values;
    }

    private static String externalLink(String value, String path) {
        if (value.length() > 2048) throw error(path, "The link is too long");
        try {
            URI uri = new URI(value);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getHost().isBlank()) {
                throw error(path, "Enter a valid HTTPS link");
            }
            return uri.toASCIIString();
        } catch (URISyntaxException exception) {
            throw error(path, "Enter a valid HTTPS link");
        }
    }

    private static boolean isSelect(Map<String, Object> group) {
        Object type = group.get("inputType");
        return type == null || "SELECT".equals(String.valueOf(type));
    }

    private Map<String, Object> selections(List<Map<String, Object>> groups, Map<String, Object> raw, String scope, String path) {
        var result = new LinkedHashMap<String, Object>();
        for (String key : raw.keySet()) {
            if (groups.stream().noneMatch(g -> key.equals(g.get("code")) && scope.equals(g.get("scope")) && active(g))) {
                throw error(path + "." + key, "Unknown selection or incorrect option scope");
            }
        }
        for (var group : groups) {
            if (!active(group) || !scope.equals(group.get("scope")) || !isSelect(group)) continue;
            String code = String.valueOf(group.get("code"));
            Object input = raw.get(code);
            if (input == null || String.valueOf(input).isBlank()) {
                if (Boolean.TRUE.equals(group.get("required"))) throw error(path + "." + code, "Select " + group.get("label"));
                continue;
            }
            if (!(input instanceof String)) throw error(path + "." + code, "Selection must be an option code");
            var option = maps(group.get("options")).stream().filter(o -> input.equals(o.get("code")) && active(o)).findFirst()
                    .orElseThrow(() -> error(path + "." + code, "Select an active option"));
            if (!"CONFIRMED".equals(option.get("specStatus"))) throw error(path + "." + code, "Specification pending from Custoking");
            result.put(code, row("code", option.get("code"), "label", option.get("label"), "spec", option.get("specText"),
                    "widthMm", option.get("widthMm"), "heightMm", option.get("heightMm")));
        }
        return result;
    }

    private void checkDependencies(Map<String, Object> definition, List<Map<String, Object>> groups, Map<String, Object> selections, String path) {
        var ids = new java.util.HashSet<Long>();
        for (var group : groups) {
            String selected = selectedCode(selections.get(String.valueOf(group.get("code"))));
            maps(group.get("options")).stream().filter(o -> selected.equals(o.get("code"))).forEach(o -> {
                if (o.get("id") instanceof Number n) ids.add(n.longValue());
            });
        }
        for (var dependency : maps(definition.get("dependencies"))) {
            if (Boolean.FALSE.equals(dependency.get("allowed")) && ids.contains(((Number) dependency.get("parentOptionId")).longValue())
                    && ids.contains(((Number) dependency.get("childOptionId")).longValue())) throw error(path + ".selections", "This option combination is unavailable");
        }
    }

    private static List<Map<String, Object>> rules(Map<String, Object> definition) {
        return maps(definition.get("rules")).stream().filter(ProductFormRuleEngine::active)
                .sorted(Comparator.<Map<String, Object>>comparingInt(r -> ((Number) r.getOrDefault("priority", 0)).intValue())
                        .thenComparingLong(r -> ((Number) r.getOrDefault("id", 0)).longValue())).toList();
    }

    private static boolean matches(Map<String, Object> rule, Map<String, Object> selections) {
        return map(rule.get("matchOptions")).entrySet().stream().allMatch(e -> String.valueOf(e.getValue()).equals(selectedCode(selections.get(e.getKey()))));
    }

    private static String selectedCode(Object selected) { return selected instanceof Map<?, ?> m ? String.valueOf(m.get("code")) : String.valueOf(selected); }
    private static boolean active(Map<String, Object> value) { return !Boolean.FALSE.equals(value.get("active")); }
    private static String message(Map<String, Object> rule, String fallback) { return rule.get("message") instanceof String s && !s.isBlank() ? s : fallback; }
    public static ProductFormValidationException error(String field, String message) { return new ProductFormValidationException(Map.of(field, message)); }
    public static int positiveInt(Object value, String field) {
        if (!(value instanceof Number)) throw error(field, "Enter a positive whole number up to 2147483647");
        return wholeNumber(value.toString(), field);
    }
    /**
     * A typed whole-number field (GSM, page copies), which arrives as the trimmed text {@link #typedValues} reads every typed
     * input as. Counts and rule parameters go through {@link #positiveInt} instead, which also insists on a JSON number.
     */
    private static int wholeNumber(String text, String field) {
        try {
            int result = new BigDecimal(text).intValueExact();
            if (result <= 0) throw new NumberFormatException();
            return result;
        } catch (ArithmeticException | NumberFormatException exception) { throw error(field, "Enter a positive whole number up to 2147483647"); }
    }
    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object value) {
        if (value == null) return Map.of();
        if (!(value instanceof Map<?, ?>)) throw error("definition", "Expected an object");
        return (Map<String, Object>) value;
    }
    @SuppressWarnings("unchecked")
    public static List<Map<String, Object>> maps(Object value) {
        if (value == null) return List.of();
        if (!(value instanceof List<?> list) || list.stream().anyMatch(item -> !(item instanceof Map<?, ?>))) throw error("definition", "Expected an object list");
        return (List<Map<String, Object>>) value;
    }
    public static Map<String, Object> row(Object... values) {
        var result = new LinkedHashMap<String, Object>();
        for (int i = 0; i < values.length; i += 2) result.put(String.valueOf(values[i]), values[i + 1]);
        return result;
    }
}
