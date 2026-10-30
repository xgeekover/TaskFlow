package com.taskflow.customfield.application;

import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 정의 필드 <b>값</b>의 검증·저장 진입점 — customfield 의 공개 application API (D-021·D-046: 값 테이블 8종은 customfield 가
 * 소유하고, task 는 값 쓰기를 이것으로만 한다). task 가 Task 생성·수정과 구성원 제거 연쇄에서 같은 트랜잭션으로 부른다
 * ({@code MANDATORY}).
 *
 * <h2>Phase 3 의 동작 (P3-T02)</h2>
 * 필드 정의 API 는 Phase 4 다 — 지금은 어느 프로젝트에도 사용자 정의 필드가 없으므로:
 * <ul>
 *   <li>{@link #apply}: 제출한 값이 하나라도 있으면 그 필드는 이 프로젝트에서 해석되지 않는다 → 422
 *       {@code CUSTOM_FIELD_NOT_IN_PROJECT}, {@code fieldErrors[].field = customFieldValues.<제출한 fieldId>}(D-050 — 클라이언트가
 *       보낸 값 그대로라 다른 프로젝트 필드의 존재·{@code fieldKey} 를 드러내지 않는다). 활성 필수 필드가 없으므로
 *       {@code CUSTOM_FIELD_REQUIRED} 는 나지 않는다.</li>
 *   <li>{@link #clearUserValues}: USER 필드가 없으므로 지울 값이 없다.</li>
 * </ul>
 * Phase 4 는 이 두 메서드의 내부(필드 해석·유형·옵션·USER 구성원 검증, 필수 검사, 값 테이블 쓰기, 변경 스냅샷)를 채운다 — 호출하는 쪽
 * (task)의 흐름은 바꾸지 않아도 되게 시그니처를 정했다.
 */
@Service
public class CustomFieldValueService {

    /** 값을 쓰는 맥락 — 필수 필드 검사 범위가 다르다(D-021: 생성은 항상, 수정은 {@code customFieldValues} 를 보냈을 때만). */
    public enum WriteMode {
        CREATE,
        UPDATE
    }

    /**
     * 제출한 값 하나(계약 {@code CustomFieldValueInput}). 형식 검사(400 — 길이·범위·형식·목록 안 중복)는 요청을 받은 쪽이 이미 끝냈다.
     *
     * @param value 유형별 Java 값 — TEXT {@code String}, NUMBER {@code BigDecimal}, DATE {@code LocalDate}, DATETIME
     *              {@code Instant}, BOOLEAN {@code Boolean}, SINGLE_SELECT·USER {@code UUID}, MULTI_SELECT {@code List<UUID>}.
     *              null 은 "값 없음"(수정에서는 값 삭제)
     */
    public record ValueInput(UUID fieldId, CustomFieldType fieldType, Object value) {

        public ValueInput {
            Objects.requireNonNull(fieldId, "fieldId");
            Objects.requireNonNull(fieldType, "fieldType");
        }
    }

    /**
     * 값이 실제로 바뀐 것 한 건 — 호출자(task)가 활동 이력({@code UPDATED} + {@code CUSTOM_FIELD})을 남기고 Task {@code version} 을
     * 올린다(ADR-011 §3.1 — 필드 값은 Task 애그리거트의 일부).
     *
     * @param oldSnapshot 변경 전 표시용 스냅샷 — 계약 {@code TaskActivity} 의 {@code {"fieldKey","name","fieldType","value","display"}}
     *                    또는 null(값 없음)
     * @param newSnapshot 변경 후 스냅샷 또는 null
     */
    public record ValueChange(UUID taskId, UUID fieldId, Object oldSnapshot, Object newSnapshot) {

        public ValueChange {
            Objects.requireNonNull(taskId, "taskId");
            Objects.requireNonNull(fieldId, "fieldId");
        }
    }

    /**
     * Task 하나의 값 검증 + 저장. 생성은 Task 행 INSERT 뒤(값 행이 Task 를 FK 로 참조한다), 수정은 Task 행을 잠근 뒤 부른다 — 수정은
     * 요청에 {@code customFieldValues} 가 있을 때만(빈 배열 포함 — 필수 검사가 돈다). 호출자가 프로젝트 쓰기 권한과 Task 의 보관 여부를
     * 이미 판정했다.
     *
     * @return 실제로 바뀐 값(없으면 빈 목록 — 같은 값으로의 제출은 변경이 아니다)
     * @throws DomainException 422 {@code CUSTOM_FIELD_NOT_IN_PROJECT} · {@code CUSTOM_FIELD_TYPE_MISMATCH} ·
     *                         {@code CUSTOM_FIELD_OPTION_INVALID} · {@code CUSTOM_FIELD_VALUE_INVALID} · {@code CUSTOM_FIELD_REQUIRED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ValueChange> apply(UUID projectId, UUID taskId, List<ValueInput> inputs, WriteMode mode) {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(mode, "mode");
        if (!inputs.isEmpty()) {
            // Phase 3: 이 프로젝트의 활성 필드가 하나도 없다 — 없음·다른 프로젝트·보관됨을 구분하지 않는다(D-049 원칙 ④).
            List<FieldViolation> violations = inputs.stream()
                    .map(input -> new FieldViolation("customFieldValues." + input.fieldId(), FieldErrorCode.INVALID_VALUE,
                            "The custom field is not an active custom field of the project."))
                    .toList();
            throw new DomainException(ErrorCode.CUSTOM_FIELD_NOT_IN_PROJECT,
                    ErrorCode.CUSTOM_FIELD_NOT_IN_PROJECT.defaultDetail(), violations);
        }
        // 필수 필드 검사(D-021): 활성 필수 필드가 없으므로 통과한다(Phase 4 에서 "제출 후 상태" 기준으로 판정).
        return List.of();
    }

    /**
     * 구성원 제거 연쇄의 ③ — 그 사람을 가리키는 USER 필드 값을 <b>보관된 Task 포함</b> 지운다(D-041 P-03, overview §4.3). 호출자(task 의
     * {@code ProjectMemberRemoving} 리스너)가 바뀐 Task 마다 {@code version} 을 올리고 활동 이력({@code cause = MEMBER_REMOVED})을
     * 남긴다.
     *
     * @return 지운 값(Phase 3 은 USER 필드가 없어 항상 빈 목록)
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ValueChange> clearUserValues(UUID projectId, UUID userId) {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(userId, "userId");
        return List.of();
    }
}
