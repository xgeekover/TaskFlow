package com.taskflow.customfield.application.port;

import com.taskflow.customfield.domain.CustomFieldType;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 값 테이블 8종({@code task_field_*_values}) 영속성 포트 — customfield 만 쓴다(D-046, overview §3.4 W1). 유형마다 테이블이 다르고,
 * 복합 FK 가 "Task·필드가 같은 프로젝트, 필드 유형 = 테이블 유형, 옵션은 그 필드의 것, USER 는 프로젝트 구성원"을 강제한다(D-019).
 * 값의 Java 표현은 {@link StoredValue#value()} 와 같다.
 */
public interface CustomFieldValueRepository {

    /**
     * Task 들의 값(조회 문장 수는 Task 수와 무관 — N+1 금지, ADR-004 §3.5). Task → 필드 {@code position} → 필드 {@code id} 순,
     * MULTI_SELECT 의 옵션은 활성 옵션 먼저 → {@code position} → {@code id}.
     *
     * @param activeFieldsOnly true 면 보관되지 않은 필드의 값만(보관된 필드의 값은 보존되지만 응답에 나오지 않는다 — D-021)
     */
    List<StoredValue> findValues(Collection<UUID> taskIds, boolean activeFieldsOnly);

    /** 새 값(이 Task 에 그 필드 값이 없을 때). MULTI_SELECT 는 옵션마다 한 행. */
    void insert(UUID projectId, UUID taskId, UUID fieldId, CustomFieldType type, Object value);

    /** 있는 값을 바꾼다 — 단일 값은 UPDATE, MULTI_SELECT 는 빠진 옵션 행 삭제 + 더해진 옵션 행 추가. */
    void replace(UUID projectId, UUID taskId, UUID fieldId, CustomFieldType type, Object oldValue, Object newValue);

    /** 값 삭제(행이 없으면 아무 일 없음). */
    void delete(UUID taskId, UUID fieldId, CustomFieldType type);

    /** 그 사람을 가리키는 USER 값 — 그 프로젝트의 모든 Task(보관 포함)·모든 USER 필드(보관 포함). Task {@code id} → 필드 순. */
    List<StoredValue> findUserValuesOf(UUID projectId, UUID userId);

    /** 그 사람을 가리키는 USER 값을 모두 지운다(구성원 제거 연쇄 — D-041 P-03). 지운 행 수. */
    int deleteUserValuesOf(UUID projectId, UUID userId);

    /**
     * 저장된 값 하나.
     *
     * @param value 유형별 Java 값 — TEXT {@code String}, NUMBER {@code BigDecimal}(정규화 전 — 저장 정밀도 그대로), DATE
     *              {@code LocalDate}, DATETIME {@code Instant}, BOOLEAN {@code Boolean}, SINGLE_SELECT·USER {@code UUID},
     *              MULTI_SELECT {@code List<UUID>}
     */
    record StoredValue(UUID taskId, UUID fieldId, String fieldKey, String fieldName, CustomFieldType fieldType,
            Object value) {

        public StoredValue {
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(fieldId, "fieldId");
            Objects.requireNonNull(fieldType, "fieldType");
            Objects.requireNonNull(value, "value");
        }
    }
}
