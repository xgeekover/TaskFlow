package com.taskflow.shared.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

/** problem 본문으로 나갈 수 있는 것만 싣는다 — currentVersion 은 VERSION_CONFLICT 에만, 그리고 반드시 (D-009). */
class DomainExceptionTest {

    @Test
    void versionConflictCarriesTheCurrentVersion() {
        DomainException conflict = DomainException.versionConflict("Task was modified by another request.", 4);

        assertThat(conflict.errorCode()).isEqualTo(ErrorCode.VERSION_CONFLICT);
        assertThat(conflict.currentVersion()).hasValue(4);
        assertThat(conflict.fieldViolations()).isEmpty();
    }

    @Test
    void versionConflictWithoutCurrentVersionIsRejected() {
        assertThatThrownBy(() -> new DomainException(ErrorCode.VERSION_CONFLICT, "conflict"))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("versionConflict");
        assertThatThrownBy(() -> DomainException.versionConflict("conflict", -1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void otherCodesHaveNoCurrentVersionAndMayCarryFieldViolations() {
        DomainException required = new DomainException(ErrorCode.CUSTOM_FIELD_REQUIRED, "missing",
                List.of(new FieldViolation("customFieldValues.risk_level", FieldErrorCode.REQUIRED, null)));

        assertThat(required.currentVersion()).isEmpty();
        assertThat(required.fieldViolations()).extracting(FieldViolation::field)
                .containsExactly("customFieldValues.risk_level");
        assertThat(new DomainException(ErrorCode.RESOURCE_NOT_FOUND, "missing").fieldViolations()).isEmpty();
    }

    @Test
    void fieldViolationNeedsACode() {
        assertThatThrownBy(() -> new FieldViolation("title", null, "x")).isInstanceOf(NullPointerException.class);
    }
}
