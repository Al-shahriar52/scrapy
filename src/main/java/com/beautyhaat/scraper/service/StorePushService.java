package com.beautyhaat.scraper.service;

import com.beautyhaat.scraper.model.Product;
import com.beautyhaat.scraper.model.Tag;
import com.beautyhaat.scraper.repository.ProductRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Sends a scraped product to the main store (Ecom_backend) through its admin API. */
@Service
public class StorePushService {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ProductRepository repository;
    private final StoreClient store;
    private final StoreProperties props;
    private final ImageService images;

    public StorePushService(ProductRepository repository, StoreClient store, StoreProperties props, ImageService images) {
        this.repository = repository;
        this.store = store;
        this.props = props;
        this.images = images;
    }

    /** Names -> ids of the main store, loaded once per batch so we do not ask for every product again. */
    public static final class Lookups {
        final Map<String, Long> brands = new HashMap<>();
        final Map<String, Long> categories = new HashMap<>();
        final Map<Long, Map<String, Long>> subCategories = new HashMap<>();
        final Map<String, Long> tags = new HashMap<>();
        boolean loaded;
    }

    public Lookups newLookups() {
        return new Lookups();
    }

    /** @return the product with its main store id saved */
    public Product push(Long id, Lookups lk) throws StoreException {
        Product p = repository.findById(id).orElseThrow(() -> new StoreException(StoreException.Kind.ITEM, "Product not found: " + id));
        if (p.getMainProductId() != null) {
            throw new StoreException(StoreException.Kind.ITEM, "Already sent to the main store (product #" + p.getMainProductId() + ")");
        }
        BigDecimal regular = p.getRegularPrice() != null ? p.getRegularPrice() : p.getSalePrice();
        BigDecimal sale = p.getSalePrice() != null ? p.getSalePrice() : regular;
        if (regular == null || regular.signum() <= 0) {
            throw new StoreException(StoreException.Kind.ITEM, "This product has no price");
        }
        if (p.getBrand() == null || p.getCategory() == null || p.getSubCategory() == null) {
            throw new StoreException(StoreException.Kind.ITEM,
                    "Brand, category and sub-category are needed. Run the scraper with \"Also open each product page\" for this product.");
        }
        load(lk);

        long brandId = brandId(lk, p.getBrand().getName());
        long categoryId = categoryId(lk, p.getCategory().getName());
        long subCategoryId = subCategoryId(lk, categoryId, p.getSubCategory().getName());
        long tagId = tagId(lk, p.getTags().stream().map(Tag::getName).toList());

        ObjectNode dto = JSON.createObjectNode();
        dto.put("name", firstNonBlank(p.getSeoName(), p.getName()));
        dto.put("description", firstNonBlank(p.getSeoDescription(), p.getDescription(), p.getName()));
        dto.put("brandId", brandId);
        dto.put("categoryId", categoryId);
        dto.put("subCategoryId", subCategoryId);
        dto.put("tagId", tagId);
        dto.put("status", props.isPublish() ? "PUBLISHED" : "DRAFT");
        dto.put("originalPrice", regular.doubleValue());
        dto.put("discountedPrice", sale.doubleValue());
        dto.put("quantity", props.getDefaultQuantity());
        dto.put("sku", firstNonBlank(p.getSku(), "SJ-" + p.getId()));
        if (p.getRating() != null) dto.put("rating", p.getRating());
        addVariation(dto, p);

        Long mainId = store.addProduct(dto, uploads(p));
        p.setMainProductId(mainId != null ? mainId : -1L); // -1 = created, but the store did not tell us the id
        p.setMainPushedAt(LocalDateTime.now());
        return repository.save(p);
    }

    /** One size / colour variation for the main store, when the product has any. */
    private static void addVariation(ObjectNode dto, Product p) {
        String size = VariantText.size(p.getSize(), p.getName());
        String color = VariantText.color(p.getName());
        if (size == null && color == null) return;
        ObjectNode v = dto.putArray("variations").addObject();
        if (size != null) v.put("size", size);
        if (color != null) v.put("color", color);
    }

