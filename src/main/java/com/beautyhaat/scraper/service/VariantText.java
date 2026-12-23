package com.beautyhaat.scraper.service;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Size and colour for the main store's "variation" (one size and one colour per product).
 * The size comes from the scraped size text, or from the name ("30 ml"). A colour is only taken when the name says it
 * clearly, for example "Shade 02 Natural Beige" or "Colour: Rose"; otherwise it stays empty rather than guessing.
 */
final class VariantText {

    private static final Pattern AMOUNT = Pattern.compile(
            "(?i)(\\d+(?:\\.\\d+)?\\s?(?:ml|gm|g|kg|l|oz|fl\\.? ?oz|pcs|pc|pack|sheets?|tablets?|capsules?))\\b");
    private static final Pattern COLOR = Pattern.compile(
            "(?i)\\b(?:shade|colou?r|tone)\\b\\s*[:\\-]?\\s*([\\p{L}\\p{N}#.' ]{1,40})");

    private VariantText() {
    }

    /** The scraped size text if there is one, else the first amount in the name, else null. */
    static String size(String scrapedSize, String name) {
        String s = scrapedSize == null ? "" : scrapedSize.trim();
        if (!s.isEmpty()) {
            return s.length() > 60 ? s.substring(0, 60).trim() : s;
        }
        if (name != null) {
            Matcher m = AMOUNT.matcher(name);
            if (m.find()) return m.group(1).trim();
        }
        return null;
    }

    /** A colour / shade written in the name, or null. */
    static String color(String name) {
        if (name == null) return null;
        Matcher m = COLOR.matcher(name);
        if (!m.find()) return null;
        // stop at the size or a separator that starts another part of the name
        String c = m.group(1).split("(?i)\\s+(?:\\d+(?:\\.\\d+)?\\s?(?:ml|gm|g|kg)\\b|-\\s|–)", 2)[0].trim();
        return c.isEmpty() ? null : c;
    }
}
