package com.freedooom.tv;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Local provider health circuit breaker, dead-URL demotion, mislabeled-audio tracking,
 * and remembered winning provider cache. Pure Java so unit tests exercise all state transitions directly.
 */
final class ProviderHealth {
    static final int FAILURE_THRESHOLD = 5;
    static final long PROVIDER_COOLDOWN_MS = 2 * 60 * 1000L;
    static final long DEAD_URL_COOLDOWN_MS = 10 * 60 * 1000L;
    static final long MISLABEL_COOLDOWN_MS = 24 * 60 * 60 * 1000L;
    static final int MAX_REMEMBERED = 200;

    interface Clock {
        long nowMs();
    }

    private static final class ProviderState {
        int consecutiveFailures;
        long cooldownUntilMs;
        int totalSuccesses;
        long lastLatencyMs;
    }

    static final class RememberedEntry {
        final String providerId;
        final long updatedAtMs;

        RememberedEntry(String providerId, long updatedAtMs) {
            this.providerId = providerId;
            this.updatedAtMs = updatedAtMs;
        }
    }

    private final Clock clock;
    private final Map<String, ProviderState> providers = new ConcurrentHashMap<>();
    private final Map<String, Long> deadUrls = new ConcurrentHashMap<>();
    private final Map<String, Long> mislabeledUrls = new ConcurrentHashMap<>();
    private final Map<String, RememberedEntry> remembered = new LinkedHashMap<>(64, 0.75f, true);
    private final Map<String, String> manualAudioOverrides = new ConcurrentHashMap<>();

    ProviderHealth() {
        this(System::currentTimeMillis);
    }

    ProviderHealth(Clock clock) {
        this.clock = clock;
    }

    /** Transport/HTTP/timeout failure increments failure streak and trips circuit after threshold. */
    void recordFailure(String providerId) {
        if (providerId == null || providerId.isEmpty()) return;
        ProviderState st = providers.computeIfAbsent(providerId, k -> new ProviderState());
        synchronized (st) {
            st.consecutiveFailures++;
            if (st.consecutiveFailures >= FAILURE_THRESHOLD) {
                st.cooldownUntilMs = clock.nowMs() + PROVIDER_COOLDOWN_MS;
            }
        }
    }

    /** Valid empty response clears failure streak without tripping circuit breaker (OpenStream rule). */
    void recordEmpty(String providerId, long latencyMs) {
        if (providerId == null || providerId.isEmpty()) return;
        ProviderState st = providers.computeIfAbsent(providerId, k -> new ProviderState());
        synchronized (st) {
            st.consecutiveFailures = 0;
            st.cooldownUntilMs = 0L;
            st.lastLatencyMs = latencyMs;
        }
    }

    /** Confirmed stream response clears failure streak and records latency. */
    void recordSuccess(String providerId, long latencyMs) {
        if (providerId == null || providerId.isEmpty()) return;
        ProviderState st = providers.computeIfAbsent(providerId, k -> new ProviderState());
        synchronized (st) {
            st.consecutiveFailures = 0;
            st.cooldownUntilMs = 0L;
            st.totalSuccesses++;
            st.lastLatencyMs = latencyMs;
        }
    }

    boolean isInCooldown(String providerId) {
        if (providerId == null || providerId.isEmpty()) return false;
        ProviderState st = providers.get(providerId);
        if (st == null) return false;
        synchronized (st) {
            if (st.cooldownUntilMs == 0L) return false;
            if (clock.nowMs() >= st.cooldownUntilMs) {
                st.cooldownUntilMs = 0L;
                st.consecutiveFailures = 0;
                return false;
            }
            return true;
        }
    }

    int consecutiveFailures(String providerId) {
        ProviderState st = providers.get(providerId);
        if (st == null) return 0;
        synchronized (st) { return st.consecutiveFailures; }
    }

    void markUrlDead(String url) {
        if (url == null || url.isEmpty()) return;
        deadUrls.put(url, clock.nowMs() + DEAD_URL_COOLDOWN_MS);
    }

