package com.freedooom.tv;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

/** Optional network check. Run after tests/run.sh with ffmpeg on PATH. */
public final class LiveSources {
    public static void main(String[] args) throws Exception {
        var providers = StreamBackend.buildProviders(StreamBackend.loadSpecs(
            Files.readString(Path.of(args.length == 0 ? "assets/backends.json" : args[0]))));
        var resolver = new BackendResolver(providers, new ProviderHealth());
        int failures = 0;
        for (var movie : List.of(
                new MediaIdentity("movie","tt0133093","603","The Matrix","1999","",0,0,"English","English"),
                new MediaIdentity("movie","tt8178634","579974","RRR","2022","",0,0,"Telugu","Telugu"),
                new MediaIdentity("movie","tt0816692","157336","Interstellar","2014","",0,0,"English","Hindi"),
                new MediaIdentity("movie","tt20850406","894803","Sita Ramam","2022","",0,0,"Telugu","Telugu"),
                new MediaIdentity("movie","tt6751668","496243","Parasite","2019","",0,0,"Korean","Korean"))) {
            var result = new CompletableFuture<BackendResolver.Outcome>();
            resolver.start(movie, new BackendResolver.Listener() {
                public void onProgress(BackendResolver.Progress progress) {}
                public void onComplete(BackendResolver.Outcome outcome) { result.complete(outcome); }
            });
            var ranked = result.get(25, TimeUnit.SECONDS);
            System.out.println(movie.title + " requested " + movie.requestedLanguage + " " + ranked.availableLanguages
                + " streams=" + ranked.streams.size() + " elapsed=" + ranked.elapsedMs);
            boolean played = false;
            for (var stream : ranked.streams.subList(0, Math.min(3, ranked.streams.size()))) {
                played = decode(stream);
                System.out.println(stream.displayBadge(movie.requestedLanguage) + " decoded=" + played);
                if (played) break;
            }
            if (!played) failures++;
        }
        if (failures > 0) throw new AssertionError("No decoded frame for " + failures + " titles");
    }

    static boolean decode(StreamSniffer.StreamInfo stream) throws Exception {
        StringBuilder headers = new StringBuilder();
        stream.headers.forEach((k,v) -> headers.append(k).append(": ").append(v).append("\r\n"));
        Process p = new ProcessBuilder("ffmpeg", "-nostdin", "-protocol_whitelist", "https,http,tls,tcp,crypto",
            "-headers", headers.toString(), "-i", stream.url, "-map", "0:v:0", "-frames:v", "1",
            "-f", "framehash", "-").redirectError(ProcessBuilder.Redirect.DISCARD).start();
        if (!p.waitFor(20, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            return false;
        }
        return p.exitValue() == 0 && new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream())).lines().anyMatch(line -> line.startsWith("0,"));
    }
}
