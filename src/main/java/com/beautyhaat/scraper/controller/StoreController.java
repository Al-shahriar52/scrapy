package com.beautyhaat.scraper.controller;

import com.beautyhaat.scraper.dto.ProductResponse;
import com.beautyhaat.scraper.model.Product;
import com.beautyhaat.scraper.repository.ProductRepository;
import com.beautyhaat.scraper.service.StoreClient;
import com.beautyhaat.scraper.service.StoreException;
import com.beautyhaat.scraper.service.StorePushService;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Sending scraped products to the main BeautyHaat store. */
@RestController
@RequestMapping("/api/store")
public class StoreController {

    private final StorePushService push;
    private final StoreClient store;
    private final ProductRepository repository;

    public StoreController(StorePushService push, StoreClient store, ProductRepository repository) {
        this.push = push;
        this.store = store;
        this.repository = repository;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("configured", store.isConfigured());
        out.put("baseUrl", store.baseUrl());
        return out;
    }

    /** Sends one product. */
    @PostMapping("/products/{id}/push")
    public ProductResponse pushOne(@PathVariable Long id) {
        try {
            Product p = push.push(id, push.newLookups());
            return ProductResponse.from(p);
        } catch (StoreException e) {
            throw new ResponseStatusException(e.isFatal() ? HttpStatus.BAD_GATEWAY : HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    /**
     * Sends a batch, one after the other. A product that fails does not stop the others; a login or connection
     * problem stops the batch.
     *
     * @param onlyApproved true = only products whose SEO text you approved
     */
    @PostMapping("/push")
    public Map<String, Object> pushBatch(@RequestParam(defaultValue = "10") int limit,
                                         @RequestParam(defaultValue = "true") boolean onlyApproved) {
        int n = Math.max(1, Math.min(limit, 50));
        List<Long> ids = onlyApproved
                ? repository.idsApprovedNotSent(PageRequest.of(0, n))
                : repository.idsNotSent(PageRequest.of(0, n));
        StorePushService.Lookups lookups = push.newLookups();
        int sent = 0;
        String stopped = null;
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Long id : ids) {
            try {
                push.push(id, lookups);
                sent++;
            } catch (StoreException e) {
                Map<String, Object> f = new LinkedHashMap<>();
                f.put("id", id);
                f.put("name", repository.findById(id).map(Product::getName).orElse("#" + id));
                f.put("message", e.getMessage());
                failed.add(f);
                if (e.isFatal()) {
                    stopped = e.getMessage();
                    break;
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tried", ids.size());
        out.put("sent", sent);
        out.put("failed", failed);
        out.put("stopped", stopped);
        return out;
    }

    /** One product that was already sent: update its SEO text (and pictures when asked) in the main store. */
    @PostMapping("/products/{id}/update")
    public ProductResponse updateOne(@PathVariable Long id, @RequestParam(defaultValue = "false") boolean replacePictures) {
        try {
            return ProductResponse.from(push.update(id, push.newLookups(), replacePictures));
        } catch (StoreException e) {
            throw new ResponseStatusException(e.isFatal() ? HttpStatus.BAD_GATEWAY : HttpStatus.UNPROCESSABLE_ENTITY, e.getMessage());
        }
    }

    /** The products ticked in the page. */
    public record SelectedRequest(List<Long> ids, String mode, Boolean replacePictures) {
    }

    /**
     * Works on the ticked products, one after the other.
     * mode "send"   = send to the main store (products already sent are skipped)
     * mode "update" = update the SEO text (and pictures if replacePictures) of products that were already sent
     * (products not sent yet are skipped). A failing product does not stop the rest; a login or connection problem does.
     */
    @PostMapping("/push-selected")
    public Map<String, Object> pushSelected(@RequestBody SelectedRequest req) {
        if (req == null || req.ids() == null || req.ids().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tick at least one product");
        }
        boolean update = "update".equalsIgnoreCase(req.mode());
        boolean replace = Boolean.TRUE.equals(req.replacePictures());
        List<Long> ids = req.ids().stream().distinct().limit(100).toList();
        StorePushService.Lookups lookups = push.newLookups();
        int done = 0;
        String stopped = null;
        List<Map<String, Object>> skipped = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();
        for (Long id : ids) {
            Product current = repository.findById(id).orElse(null);
            if (current == null) {
                failed.add(row(id, "#" + id, "Product not found"));
                continue;
            }
            boolean sentAlready = current.getMainProductId() != null;
            if (!update && sentAlready) {
                skipped.add(row(id, current.getName(), "Already in the main store"));
                continue;
            }
            if (update && !sentAlready) {
                skipped.add(row(id, current.getName(), "Not sent to the main store yet"));
                continue;
            }
            try {
                if (update) push.update(id, lookups, replace); else push.push(id, lookups);
                done++;
            } catch (StoreException e) {
                failed.add(row(id, current.getName(), e.getMessage()));
                if (e.isFatal()) {
                    stopped = e.getMessage();
                    break;
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("tried", ids.size());
        out.put("sent", done);
        out.put("skipped", skipped);
        out.put("failed", failed);
        out.put("stopped", stopped);
        return out;
    }

    private static Map<String, Object> row(Long id, String name, String message) {
        Map<String, Object> f = new LinkedHashMap<>();
        f.put("id", id);
        f.put("name", name);
        f.put("message", message);
        return f;
    }
}
