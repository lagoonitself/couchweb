package com.freedooom.tv;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Optional network smoke test; absence or a generic title is not a match. */
public final class Providers {
    public static void main(String[] args) throws Exception {
        if (args.length == 3 && "--links".equals(args[0])) {
            for (String name : MovieSources.directory())
                System.out.println(name + "\t" + MovieSources.watchUrl(name, args[1], args[2]));
            return;
        }
        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<?>> futures = new ArrayList<>();
        try {
            for (String name : MovieSources.rank("")) {
                futures.add(pool.submit(() -> {
                    try {
                        String url = MovieSources.match(name, args[0], args[1]);
                        if (!url.isEmpty() && !MovieSources.allowed(url)) throw new AssertionError(url);
                        System.out.println(name + ": " + (url.isEmpty() ? "no match" : url));
                    } catch (IOException unavailable) {
                        System.out.println(name + ": " + unavailable.getMessage());
                    }
                }));
            }
            Throwable failure = null;
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (ExecutionException ee) {
                    if (failure == null) failure = ee.getCause();
                }
            }
            if (failure instanceof Error) throw (Error) failure;
            if (failure instanceof Exception) throw (Exception) failure;
            if (failure != null) throw new RuntimeException(failure);
        } finally {
            pool.shutdownNow();
        }
    }
}
