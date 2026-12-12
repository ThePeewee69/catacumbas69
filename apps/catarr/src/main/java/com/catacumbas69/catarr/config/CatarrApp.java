package com.catacumbas69.catarr.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Which application catarr runs in (orch.md decision 180): its id, for events, threads and Secrets' names, and the
 * name it shows, in messages, User-Agents, Plex's sign-in and the API's page.
 */
@Component
public class CatarrApp {

    private final String id;
    private final String name;

    /**
     * Creates the application's names.
     *
     * @param id its id, {@code catacommons.app}, e.g. {@code catasonarr}
     * @param name the name it shows, {@code catarr.app-name}, e.g. {@code Catasonarr}
     */
    public CatarrApp(@Value("${catacommons.app}") String id, @Value("${catarr.app-name}") String name) {
        this.id = id;
        this.name = name;
    }

    /**
     * Its id: the actor of what it does by itself, its threads' and its Secrets' names.
     *
     * @return e.g. {@code catasonarr}
     */
    public String id() {
        return id;
    }

    /**
     * The name it shows.
     *
     * @return e.g. {@code Catasonarr}
     */
    public String name() {
        return name;
    }
}
