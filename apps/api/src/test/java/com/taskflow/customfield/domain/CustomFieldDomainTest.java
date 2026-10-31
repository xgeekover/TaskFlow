package com.taskflow.customfield.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 사용자 정의 필드 도메인 규칙 — 위치(활성 형제 사이의 목표 위치 — README §5), 같은 값 판정(D-055), NUMBER 표현(D-021b), 유형별 설정
 * 키(D-048 A-16 — 생성 400 / 수정 422 의 판정 재료), 상한 값(D-021a·D-048 A-23).
 */
class CustomFieldDomainTest {

    private static final UUID A = UUID.fromString("0192f1a0-0000-7000-8000-00000000000a");
    private static final UUID B = UUID.fromString("0192f1a0-0000-7000-8000-00000000000b");
    private static final UUID C = UUID.fromString("0192f1a0-0000-7000-8000-00000000000c");
    private static final UUID D = UUID.fromString("0192f1a0-0000-7000-8000-00000000000d");

    @Test
    void limitsAreTheDecidedValues() {
        assertThat(CustomFieldPolicies.MAX_ACTIVE_FIELDS_PER_PROJECT).isEqualTo(50);
        assertThat(CustomFieldPolicies.MAX_ACTIVE_OPTIONS_PER_FIELD).isEqualTo(100);
        assertThat("story_points").matches(CustomFieldPolicies.FIELD_KEY_PATTERN);
        assertThat("a".repeat(50)).matches(CustomFieldPolicies.FIELD_KEY_PATTERN);
        for (String invalid : List.of("a", "a".repeat(51), "Story", "story-points", "1st", "_x", "a b")) {
            assertThat(invalid).as(invalid).doesNotMatch(CustomFieldPolicies.FIELD_KEY_PATTERN);
        }
    }

    @Test
    void placeAtMovesToTheTargetIndexAndClampsToTheEnds() {
        List<UUID> order = List.of(A, B, C);
        assertThat(CustomFieldPolicies.placeAt(order, C, 0)).containsExactly(C, A, B);
        assertThat(CustomFieldPolicies.placeAt(order, A, 1)).containsExactly(B, A, C);
        assertThat(CustomFieldPolicies.placeAt(order, A, 99)).as("넘치면 끝").containsExactly(B, C, A);
        assertThat(CustomFieldPolicies.placeAt(order, B, null)).as("생략하면 끝").containsExactly(A, C, B);
        assertThat(CustomFieldPolicies.placeAt(order, D, 1)).as("새 형제는 끼워 넣는다").containsExactly(A, D, B, C);
        assertThat(CustomFieldPolicies.placeAt(order, D, null)).containsExactly(A, B, C, D);
        assertThat(CustomFieldPolicies.placeAt(List.of(), D, 5)).containsExactly(D);
        assertThat(CustomFieldPolicies.placeAt(order, B, -3)).as("음수는 맨 앞(요청 검증이 먼저 막는다)")
                .containsExactly(B, A, C);
    }

    @Test
    void sameValueComparesNumbersNumericallyAndMultiSelectsAsSets() {
        assertThat(CustomFieldPolicies.sameValue(CustomFieldType.NUMBER, new BigDecimal("5"),
                new BigDecimal("5.000000000"))).isTrue();
        assertThat(CustomFieldPolicies.sameValue(CustomFieldType.NUMBER, new BigDecimal("5"), new BigDecimal("5.1")))
                .isFalse();
        assertThat(CustomFieldPolicies.sameValue(CustomFieldType.MULTI_SELECT, List.of(A, B), List.of(B, A))).isTrue();
        assertThat(CustomFieldPolicies.sameValue(CustomFieldType.MULTI_SELECT, List.of(A, B), List.of(A))).isFalse();
        assertThat(CustomFieldPolicies.sameValue(CustomFieldType.TEXT, "abc", "ABC")).as("TEXT 는 정확히 같아야").isFalse();
        assertThat(CustomFieldPolicies.sameValue(CustomFieldType.DATETIME, Instant.parse("2026-10-25T00:00:00Z"),
                Instant.parse("2026-10-25T00:00:00.000000Z"))).isTrue();
        assertThat(CustomFieldPolicies.sameValue(CustomFieldType.BOOLEAN, null, false)).as("false 도 값이다").isFalse();
        assertThat(CustomFieldPolicies.sameValue(CustomFieldType.USER, null, null)).isTrue();
    }

