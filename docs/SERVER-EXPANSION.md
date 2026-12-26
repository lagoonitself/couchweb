# Server Architecture & Expansion Guide

## Live Config Layers
1. **`assets/backends.json`** (synced to `freedooom/assets/`, `freedooom-mobile/assets/`, and `freedooom-desktop/ui/`) — **19 entries: 14 enabled, 5 disabled**:
   - **Stage 1 (7 enabled, launched at `t=0ms`)**: `PlavioHD`, `Abyssus`, `HdHub`, `Hyper`, `VegaPlay`, `Muft`, `WebStreamr` (Masoko).
   - **Stage 2 (7 enabled, launched after `WIDEN_DELAY_MS = 850ms`)**: `Archive Index` (movie+series), `Auto Scraper` (movie+series), `Archive` (direct), `Archive DZ` (movie+series mirror), `Stravo II` (mirror), `Raptor` (4K/1080p multi-CDN), `AKO` (headerless 1080p MP4, Arabic subs possible).
   - **Disabled (`enabled: false`)**: `Yastream` (<=720p), `NuviBox` (empty upstream), `LE MOVIE` (placeholder image segments), `Kydra Web` (Render 503 suspended, PT-BR), `HungrySturdy` (Vercel 402).
   - **Noise filter**: `macdn.aoneroom.com` (0.8 MB dummy stub returned across multiple addons) is blocked globally in `StreamSniffer.isNoiseUrl`.
   - **Round-2 candidates noted but not enabled by default:**
     - **111477** (`https://st.111477.xyz/config/aHR0cHM6Ly9hLjExMTQ3Ny54eXovOjpsaW1pdD0z`) — blocks datacenter IPs; worth testing directly from an Indian residential IP.
     - **PencariMovie** (`https://stream.pencarimovie.com`) — large 4K/1080p Telegram bridge, but slow (11–17s listing, 8–16s TTFB, split/XML entries).
     - **EinthusanTV** (`https://einthusan.asaddon.com/{telugu,hindi,tamil,...}`) — Java verification showed 875×480 streams and Einthusan geo-blocks India IPs.
     - **Eclipsia** (`https://f7314853d757-eclipsia-docker.baby-beamup.club`) — timed out 5/5 in Java (`7.5–11.0s`).
2. **Remote / OTA Updates (zero app rebuild needed)**:
   - On startup, TV, mobile, and desktop load the cached remote `backends.json` if valid (`StreamBackend.resolveInitialBackendsJson`), falling back to bundled `assets/backends.json`.
   - In the background, apps fetch `StreamBackend.REMOTE_BACKENDS_URL` (`https://raw.githubusercontent.com/lagoonitself/lagoon-movies/main/freedooom/assets/backends.json`) over HTTPS only (strict redirect check, 256 KB limit, `2.5s` connect / `4s` read timeouts).
   - Valid configs (`>= 1` enabled valid HTTPS provider) are cached in prefs (`cachedBackendsJson`) and hot-swapped via `BackendResolver.setProviders(...)`.
3. **Opt-in 720p Fallback**:
   - Strict `1080p+` remains the default everywhere (`allow720p = false`).
   - Users can toggle **Profile → Allow 720p fallback** (`freedooom://pref?allow720p=1|0`, read at `/pref/allow720p`).
   - Even when enabled, `1080p+` and `4K` always outrank `720p`, `720p` never triggers `earlyCutDeadline` or cancels extended search, and `1080p+` upgrades a playing `720p` stream.
4. **Checking Live Health**:
   - Run `python3 scripts/check-servers.py` (or `--all` to include disabled entries).
   - Real-device telemetry: `scripts/logs.sh servers` and `scripts/logs.sh problems` (requires `~/.config/lagoon/logs-key`).

## Adding New Servers
- **Stremio HTTP addons (zero Java changes):** append an entry with `type: "stremio"`, `https://` `baseUrl`, `mediaTypes`, `idSchemes`, `priority`, `stage`, `maxQuality`, `enabled`, and optional `listingTimeoutMs` (<= 18000). Keep all three `backends.json` copies identical.
- **Custom HTTP/HLS protocols:** whitelist `type` in `StreamBackend.loadSpecs()`, instantiate in `StreamBackend.buildProviders()`, implement `StreamBackend.Provider`, sync across TV/mobile/desktop, and regenerate `freedooom-desktop/engine/V9-ENGINE.sha256`.
- **Self-hosted caching gateway:** running a single Stremio-protocol gateway on an always-on VPS/Worker with KV/Redis caching eliminates free-tier cold starts and turns ~15s cold scrapes into ~100–300ms warm hits.
