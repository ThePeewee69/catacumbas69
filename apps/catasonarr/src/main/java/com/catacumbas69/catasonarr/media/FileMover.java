package com.catacumbas69.catasonarr.media;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.LongConsumer;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Moves files: a rename on the same volume, otherwise a copy in chunks that says how far it got (orch.md decision
 * 196).
 *
 * <p>The NAS's {@code /downloads} and {@code /data} are two NFS volumes, so a move between them is a copy of the
 * whole file. {@link Files#move} does it in one native call that can take a minute, and on a virtual thread such a
 * call keeps the carrier thread: with one CPU, Catasonarr stopped answering and Kubernetes restarted it. So the copy
 * runs here, in chunks, on a platform thread of its own; the caller only waits for it.
 */
@Component
public class FileMover implements DisposableBean {

    /** How much is copied at a time: progress is told after each chunk. */
    static final long CHUNK = 8L * 1024 * 1024;

    private final ExecutorService copier = Executors.newSingleThreadExecutor(
            Thread.ofPlatform().name("catasonarr-copy").daemon(true).factory());

    /**
     * Puts a file at a new place, keeping the original until {@link Staged#finish()}: renamed when both are on the
     * same volume (the original is then the new one), copied in chunks otherwise.
     *
     * @param from the file
     * @param to where it goes; replaced if there
     * @param copied told the bytes as they are copied (all at once for a rename); may be {@code null}
     * @return what was done, to finish or undo
     * @throws IOException if it could not be put there; then nothing is left at {@code to}
     */
    public Staged stage(Path from, Path to, LongConsumer copied) throws IOException {
        LongConsumer told = copied == null ? n -> { } : copied;
        long size = Files.size(from);
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
            told.accept(size);
            return new Staged(from, to, true);
        } catch (AtomicMoveNotSupportedException e) {
            copy(from, to, told);
            return new Staged(from, to, false);
        }
    }

    /**
     * Moves a file, as {@link Files#move} would, without a long native call on the caller's thread.
     *
     * @param from the file
     * @param to where it goes; must not exist
     * @throws IOException if it could not be moved
     */
    public void move(Path from, Path to) throws IOException {
        stage(from, to, null).finish();
    }

    /**
     * Copies a file in chunks on the copying thread and waits for it.
     *
     * @param from the file
     * @param to the copy; replaced if there, removed if the copy fails
     * @param copied told the bytes as they are copied
     * @throws IOException if the copy failed
     */
    void copy(Path from, Path to, LongConsumer copied) throws IOException {
        Future<?> copying = copier.submit(() -> {
            copyHere(from, to, copied);
            return null;
        });
        try {
            copying.get();
        } catch (InterruptedException e) {
            copying.cancel(true);
            Thread.currentThread().interrupt();
            throw new InterruptedIOException("Interrupted copying " + from);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) {
                throw io;
            }
            throw new IOException("Unable to copy " + from + ": " + e.getCause().getMessage(), e.getCause());
        }
    }

    /** The copy itself, on the copying thread. */
    static void copyHere(Path from, Path to, LongConsumer copied) throws IOException {
        try (FileChannel in = FileChannel.open(from, StandardOpenOption.READ);
             FileChannel out = FileChannel.open(to, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                     StandardOpenOption.WRITE)) {
            long size = in.size();
            long done = 0;
            while (done < size) {
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedIOException("Interrupted copying " + from);
                }
                long n = in.transferTo(done, Math.min(CHUNK, size - done), out);
                if (n <= 0) {
                    throw new IOException("The copy of " + from + " stopped at " + done + " of " + size + " bytes");
                }
                done += n;
                copied.accept(n);
            }
        } catch (IOException | RuntimeException e) {
            Files.deleteIfExists(to);
            throw e;
        }
        Files.setLastModifiedTime(to, Files.getLastModifiedTime(from));
    }

    /** Stops the copying thread; a copy under way is interrupted. */
    @Override
    public void destroy() {
        copier.shutdownNow();
    }

    /**
     * A file put at its new place, the original kept until {@link #finish()}.
     *
     * @param from the original
     * @param to the new place
     * @param renamed whether it was renamed (the original is gone) rather than copied
     */
    public record Staged(Path from, Path to, boolean renamed) {

        /**
         * Deletes the original of a copy: the move is done.
         *
         * @throws IOException if it could not be deleted
         */
        public void finish() throws IOException {
            if (!renamed) {
                Files.deleteIfExists(from);
            }
        }

        /** Puts things back: a rename is undone, a copy deleted. Never throws. */
        public void undo() {
            try {
                if (renamed) {
                    Files.move(to, from, StandardCopyOption.ATOMIC_MOVE);
                } else {
                    Files.deleteIfExists(to);
                }
            } catch (IOException e) {
                // Left as it is: the log of the failure that led here says which file
            }
        }
    }
}
