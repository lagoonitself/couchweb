package com.freedooom.tv;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Opt-in live sample runner. See tests/strict_playback.py for the entry point. */
public final class StrictPlayback {
    private static final Set<String> TV_CODECS = Set.of("audio/ac3", "audio/eac3", "audio/eac3-joc",
        "audio/ac4", "audio/mp4a-latm", "audio/mpeg", "audio/opus", "audio/flac", "audio/vorbis", "audio/raw");

    private static BackendResolver.Outcome search(BackendResolver resolver, MediaIdentity movie,
                                                   BackendResolver.Outcome previous) throws Exception {
        var result = new CompletableFuture<BackendResolver.Outcome>();
        var listener = new BackendResolver.Listener() {
            public void onProgress(BackendResolver.Progress progress) {}
            public void onComplete(BackendResolver.Outcome outcome) { result.complete(outcome); }
        };
        if (previous == null) resolver.start(movie, listener);
        else resolver.refresh(movie, previous.streams, previous.subtitles, listener);
        return result.get(25, TimeUnit.SECONDS);
    }

    // Pass signed URLs and headers over stdin. Keep them out of reports and process arguments.
    private static boolean sample(String python, StreamSniffer.StreamInfo stream, int minutes) throws Exception {
        var process = new ProcessBuilder(python, "tests/strict_playback.py", "--sample", Integer.toString(minutes))
            .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(ProcessBuilder.Redirect.INHERIT).start();
        try {
            try (var input = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)) {
                input.write(stream.url + "\n");
                for (var h : stream.headers.entrySet()) input.write(h.getKey() + ": " + h.getValue() + "\r\n");
            }
            if (!process.waitFor(63, TimeUnit.SECONDS)) {
                System.out.println("Decoder timed out");
                return false;
            }
            return process.exitValue() == 0;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    public static void main(String[] args) throws Exception {
        StreamSniffer.setAudioDecoderSupport(mime -> TV_CODECS.contains(mime.split(";")[0]));
        var specs = StreamBackend.loadSpecs(Files.readString(Path.of("assets/backends.json")));
        var resolver = new BackendResolver(StreamBackend.buildProviders(specs), new ProviderHealth(), null,
            BackendResolver.WIDEN_DELAY_MS, BackendResolver.FAST_SETTLE_MS,
            BackendResolver.UPGRADE_4K_WAIT_MS, BackendResolver.HARD_DEADLINE_MS);
        var input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        int movies = 0, passed = 0;
        for (String line; (line = input.readLine()) != null;) {
            var t = line.split("\t");
            var id = new MediaIdentity("movie", t[0], t[1], t[2], t[3], "", 0, 0, t[5], "Telugu",
                Integer.parseInt(t[4]));
            movies++;
            var result = search(resolver, id, null);
            if (result.needsExtendedSearch()) result = search(resolver, id, result);
            List<StreamSniffer.StreamInfo> queue = result.playbackQueue();
            System.out.println(id.title + " · " + result.streams.size() + " sources · " + queue.size() + " eligible");
            for (int i = 0; i < Math.min(4, queue.size()); i++) {
                var stream = queue.get(i);
                System.out.println("  " + (i + 1) + " · " + stream.providerId + " · " + stream.qualityLabel());
                if (sample(args[0], stream, id.runtimeMinutes)) {
                    passed++;
                    break;
                }
            }
        }
        System.out.println(passed + " of " + movies + " passed");
        if (movies == 0 || passed != movies) System.exit(1);
    }
}