    boolean isUrlDead(String url) {
        if (url == null || url.isEmpty()) return false;
        Long until = deadUrls.get(url);
        if (until == null) return false;
        if (clock.nowMs() >= until) {
            deadUrls.remove(url);
            return false;
        }
        return true;
    }

    /** Flags a stream URL whose spoken audio did not match its advertised label. */
    void flagMislabeledAudio(String titleId, String url) {
        if (url == null || url.isEmpty()) return;
        String key = (titleId != null ? titleId : "") + "|" + url;
        mislabeledUrls.put(key, clock.nowMs() + MISLABEL_COOLDOWN_MS);
    }

    boolean isMislabeledAudio(String titleId, String url) {
        if (url == null || url.isEmpty()) return false;
        String key = (titleId != null ? titleId : "") + "|" + url;
        Long until = mislabeledUrls.get(key);
        if (until == null) return false;
        if (clock.nowMs() >= until) {
            mislabeledUrls.remove(key);
            return false;
        }
        return true;
    }

    /** Remember a winning provider ONLY after confirmed healthy playback (first frame + advancing video). */
    void rememberWinner(String rememberedKey, String providerId) {
        if (rememberedKey == null || rememberedKey.isEmpty() || providerId == null || providerId.isEmpty()) return;
        synchronized (remembered) {
            remembered.put(rememberedKey, new RememberedEntry(providerId, clock.nowMs()));
            while (remembered.size() > MAX_REMEMBERED) {
                Iterator<String> it = remembered.keySet().iterator();
                if (it.hasNext()) { it.next(); it.remove(); }
            }
        }
    }

    String rememberedProvider(String rememberedKey) {
        if (rememberedKey == null || rememberedKey.isEmpty()) return null;
        synchronized (remembered) {
            RememberedEntry entry = remembered.get(rememberedKey);
            return entry != null ? entry.providerId : null;
        }
    }

    void forgetWinner(String rememberedKey) {
        if (rememberedKey == null || rememberedKey.isEmpty()) return;
        synchronized (remembered) {
            remembered.remove(rememberedKey);
        }
    }

    /** Manual audio track choice made by the viewer in NativePlayer, persisted per canonical title. */
    void setManualAudioOverride(String titleId, String languageLabel) {
        if (titleId == null || titleId.isEmpty()) return;
        if (languageLabel == null || languageLabel.isEmpty()) manualAudioOverrides.remove(titleId);
        else manualAudioOverrides.put(titleId, languageLabel);
    }

    String manualAudioOverride(String titleId) {
        if (titleId == null || titleId.isEmpty()) return null;
        return manualAudioOverrides.get(titleId);
    }

    /** Export remembered winners as a simple line-based snapshot (`key\tproviderId\ttimestamp`) for SharedPreferences. */
    String serializeRemembered() {
        StringBuilder sb = new StringBuilder();
        synchronized (remembered) {
            for (Map.Entry<String, RememberedEntry> e : remembered.entrySet()) {
                sb.append(e.getKey()).append('\t')
                    .append(e.getValue().providerId).append('\t')
                    .append(e.getValue().updatedAtMs).append('\n');
            }
        }
        return sb.toString();
    }

    void loadRemembered(String serialized) {
        if (serialized == null || serialized.isEmpty()) return;
        synchronized (remembered) {
            for (String line : serialized.split("\n")) {
                String[] parts = line.split("\t");
                if (parts.length >= 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
                    long ts = parts.length >= 3 ? parseLong(parts[2], 0L) : 0L;
                    remembered.put(parts[0], new RememberedEntry(parts[1], ts));
                }
            }
        }
    }

    String serializeManualAudio() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : manualAudioOverrides.entrySet()) {
            sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        return sb.toString();
    }

    void loadManualAudio(String serialized) {
        if (serialized == null || serialized.isEmpty()) return;
        for (String line : serialized.split("\n")) {
            String[] parts = line.split("\t", 2);
            if (parts.length == 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
                manualAudioOverrides.put(parts[0], parts[1]);
            }
        }
    }

    private static long parseLong(String s, long def) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { return def; }
    }
}
