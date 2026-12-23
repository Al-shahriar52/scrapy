package com.beautyhaat.scraper.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class VariantTextTest {

    @Test
    void sizeComesFromScrapedTextFirstThenFromTheName() {
        assertEquals("50 gm", VariantText.size("50 gm", "Anything"));
        assertEquals("100ml", VariantText.size(null, "Cosrx Snail Essence 100ml"));
        assertNull(VariantText.size("", "No amount here"));
    }

    @Test
    void colourOnlyWhenTheNameSaysShade() {
        assertEquals("02 Rose", VariantText.color("Maybelline Lipstick Shade 02 Rose - 3g"));
        assertNull(VariantText.color("Plain Cream 50ml"));
    }
}
