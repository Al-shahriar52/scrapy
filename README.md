# Shajgoj Scraper (Spring Boot)

Scrapes products from https://shop.shajgoj.com/shop?page=N into a database and lets you
list, search, edit and delete them from a simple web page.

## Run
Requirements: Java 17+ and Maven.

    mvn spring-boot:run

Open http://localhost:8081 , set the page range (leave "To page" empty for all pages) and press **Run scraper**.
Products appear in the table as pages are saved. Re-running updates existing products (matched by URL slug) instead of duplicating them.

## What is saved
From the shop listing: name, link, image, regular/sale price, discount %, size, badge.
From each product's own page (tick "Also open each product page", on by default):
`sku`, `description`, `rating`, `numReviews`, `brand`, `category`, `subCategory`, `tags` (many per product) and the full
breadcrumb path (`categoryPath`). `category` is the first breadcrumb item (e.g. Skin) and `subCategory` the last one
(e.g. Skin Lightening). Rating and review count stay empty for products that have no reviews on the site.
Opening every product page is one extra request per product (1.5 s each by default), so a full run takes hours.
Products that already have details are skipped on the next run unless you tick "Re-read details".

## AI content with Gemini (free tier)
1. Create a free key at https://aistudio.google.com/apikey (no card needed).
2. Give it to the app as the environment variable `GEMINI_API_KEY`, then restart.
   * IntelliJ: Run > Edit Configurations > Environment variables > `GEMINI_API_KEY=your_key`
   * Windows terminal: `set GEMINI_API_KEY=your_key` then `mvn spring-boot:run`
   * Linux/macOS: `export GEMINI_API_KEY=your_key`
3. In the page, open the **AI content (Gemini)** panel, choose how many products (start with 5-10), press **Generate SEO content**.

For every product it writes: SEO name, slug, meta description, English description and 4 Bangla benefit lines, then draws
two pictures into `./data/images` (served at `/media/...`):
* `<slug>.jpg` - the real product photo on a clean white square (not changed by AI, so the label stays correct)
* `<slug>-benefits-bn.jpg` - the photo plus the Bangla benefit lines, drawn with the bundled Noto Sans Bengali font
  (so the Bangla spelling is always exactly what you see in the review box)

Everything starts as **Draft**. Press **SEO** on a row to read it, fix any line, **Save & redraw pictures**, and
**Save & approve**. Approved products are never overwritten by later batches.

Free-tier notes
* The batch waits 6.5 s between products (`gemini.delay-ms`) to stay under ~10 requests/minute. If Google's limit for
  your key is lower, raise it. When the daily free quota is used up the batch stops with a message; run it again the next
  day, it continues with products that have no content yet.
* `gemini.model=gemini-flash-latest` follows Google's current Flash model. If Google retires a name you get a clear
  error; open `/api/ai/models` to see the names your key can use and set `gemini.model`.
* Google may use free-tier prompts to improve its products. Product names and descriptions are all that is sent.
* Please have a Bangla speaker read the first batch, and check claims on cosmetics before publishing.
* Only the product photo's URL is downloaded for the pictures. PNG/JPEG/GIF work; WebP/AVIF photos are reported as failed.

## Send products to your main store (Ecom_backend)

The scraper can push a product into your main BeautyHaat store. It logs in as an admin and calls the same API as your admin
panel's "Add product" form (`POST /api/v1/product/add`), so **nothing in the main project has to change**.

1. Start Ecom_backend, then set these before starting the scraper (use an admin account of the main store):
   `STORE_EMAIL`, `STORE_PASSWORD`, and `STORE_BASE_URL` if it is not `http://localhost:8080`.
2. In the page use **Send to main store** (batch, approved products only by default) or the **To store** button on a row.

What is sent: SEO name (or the scraped name), SEO description (or the scraped one), SKU, prices (regular price = original price,
sale price = discounted price), rating, quantity (`store.default-quantity`, default 50), and the pictures: the two AI pictures
if they exist, otherwise the original photo (`store.include-original-photo=true` adds the original photo too).
Products arrive as **DRAFT** (`store.publish=false`), so you can check them in your admin panel and publish there.

