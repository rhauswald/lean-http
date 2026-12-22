package io.github.rhauswald.leanhttp.example;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** A feature that takes documents of any size as streams; this one only keeps their sizes. */
public final class Documents {
    private final Map<String, Long> sizes = new ConcurrentHashMap<>();

    public long store(String name, InputStream content) throws IOException {
        long size = content.transferTo(OutputStream.nullOutputStream());
        sizes.put(name, size);
        return size;
    }

    public long sizeOf(String name) {
        return sizes.getOrDefault(name, 0L);
    }
}
