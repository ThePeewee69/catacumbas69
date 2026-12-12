package com.catacumbas69.catasonarr.service;

/**
 * The actor of what Catasonarr does by itself (the 12-hourly refresh, the RSS sync): its id, as catarr says it
 * ({@code CatarrApp.id()}, orch.md decision 180), for the code that needs it as a constant.
 */
public final class CatasonarrActor {

    /** Catasonarr's id. */
    public static final String SELF = "catasonarr";

    private CatasonarrActor() {
    }
}
