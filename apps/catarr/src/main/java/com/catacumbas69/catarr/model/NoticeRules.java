package com.catacumbas69.catarr.model;

import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * Which changes the page tells in a notice at the bottom right (orch.md decision 198): one document,
 * {@code notices}, in {@code catasonarr_notices}, so the choice holds in any browser.
 *
 * @param id always {@link #ID}
 * @param hidden the kinds not told, each {@code <entity>.<action>@<who>}, who being {@code user}, {@code apiKey}
 *               or {@code app}; e.g. {@code command.received@apiKey}
 * @param kinds the kinds of change seen, {@code <entity>.<action>}, for Settings to list
 */
@Document("#{@catarrCollections.prefix}notices")
public record NoticeRules(@Id String id, List<String> hidden, List<String> kinds) {

    /** The document's id. */
    public static final String ID = "notices";
}
