package com.beautyhaat.scraper.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings for sending products to the main BeautyHaat store (Ecom_backend). */
@ConfigurationProperties(prefix = "store")
public class StoreProperties {

    /** Base URL of Ecom_backend, for example http://localhost:8080 */
    private String baseUrl = "http://localhost:8080";
    /** Email (or phone) and password of an admin account of the main store. Set them as environment variables. */
    private String email = "";
    private String password = "";
    /** Stock quantity given to every product sent (the scraper does not know your stock). */
    private int defaultQuantity = 50;
    /** false = products arrive as DRAFT so you can check them in your admin panel and publish yourself. */
    private boolean publish = false;
    /** Create the brand / category / sub-category in the main store when it does not exist yet. */
    private boolean createMissing = true;
    /** Tag id used when none of the product's tags exists in the main store (0 = use the first tag there). */
    private long defaultTagId = 0;
    /** Also upload the original Shajgoj photo (as the first image) next to the AI pictures. */
    private boolean includeOriginalPhoto = false;
    private int timeoutMs = 60000;

    public String getBaseUrl() { return baseUrl; }
    public void setBaseUrl(String baseUrl) { this.baseUrl = baseUrl; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getPassword() { return password; }
    public void setPassword(String password) { this.password = password; }
    public int getDefaultQuantity() { return defaultQuantity; }
    public void setDefaultQuantity(int defaultQuantity) { this.defaultQuantity = defaultQuantity; }
    public boolean isPublish() { return publish; }
    public void setPublish(boolean publish) { this.publish = publish; }
    public boolean isCreateMissing() { return createMissing; }
    public void setCreateMissing(boolean createMissing) { this.createMissing = createMissing; }
    public long getDefaultTagId() { return defaultTagId; }
    public void setDefaultTagId(long defaultTagId) { this.defaultTagId = defaultTagId; }
    public boolean isIncludeOriginalPhoto() { return includeOriginalPhoto; }
    public void setIncludeOriginalPhoto(boolean includeOriginalPhoto) { this.includeOriginalPhoto = includeOriginalPhoto; }
    public int getTimeoutMs() { return timeoutMs; }
    public void setTimeoutMs(int timeoutMs) { this.timeoutMs = timeoutMs; }
}
