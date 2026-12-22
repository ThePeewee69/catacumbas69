package com.catacumbas69.catasonarr.formats;

import static org.assertj.core.api.Assertions.assertThat;

import com.catacumbas69.catasonarr.parser.Parser;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BuiltInFormatsTest {

    @Test
    void everyBuiltInFormat_hasItsLine_withTheIdOfItsExpression() {
        Map<Integer, String[]> lines = BuiltInFormats.lines();

        assertThat(BuiltInFormats.all()).hasSize(Parser.builtInCount());
        assertThat(lines).hasSize(Parser.builtInCount());
        for (BuiltInFormats.Format f : BuiltInFormats.all()) {
            assertThat(lines.get(f.place())[0]).as("id of format %d", f.place()).isEqualTo(f.id());
            assertThat(f.description()).as("description of format %d", f.place()).isNotBlank();
        }
        assertThat(BuiltInFormats.all().stream().map(BuiltInFormats.Format::id).distinct()).hasSize(
                Parser.builtInCount());
    }

    @Test
    void eachExample_isReadByItsOwnFormatFirst() {
        int[] used = new int[1];
        for (BuiltInFormats.Format f : BuiltInFormats.all()) {
            if (f.example() == null) {
                continue;
            }
            assertThat(Parser.parseTitle(f.example(), Set.of(), used)).as(f.example()).isNotNull();
            assertThat(used[0]).as(f.example()).isEqualTo(f.place());
        }
    }

    @Test
    void aBuiltInFormatTurnedOff_isNotUsed() {
        int[] used = new int[1];
        assertThat(Parser.parseTitle("Series.Title.S01E05.720p.HDTV", Set.of(), used)).isNotNull();
        int first = used[0];

        Parser.parseTitle("Series.Title.S01E05.720p.HDTV", Set.of(first), used);

        assertThat(used[0]).isNotEqualTo(first);
    }
}
