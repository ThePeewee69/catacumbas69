package com.catacumbas69.catarr.model;

import java.util.List;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.PersistenceCreator;
import org.springframework.data.mongodb.core.mapping.Document;

/**
 * A custom format, as Sonarr keeps it (orch.md decision 112).
 *
 * @param id Sonarr's id
 * @param name unique name
 * @param includeCustomFormatWhenRenaming whether its name goes into file names
 * @param specifications its conditions
 * @param trashId its id in the TRaSH Guides, or {@code null}; Catasonarr's own, not in Sonarr's API (decision 152)
 */
@Document("#{@catarrCollections.prefix}customformats")
public record CustomFormat(@Id int id, String name, boolean includeCustomFormatWhenRenaming,
                           List<Specification> specifications, String trashId) {

    /** The constructor MongoDB uses: old documents have no {@code trashId}, which is then {@code null}. */
    @PersistenceCreator
    public CustomFormat {
    }

    /**
     * A format with no TRaSH Guides id.
     *
     * @param id Sonarr's id
     * @param name unique name
     * @param includeCustomFormatWhenRenaming whether its name goes into file names
     * @param specifications its conditions
     */
    public CustomFormat(int id, String name, boolean includeCustomFormatWhenRenaming,
                        List<Specification> specifications) {
        this(id, name, includeCustomFormatWhenRenaming, specifications, null);
    }

    /**
     * The same format with another TRaSH Guides id.
     *
     * @param id the id, or {@code null}
     * @return the format
     */
    public CustomFormat withTrashId(String id) {
        return new CustomFormat(this.id, name, includeCustomFormatWhenRenaming, specifications,
                id == null || id.isBlank() ? null : id.strip());
    }
}
