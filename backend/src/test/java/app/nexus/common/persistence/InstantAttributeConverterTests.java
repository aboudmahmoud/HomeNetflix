package app.nexus.common.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class InstantAttributeConverterTests {

    private final InstantAttributeConverter converter = new InstantAttributeConverter();

    @Test
    void formatsFixedWidthUtcWithMillis() {
        assertThat(converter.convertToDatabaseColumn(Instant.parse("2026-11-29T10:15:00Z")))
                .isEqualTo("2026-11-29T10:15:00.000Z");
        assertThat(converter.convertToDatabaseColumn(Instant.parse("2026-11-29T10:15:00.123456789Z")))
                .isEqualTo("2026-11-29T10:15:00.123Z");
    }

    @Test
    void lexicographicOrderMatchesChronologicalOrder() {
        String earlier = converter.convertToDatabaseColumn(Instant.parse("2026-11-29T10:15:00Z"));
        String later = converter.convertToDatabaseColumn(Instant.parse("2026-11-29T10:15:00.500Z"));
        assertThat(earlier).isLessThan(later);
    }

    @Test
    void roundTrips() {
        Instant instant = Instant.parse("2026-11-29T10:15:00.123Z");
        assertThat(converter.convertToEntityAttribute(converter.convertToDatabaseColumn(instant))).isEqualTo(instant);
        assertThat(converter.convertToDatabaseColumn(null)).isNull();
        assertThat(converter.convertToEntityAttribute(null)).isNull();
    }
}