* Brand, category and sub-category are matched by name (ignoring case). Missing ones are created in the main store
  (`store.create-missing=true`).
* The main store keeps **one tag** per product: the first scraped tag that exists there, else `store.default-tag-id`,
  else the first tag it has.
* The main store makes the product URL slug from the name, so the SEO name decides the slug. Its product has no meta-description
  field, so that text stays in the scraper.
* A product that was sent gets "In store" and cannot be sent twice. If the SKU already exists in the main store, that product is
  skipped with the store's message and the others continue. A wrong login or an unreachable store stops the batch.

### Select products, send them, update their SEO

Tick products in the list (the top box selects the whole page; the selection stays while you change pages). A bar appears:

* **Send selected to store** sends the ticked products that are not in the store yet.
* **Update SEO in store** changes the name and description of ticked products that are already in the store. It reads the
  current price, stock, status and pictures from the store first and sends them back unchanged. Tick **also replace pictures**
  to swap the store's pictures for the current AI pictures.
* Size (from the scraped size, else the amount in the name, e.g. `100ml`) and colour (only when the name says `Shade ...`) are sent
  as a variation. A product that already has variations in the store is not given another one.
* Rating and review count are **not** sent: the main store sets them from real customer reviews only (they start at 0).

## Database
* Default: file-based H2 in ./data (no setup). Console: http://localhost:8081/h2-console , JDBC URL `jdbc:h2:file:./data/shajgoj`, user `sa`, empty password.
* MySQL: edit `src/main/resources/application-mysql.properties`, then
  `mvn spring-boot:run -Dspring-boot.run.profiles=mysql`

## API
| Method | URL | Purpose |
|---|---|---|
| GET | /api/products?q=&page=&size=&sortBy=&dir= | list / search |
| PUT | /api/products/{id} | update |
| DELETE | /api/products/{id} | delete |
| POST | /api/scrape?startPage=1&endPage=&details=true&refresh=false | start scraping |
| GET | /api/scrape/status | progress |
| POST | /api/scrape/stop | stop |
| POST | /api/ai/generate?limit=10&images=true&regenerate=false | start AI batch |
| GET | /api/ai/status, /api/ai/models | progress, usable Gemini model names |
| POST | /api/ai/stop | stop the batch |
| POST | /api/ai/products/{id}/generate | write content for one product now |
| POST | /api/ai/products/{id}/images | redraw the two pictures from the saved text |
| PUT | /api/ai/products/{id}/seo | save edits / approve |

## Settings (application.properties)
`scraper.delay-ms` (pause between pages, default 1500), `scraper.max-pages`, `scraper.timeout-ms`.
Keep the delay polite and check the site's terms/robots.txt before scraping at scale.

## If nothing is scraped
The parser reads product links (`/product/<slug>`) and the price text in each card. If the site changes
its layout, adjust `ProductParser.java`. Run `mvn test` to check the parser against the sample HTML in `ProductParserTest`.


## Pictures made by Gemini (own style every time)

By default (`gemini.image-mode=gemini`) the Gemini image model designs both pictures itself. It gets the product photo, name,
brand, category and the Bangla benefit lines, and decides the scene, style, colours and layout on its own, so every product looks
different and not like Shajgoj. The prompts are in `ImagePrompts.java`; edit them to steer the look.

* Image models have **no free tier** (about US$0.04 per picture for `gemini-2.5-flash-image`). Turn on billing for your API key
  in Google AI Studio, otherwise you get "image generation has no free tier".
* AI pictures can misspell Bangla or label text: check each one in the SEO review box before approving.
* `gemini.image-mode=code` uses the old simple pictures drawn in code (free). `gemini.image-fallback=true` uses them
  automatically whenever Gemini cannot draw.
