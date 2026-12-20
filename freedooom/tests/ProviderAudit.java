package com.freedooom.tv;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/** Opt-in network diagnostic. Pass a TSV of IMDb ID, TMDB ID, title, year, minutes, original language. */
public final class ProviderAudit {
    public static void main(String[] args) throws Exception {
        var specs = StreamBackend.loadSpecs(Files.readString(Path.of("assets/backends.json")));
        var providers = StreamBackend.buildProviders(specs);
        var listings = Executors.newFixedThreadPool(providers.size());
        var checks = Executors.newFixedThreadPool(12);
        try {
            for (String row : Files.readAllLines(Path.of(args[0]))) {
                String[] m = row.split("\t");
                var id = new MediaIdentity("movie", m[0], m[1], m[2], m[3], "", 0, 0, m[5],
                    args.length > 1 ? args[1] : "Telugu", Integer.parseInt(m[4]));
                List<Callable<String>> queries = new ArrayList<>();
                List<String> names = new ArrayList<>();
                for (var provider : providers) {
                    if (!provider.spec().supports(id)) continue;
                    names.add(provider.spec().id);
                    queries.add(() -> {
                        var result = provider.resolve(id, new ProviderHealth(), checks);
                        int language = 0, hd = 0, uhd = 0;
                        for (var s : result.streams) {
                            if (s.audioEvidence(id.requestedLanguage, id.originalLanguage)
                                    != StreamSniffer.AudioEvidence.CONFIRMED) continue;
                            language++;
                            if (!s.seekable || s.hls || s.dash || !s.containerVerifiedDims) continue;
                            if (s.effectiveHeight() >= 1000) hd++;
                            if (s.isVerified4K()) uhd++;
                        }
                        String status = result.streams.isEmpty() && result.status == StreamBackend.FetchResult.Status.OK
                            ? "EMPTY" : result.status.name();
                        return status + "," + result.elapsedMs + "," + result.streams.size()
                            + "," + language + "," + hd + "," + uhd;
                    });
                }
                var results = listings.invokeAll(queries, 21, TimeUnit.SECONDS);
                for (int j = 0; j < names.size(); j++) {
                    String counts;
                    try { counts = results.get(j).get(); }
                    catch (CancellationException e) { counts = "DEADLINE,21000,0,0,0,0"; }
                    catch (ExecutionException e) { counts = "ERROR,,0,0,0,0"; }
                    System.out.println(id.imdbId + "," + names.get(j) + "," + counts);
                }
            }
        } finally {
            listings.shutdownNow();
            checks.shutdownNow();
        }
    }
}