    @Test
    void numbersAreNormalizedWithoutExponents() {
        assertThat(CustomFieldPolicies.normalizeNumber(new BigDecimal("5.000000000")).toPlainString()).isEqualTo("5");
        assertThat(CustomFieldPolicies.normalizeNumber(new BigDecimal("1E+3"))).isEqualTo(new BigDecimal("1000"));
        assertThat(CustomFieldPolicies.normalizeNumber(new BigDecimal("-0.000000001000")))
                .isEqualTo(new BigDecimal("-0.000000001"));
        assertThat(CustomFieldPolicies.normalizeNumber(new BigDecimal("0.000000000"))).isEqualTo(BigDecimal.ZERO);
        assertThat(CustomFieldPolicies.normalizeNumber(null)).isNull();
    }

    @Test
    void settingsKeysBelongToOneTypeAndPatchesMergeOverTheBase() {
        assertThat(CustomFieldSettings.defaultsFor(CustomFieldType.TEXT)).isEqualTo(new CustomFieldSettings(false, null));
        assertThat(CustomFieldSettings.defaultsFor(CustomFieldType.NUMBER)).isEqualTo(new CustomFieldSettings(null, null));
        assertThat(CustomFieldSettings.defaultsFor(CustomFieldType.USER)).isEqualTo(new CustomFieldSettings(null, null));

        CustomFieldSettings.Patch multiline = new CustomFieldSettings.Patch(true, true, false, null);
        CustomFieldSettings.Patch decimals = new CustomFieldSettings.Patch(false, null, true, 2);
        CustomFieldSettings.Patch both = new CustomFieldSettings.Patch(true, false, true, null);
        assertThat(multiline.keysNotAllowedFor(CustomFieldType.TEXT)).isEmpty();
        assertThat(multiline.keysNotAllowedFor(CustomFieldType.NUMBER)).containsExactly(CustomFieldSettings.Key.MULTILINE);
        assertThat(decimals.keysNotAllowedFor(CustomFieldType.NUMBER)).isEmpty();
        assertThat(decimals.keysNotAllowedFor(CustomFieldType.DATE)).containsExactly(CustomFieldSettings.Key.DECIMAL_PLACES);
        assertThat(both.keysNotAllowedFor(CustomFieldType.BOOLEAN)).containsExactly(CustomFieldSettings.Key.MULTILINE,
                CustomFieldSettings.Key.DECIMAL_PLACES);
        assertThat(CustomFieldSettings.Patch.NONE.keysNotAllowedFor(CustomFieldType.SINGLE_SELECT)).isEmpty();

        assertThat(multiline.applyTo(CustomFieldSettings.defaultsFor(CustomFieldType.TEXT)))
                .isEqualTo(new CustomFieldSettings(true, null));
        assertThat(decimals.applyTo(new CustomFieldSettings(null, 5))).isEqualTo(new CustomFieldSettings(null, 2));
        assertThat(new CustomFieldSettings.Patch(false, null, true, null).applyTo(new CustomFieldSettings(null, 5)))
                .as("decimalPlaces null = 입력값 그대로").isEqualTo(new CustomFieldSettings(null, null));
        assertThat(CustomFieldSettings.Patch.NONE.applyTo(new CustomFieldSettings(true, null)))
                .isEqualTo(new CustomFieldSettings(true, null));
        assertThat(CustomFieldSettings.Key.DECIMAL_PLACES.jsonName()).isEqualTo("decimalPlaces");

        assertThatThrownBy(() -> new CustomFieldSettings(null, 10)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CustomFieldSettings.Patch(true, null, false, null))
                .as("multiline 은 null 일 수 없다").isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void selectableTypesAreTheTwoSelects() {
        assertThat(List.of(CustomFieldType.values())).filteredOn(CustomFieldType::selectable)
                .containsExactly(CustomFieldType.SINGLE_SELECT, CustomFieldType.MULTI_SELECT);
    }

    @Test
    void archivedFieldsAreNeverRequired() {
        Instant now = Instant.parse("2026-10-31T00:00:00Z");
        CustomFieldDefinition required = new CustomFieldDefinition(A, B, "budget", "예산", CustomFieldType.NUMBER, true,
                0, CustomFieldSettings.defaultsFor(CustomFieldType.NUMBER), null, 0, now, now);
        assertThat(required.activelyRequired()).isTrue();
        assertThat(required.withArchivedAt(now).activelyRequired()).as("보관된 필드는 필수 해제 취급(D-021)").isFalse();
        assertThat(required.withRequired(false).activelyRequired()).isFalse();
    }
}
