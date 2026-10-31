package com.taskflow.customfield.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.customfield.domain.CustomFieldOption;
import com.taskflow.customfield.domain.CustomFieldType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * 활동 이력 스냅샷 형식(계약 {@code TaskActivity} 의 {@code UPDATED + CUSTOM_FIELD} 행 — {@code {fieldKey,name,fieldType,value,display}},
 * ADR-004 §6) — {@code value} 는 {@code CustomFieldValue.value} 형식 그대로 JSON 이 된다. NUMBER 는 어느 매퍼로 써도 지수 표기가 없다
 * (모듈·애너테이션 없이 — 활동 이력 저장소가 앱 매퍼로 직렬화한다).
 */
class CustomFieldSnapshotsTest {

    private static final JsonMapper PLAIN_MAPPER = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-10-31T00:00:00Z");
    private static final UUID FIELD = UUID.fromString("0192f1a0-0000-7000-8000-000000000001");

    @Test
    void numbersAreWrittenWithoutExponentNotation() {
        for (String number : List.of("-0.000000001", "0.0000001", "123456789012345", "1000", "0", "12345.123456789")) {
            Map<String, Object> snapshot = CustomFieldSnapshots.of("points", "포인트", CustomFieldType.NUMBER,
                    new BigDecimal(number), CustomFieldSnapshots.Options.NONE, Map.of());
            assertThat(PLAIN_MAPPER.writeValueAsString(snapshot)).as(number).isEqualTo(
                    "{\"fieldKey\":\"points\",\"name\":\"포인트\",\"fieldType\":\"NUMBER\",\"value\":" + number
                            + ",\"display\":null}");
        }
        assertThat(PLAIN_MAPPER.writeValueAsString(CustomFieldSnapshots.of("points", "포인트", CustomFieldType.NUMBER,
                new BigDecimal("1E+3"), CustomFieldSnapshots.Options.NONE, Map.of()))).contains("\"value\":1000,");
    }

    @Test
    void eachTypeUsesTheContractValueShapeAndDisplay() {
        UUID first = UUID.fromString("0192f1a0-0000-7000-8000-0000000000a1");
        UUID second = UUID.fromString("0192f1a0-0000-7000-8000-0000000000a2");
        UUID archived = UUID.fromString("0192f1a0-0000-7000-8000-0000000000a0");
        CustomFieldSnapshots.Options options = CustomFieldSnapshots.Options.of(List.of(
                option(first, "가", 0, null), option(second, "나", 1, null), option(archived, "옛", 0, NOW)));
        UUID user = UUID.fromString("0192f1a0-0000-7000-8000-0000000000b1");

        assertThat(CustomFieldSnapshots.of("note", "메모", CustomFieldType.TEXT, "글", options, Map.of()))
                .containsEntry("value", "글").containsEntry("display", null);
        assertThat(CustomFieldSnapshots.of("due", "마감", CustomFieldType.DATE, LocalDate.of(2026, 10, 25), options,
                Map.of())).containsEntry("value", "2026-10-25");
        assertThat(CustomFieldSnapshots.of("at", "시각", CustomFieldType.DATETIME,
                Instant.parse("2026-10-25T15:30:00.123456Z"), options, Map.of()))
                .containsEntry("value", "2026-10-25T15:30:00.123456Z");
        assertThat(CustomFieldSnapshots.of("flag", "플래그", CustomFieldType.BOOLEAN, false, options, Map.of()))
                .containsEntry("value", false);
        assertThat(CustomFieldSnapshots.of("stage", "단계", CustomFieldType.SINGLE_SELECT, archived, options, Map.of()))
                .as("보관된 옵션도 라벨로 보인다").containsEntry("value", archived.toString()).containsEntry("display", "옛");
        assertThat(CustomFieldSnapshots.of("tags", "태그", CustomFieldType.MULTI_SELECT, List.of(archived, second, first),
                options, Map.of())).as("옵션 순서(활성 먼저 → position → id)")
                .containsEntry("value", List.of(first.toString(), second.toString(), archived.toString()))
                .containsEntry("display", "가, 나, 옛");
        assertThat(CustomFieldSnapshots.of("reviewer", "검토자", CustomFieldType.USER, user, options,
                Map.of(user, "길동"))).containsEntry("value", user.toString()).containsEntry("display", "길동")
                .containsEntry("fieldType", "USER").containsEntry("fieldKey", "reviewer").containsEntry("name", "검토자");
        assertThat(CustomFieldSnapshots.of("reviewer", "검토자", CustomFieldType.USER, null, options, Map.of()))
                .as("값 없음 = 스냅샷 null").isNull();
    }

    private static CustomFieldOption option(UUID id, String label, int position, Instant archivedAt) {
        return new CustomFieldOption(id, FIELD, label, null, position, archivedAt, 0, NOW, NOW);
    }
}
