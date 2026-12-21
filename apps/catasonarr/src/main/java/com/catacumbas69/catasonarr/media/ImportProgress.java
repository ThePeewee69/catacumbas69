package com.catacumbas69.catasonarr.media;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/**
 * How far each download's import has got, for the queue's bar (orch.md decision 196): the file being imported and
 * the bytes moved of all its files.
 */
@Component
public class ImportProgress {

    private final Map<String, State> running = new ConcurrentHashMap<>();

    /**
     * How far an import has got.
     *
     * @param file the file being imported, from 1
     * @param files how many files are imported
     * @param name the file's name
     * @param done bytes moved so far
     * @param total bytes of all the files
     */
    public record Snapshot(int file, int files, String name, long done, long total) {

        /**
         * The share moved, 0 to 100.
         *
         * @return the percentage
         */
        public int percent() {
            return total <= 0 ? 0 : (int) Math.min(100, done * 100 / total);
        }
    }

    private static final class State {
        private final int files;
        private final long total;
        private final AtomicLong done = new AtomicLong();
        private volatile int file;
        private volatile String name = "";

        private State(int files, long total) {
            this.files = files;
            this.total = total;
        }
    }

    /**
     * An import begins.
     *
     * @param downloadId the download's hash
     * @param files how many files it imports
     * @param total their bytes
     */
    public void start(String downloadId, int files, long total) {
        running.put(downloadId, new State(files, total));
    }

    /**
     * The import goes on to a file.
     *
     * @param downloadId the download's hash
     * @param file which, from 1
     * @param name its name
     */
    public void file(String downloadId, int file, String name) {
        State s = running.get(downloadId);
        if (s != null) {
            s.file = file;
            s.name = name;
        }
    }

    /**
     * Bytes moved.
     *
     * @param downloadId the download's hash
     * @param bytes how many more
     */
    public void moved(String downloadId, long bytes) {
        State s = running.get(downloadId);
        if (s != null) {
            s.done.addAndGet(bytes);
        }
    }

    /**
     * The import ended.
     *
     * @param downloadId the download's hash
     */
    public void finish(String downloadId) {
        running.remove(downloadId);
    }

    /**
     * How far a download's import has got.
     *
     * @param downloadId the download's hash
     * @return the progress, or nothing when it is not being imported
     */
    public Optional<Snapshot> of(String downloadId) {
        State s = downloadId == null ? null : running.get(downloadId);
        return s == null ? Optional.empty()
                : Optional.of(new Snapshot(s.file, s.files, s.name, s.done.get(), s.total));
    }
}
