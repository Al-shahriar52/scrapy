package com.beautyhaat.scraper.service;

import java.util.List;

/**
 * The prompts for Gemini's image model. They name the product and give the model the freedom to invent its own
 * look every time - no fixed background, layout, colours or style.
 */
final class ImagePrompts {

    private ImagePrompts() {
    }

    static String product(String name, String brand, String category) {
        return """
                The attached photo shows a real beauty product: %s%s%s.

                Create a brand-new, original, premium advertising picture of this product, the kind a top beauty brand would \
                publish. You are the art director: invent your own concept, scene, background, lighting, props, colours, mood and \
                composition, whatever you feel suits this particular product best. Make it look completely different from the \
                attached photo and from any other shop's product picture; every product deserves its own fresh idea.

                Only keep the product itself recognisable (its pack shape and label). Do not copy the background of the attached photo, \
                and do not add any shop names, prices, discount badges or delivery banners. Square picture.
                """.formatted(name, brand == null || brand.isBlank() ? "" : ", brand " + brand,
                category == null || category.isBlank() ? "" : ", category " + category);
    }

    static String benefits(String name, String brand, String category, List<String> benefitLinesBn) {
        StringBuilder lines = new StringBuilder();
        for (String l : benefitLinesBn) {
            lines.append("- ").append(l).append('\n');
        }
        return """
                The attached photo shows a real beauty product: %s%s%s.

                Design an original, beautiful "benefits" picture for this product, in Bangla, for a Bangladeshi beauty shop's social media. \
                You are the art director: invent your own concept, layout, background, colours, typography, icons and decoration, \
                whatever you feel suits this product best, and make it different every time.

                The picture should show the product (recognisable pack and label), a title meaning "Benefits of <product name>" \
                (the Bangla word is উপকারিতা), and the benefit lines below. Write the Bangla exactly as given, letter for letter, \
                in clear, correct Bangla script; do not change, translate or add words to them.

                Benefit lines:
                %s
                Do not add shop names, prices, discount badges or delivery banners. Square picture.
                """.formatted(name, brand == null || brand.isBlank() ? "" : ", brand " + brand,
                category == null || category.isBlank() ? "" : ", category " + category, lines);
    }
}
