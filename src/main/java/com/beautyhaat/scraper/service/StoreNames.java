package com.beautyhaat.scraper.service;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Small helpers for matching names between the scraper and the main store. */
final class StoreNames {

    private StoreNames() {
    }

    /** Names are compared ignoring case and extra spaces. */
    static String key(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    /** The main store keeps one tag per product: the first scraped tag that exists there, else the default, else its first tag. */
    static long pickTag(Map<String, Long> storeTags, List<String> scrapedTags, long defaultTagId) {
        for (String t : scrapedTags) {
            Long id = storeTags.get(key(t));
            if (id != null) return id;
        }
        if (defaultTagId > 0) return defaultTagId;
        return storeTags.values().stream().min(Long::compare).orElse(0L);
    }
}