    /**
     * Updates a product that was already sent: its name and description (the SEO text), and optionally its pictures.
     * Price, stock, status, brand, category and the rest are read from the main store first and sent back unchanged,
     * because the store's update call overwrites everything.
     *
     * @param replacePictures true = delete the store's pictures and upload the current AI pictures; false = keep them
     */
    public Product update(Long id, Lookups lk, boolean replacePictures) throws StoreException {
        Product p = repository.findById(id).orElseThrow(() -> new StoreException(StoreException.Kind.ITEM, "Product not found: " + id));
        Long mainId = p.getMainProductId();
        if (mainId == null) {
            throw new StoreException(StoreException.Kind.ITEM, "Not sent to the main store yet. Send it first.");
        }
        if (mainId <= 0) {
            throw new StoreException(StoreException.Kind.ITEM, "The main store did not tell us this product's id when it was sent, so it cannot be updated from here.");
        }
        JsonNode cur = store.getProduct(mainId);
        JsonNode detail = store.getDetail(mainId);

        ObjectNode dto = JSON.createObjectNode();
        dto.put("productId", mainId);
        dto.put("name", firstNonBlank(p.getSeoName(), p.getName()));
        dto.put("description", firstNonBlank(p.getSeoDescription(), cur.path("description").asText(""), p.getDescription(), p.getName()));
        for (String f : List.of("originalPrice", "discountedPrice", "quantity")) {
            if (!cur.path(f).isNumber()) {
                throw new StoreException(StoreException.Kind.ITEM, "The main store did not return \"" + f + "\" for product #" + mainId);
            }
            dto.set(f, cur.get(f));
        }
        dto.put("sku", firstNonBlank(cur.path("sku").asText(""), p.getSku(), "SJ-" + p.getId()));
        if (cur.path("rating").isNumber()) dto.set("rating", cur.get("rating"));
        if (cur.path("status").isTextual()) dto.set("status", cur.get("status")); // keeps a published product published

        // ids: what the store has, and only when it does not say, look them up by name
        if (!cur.path("brandId").isNumber() || !cur.path("categoryId").isNumber() || !cur.path("subCategoryId").isNumber()) {
            load(lk);
        }
        long categoryId = cur.path("categoryId").isNumber() ? cur.path("categoryId").asLong() : categoryId(lk, p.getCategory().getName());
        dto.put("brandId", cur.path("brandId").isNumber() ? cur.path("brandId").asLong() : brandId(lk, p.getBrand().getName()));
        dto.put("categoryId", categoryId);
        dto.put("subCategoryId", cur.path("subCategoryId").isNumber() ? cur.path("subCategoryId").asLong() : subCategoryId(lk, categoryId, p.getSubCategory().getName()));
        if (cur.path("tagId").isNumber()) {
            dto.put("tagId", cur.path("tagId").asLong());
        } else {
            load(lk);
            dto.put("tagId", tagId(lk, p.getTags().stream().map(Tag::getName).toList()));
        }

        // the store's update ADDS variations every time, so only add them when the product has none yet
        if (!detail.path("variations").isArray() || detail.path("variations").isEmpty()) {
            addVariation(dto, p);
        }

        List<StoreClient.Upload> files = List.of();
        var keep = dto.putArray("retainedImageUrls");
        if (replacePictures) {
            files = uploads(p);
        } else {
            for (JsonNode u : detail.path("imageUrls")) keep.add(u.asText());
        }
        store.updateProduct(dto, files);
        p.setMainPushedAt(LocalDateTime.now());
        return repository.save(p);
    }

    // ---------------------------------------------------------------- ids in the main store

    private void load(Lookups lk) throws StoreException {
        if (lk.loaded) return;
        for (JsonNode n : store.brands()) put(lk.brands, n);
        for (JsonNode n : store.categories()) put(lk.categories, n);
        for (JsonNode n : store.tags()) put(lk.tags, n);
        lk.loaded = true;
    }

