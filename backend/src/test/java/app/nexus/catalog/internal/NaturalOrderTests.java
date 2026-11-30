package app.nexus.catalog.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class NaturalOrderTests {

    @Test
    void numbersSortByValueLikeExplorer() {
        List<String> names = new ArrayList<>(List.of("Naruto 10", "naruto 2", "Naruto 1", "Naruto Movies",
                "Naruto 002 v2", "Episode 100", "Episode 20"));
        names.sort(FolderQueries.NaturalOrder.INSTANCE);
        assertThat(names).containsExactly("Episode 20", "Episode 100", "Naruto 1", "naruto 2", "Naruto 002 v2",
                "Naruto 10", "Naruto Movies");
    }

    @Test
    void pathsAreNormalised() {
        assertThat(FolderQueries.normalize("\\Naruto\\Movies/")).isEqualTo("Naruto/Movies");
        assertThat(FolderQueries.normalize(null)).isEmpty();
    }
}
