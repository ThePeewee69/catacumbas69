package com.catacumbas69.catarr.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The names of the MongoDB collections catarr keeps for an application (orch.md decision 180): each application has
 * its own, with its prefix ({@code catarr.collection-prefix}: {@code catasonarr_} for Catasonarr, so nothing moved).
 * The documents' {@code @Document} names read it as {@code #{@catarrCollections.prefix}}.
 */
@Component("catarrCollections")
public class CatarrCollections {

    private final String prefix;

    /**
     * Creates the names.
     *
     * @param prefix what every name starts with, e.g. {@code catasonarr_}
     */
    public CatarrCollections(@Value("${catarr.collection-prefix}") String prefix) {
        this.prefix = prefix;
    }

    /**
     * What every name starts with.
     *
     * @return e.g. {@code catasonarr_}
     */
    public String getPrefix() {
        return prefix;
    }

    /**
     * A collection's name.
     *
     * @param kind what it keeps, e.g. {@code config}
     * @return e.g. {@code catasonarr_config}
     */
    public String name(String kind) {
        return prefix + kind;
    }
}