    private static void put(Map<String, Long> map, JsonNode n) {
        if (n.path("id").isNumber()) map.put(key(n.path("name").asText("")), n.path("id").asLong());
    }

    private long brandId(Lookups lk, String name) throws StoreException {
        Long id = lk.brands.get(key(name));
        if (id == null) {
            requireCreate("brand", name);
            id = store.createBrand(name.trim());
            lk.brands.put(key(name), id);
        }
        return id;
    }

    private long categoryId(Lookups lk, String name) throws StoreException {
        Long id = lk.categories.get(key(name));
        if (id == null) {
            requireCreate("category", name);
            id = store.createCategory(name.trim());
            lk.categories.put(key(name), id);
        }
        return id;
    }

    private long subCategoryId(Lookups lk, long categoryId, String name) throws StoreException {
        Map<String, Long> subs = lk.subCategories.get(categoryId);
        if (subs == null) {
            subs = new HashMap<>();
            for (JsonNode n : store.subCategories(categoryId)) put(subs, n);
            lk.subCategories.put(categoryId, subs);
        }
        Long id = subs.get(key(name));
        if (id == null) {
            requireCreate("sub-category", name);
            id = store.createSubCategory(name.trim(), categoryId);
            subs.put(key(name), id);
        }
        return id;
    }

    /** The main store allows one tag per product: the first scraped tag that exists there, else the default. */
    private long tagId(Lookups lk, List<String> scrapedTags) throws StoreException {
        long id = StoreNames.pickTag(lk.tags, scrapedTags, props.getDefaultTagId());
        if (id <= 0) {
            throw new StoreException(StoreException.Kind.ITEM,
                    "The main store has no tags. Create a tag in your admin panel, or set store.default-tag-id.");
        }
        return id;
    }

    private void requireCreate(String what, String name) throws StoreException {
        if (!props.isCreateMissing()) {
            throw new StoreException(StoreException.Kind.ITEM,
                    "The " + what + " \"" + name + "\" does not exist in the main store (store.create-missing is off)");
        }
    }

    private static String key(String s) {
        return StoreNames.key(s);
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v.trim();
        }
        return "";
    }

    // ---------------------------------------------------------------- pictures

    /** AI pictures when they exist (product picture first), otherwise the original photo. */
    private List<StoreClient.Upload> uploads(Product p) throws StoreException {
        List<StoreClient.Upload> out = new ArrayList<>();
        try {
            boolean ai = false;
            List<String> names = new ArrayList<>();
            if (p.getProductImageFile() != null) names.add(p.getProductImageFile());
            if (p.getBenefitImageFile() != null) names.add(p.getBenefitImageFile());
            List<StoreClient.Upload> aiFiles = new ArrayList<>();
            for (String n : names) {
                Path f = images.directory().resolve(n).normalize();
                if (f.startsWith(images.directory()) && Files.isRegularFile(f)) {
                    aiFiles.add(new StoreClient.Upload(n, "image/jpeg", Files.readAllBytes(f)));
                    ai = true;
                }
            }
            if (!ai || props.isIncludeOriginalPhoto()) {
                out.add(original(p));
            }
            out.addAll(aiFiles);
        } catch (IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new StoreException(StoreException.Kind.ITEM, "Could not get the product pictures: " + e.getMessage());
        }
        if (out.isEmpty()) {
            throw new StoreException(StoreException.Kind.ITEM, "This product has no picture");
        }
        return out;
    }

    private StoreClient.Upload original(Product p) throws IOException, InterruptedException {
        BufferedImage img = images.download(p.getImageUrl());
        BufferedImage rgb = new BufferedImage(img.getWidth(), img.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, rgb.getWidth(), rgb.getHeight());
        g.drawImage(img, 0, 0, null);
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(rgb, "jpg", out);
        return new StoreClient.Upload("shajgoj-" + p.getId() + ".jpg", "image/jpeg", out.toByteArray());
    }
}
