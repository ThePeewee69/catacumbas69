package com.catacumbas69.catarr.imdb;

import java.util.Set;

/**
 * The titles an app wants in full from IMDb's files (orch.md decision 200): their episodes, ratings and names in
 * other countries. Catasonarr's are its series' IMDb ids. Every series is kept in short, for searching.
 */
public interface ImdbWanted {

    /**
     * The IMDb ids wanted.
     *
     * @return e.g. {@code tt0944947}
     */
    Set<String> imdbIds();
}
