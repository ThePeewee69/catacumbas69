package com.catacumbas69.catarr.tautulli;

/**
 * Tautulli did not answer well.
 */
public class TautulliException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final boolean refused;

    /**
     * Creates the exception.
     *
     * @param message why, as the user reads it; never with the key
     * @param refused whether Tautulli refuses the key
     */
    public TautulliException(String message, boolean refused) {
        super(message);
        this.refused = refused;
    }

    /**
     * Whether Tautulli refuses the key.
     *
     * @return {@code true} when it answered, but not to this key
     */
    public boolean refused() {
        return refused;
    }
}
