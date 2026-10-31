package com.taskflow.customfield.application;

import com.taskflow.customfield.application.port.CustomFieldRepository;
import com.taskflow.customfield.application.port.CustomFieldValueRepository;
import com.taskflow.customfield.application.port.CustomFieldValueRepository.StoredValue;
import com.taskflow.customfield.application.spi.CustomFieldUserLookup;
import com.taskflow.customfield.domain.CustomFieldDefinition;
import com.taskflow.customfield.domain.CustomFieldOption;
import com.taskflow.customfield.domain.CustomFieldPolicies;
import com.taskflow.customfield.domain.CustomFieldType;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 정의 필드 <b>값</b>의 검증·저장 진입점 — customfield 의 공개 application API (D-021·D-046: 값 테이블 8종은 customfield 가
 * 소유하고, task 는 값 쓰기를 이것으로만 한다). task 가 Task 생성·수정과 구성원 제거 연쇄에서 같은 트랜잭션으로 부른다
 * ({@code MANDATORY}).
 *
 * <h2>검사 순서 (ADR-004 §3.3 — 앞에서 실패하면 뒤는 보지 않는다, 한 단계의 위반은 전부 알린다)</h2>
 * 형식(400)은 요청을 받은 쪽이 프로젝트 접근 확인 <b>전</b>에 끝냈고, 접근·역할·보관(404·403·409)은 호출자가 판정했다. 여기서는:
 * <ol>
 *   <li>③ {@code fieldId} 가 <b>이 프로젝트의 활성</b> 필드인가 — 없음·다른 프로젝트·보관됨을 한 코드로 422
 *       {@code CUSTOM_FIELD_NOT_IN_PROJECT}(D-049 원칙 ④). 필드는 프로젝트 범위 안에서만 찾는다.</li>
 *   <li>④ 제출한 {@code fieldType} = 정의의 유형 — 아니면 422 {@code CUSTOM_FIELD_TYPE_MISMATCH}.</li>
 *   <li>⑤ 선택값은 그 필드의 <b>활성</b> 옵션(아니면 422 {@code CUSTOM_FIELD_OPTION_INVALID} — 다른 필드·보관·없는 옵션. 이 Task 가
 *       이미 가진 보관된 옵션은 새 선택이 아니라 그대로 둘 수 있다), USER 값은 프로젝트의 명시적 구성원(역할 무관 — 아니면 422
 *       {@code CUSTOM_FIELD_VALUE_INVALID}).</li>
 *   <li>⑥ "제출 후 상태"(기존 값 + 이번 변경)에 활성 필수 필드가 모두 있는가 — 아니면 422 {@code CUSTOM_FIELD_REQUIRED}(빠진 필드마다
 *       한 항목). 수정은 호출자가 {@code customFieldValues} 를 보냈을 때만 부른다(D-021).</li>
 * </ol>
 *
 * <h2>오류 위치 {@code fieldErrors[].field} (D-060)</h2>
 * 이 프로젝트의 필드(보관 포함)로 해석되면 {@code customFieldValues.<fieldKey>}, 해석되지 않으면(없음·다른 프로젝트)
 * {@code customFieldValues.<제출한 fieldId>} — 다른 프로젝트 필드의 키·이름은 읽지도 않는다. 빠진 필수 필드는 항상
 * {@code fieldKey}.
 *
 * <h2>잠금</h2>
 * 값 행은 Task 행 잠금(호출자) 아래에서 쓴다. 필드·옵션 행은 잠그지 않는다 — 필드 정의 쓰기는 프로젝트 행 배타 잠금이라 Task 쓰기(프로젝트
 * 행 공유 잠금)와 이미 직렬화되고, 옵션 보관 ↔ 그 옵션 선택의 경쟁은 "보관된 옵션을 가리키는 값 1건"(무결성 위반 아님)으로 수용한다
 * (D-052 와 같은 판단). USER 값과 구성원 제거는 프로젝트 행 잠금으로 직렬화되고 복합 FK 가 최후 방어선이다.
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

    private static final String PATH = "customFieldValues.";

    private final CustomFieldRepository fields;
    private final CustomFieldValueRepository values;
    private final ProjectAccessService projectAccess;
    private final CustomFieldUserLookup users;

    public CustomFieldValueService(CustomFieldRepository fields, CustomFieldValueRepository values,
            ProjectAccessService projectAccess, CustomFieldUserLookup users) {
        this.fields = fields;
        this.values = values;
        this.projectAccess = projectAccess;
        this.users = users;
    }

    /**
     * Task 하나의 값 검증 + 저장. 생성은 Task 행 INSERT 뒤(값 행이 Task 를 FK 로 참조한다), 수정은 Task 행을 잠근 뒤 부른다 — 수정은
     * 요청에 {@code customFieldValues} 가 있을 때만(빈 배열 포함 — 필수 검사가 돈다). 호출자가 프로젝트 쓰기 권한과 Task 의 보관 여부를
     * 이미 판정했다. 목록에 없는 필드는 그대로다(병합 — README §9).
     *
     * @return 실제로 바뀐 값(제출 순서, 없으면 빈 목록 — 같은 값으로의 제출은 변경이 아니다)
     * @throws DomainException 422 {@code CUSTOM_FIELD_NOT_IN_PROJECT} · {@code CUSTOM_FIELD_TYPE_MISMATCH} ·
     *                         {@code CUSTOM_FIELD_OPTION_INVALID} · {@code CUSTOM_FIELD_VALUE_INVALID} · {@code CUSTOM_FIELD_REQUIRED}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ValueChange> apply(UUID projectId, UUID taskId, List<ValueInput> inputs, WriteMode mode) {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(mode, "mode");
        List<ValueInput> submitted = List.copyOf(inputs);
        Set<UUID> submittedIds = new LinkedHashSet<>();
        submitted.forEach(input -> submittedIds.add(input.fieldId()));
        Map<UUID, CustomFieldDefinition> definitions = new LinkedHashMap<>();
        fields.findForValues(projectId, submittedIds).forEach(field -> definitions.put(field.id(), field));

        requireResolved(submitted, definitions);
        requireMatchingTypes(submitted, definitions);
        Map<UUID, Object> current = mode == WriteMode.CREATE ? Map.of() : currentValues(taskId);
        CustomFieldSnapshots.Options options = requireSelectableOptions(submitted, definitions, current);
        requireMembers(projectId, submitted, definitions);
        requireRequiredFields(submitted, definitions, current);
        return write(projectId, taskId, submitted, definitions, current, options);
    }

    /**
     * 구성원 제거 연쇄의 ③ — 그 사람을 가리키는 USER 필드 값을 <b>보관된 Task·보관된 필드 포함</b> 지운다(D-041 P-03, overview §4.3 —
     * 복합 FK {@code fk_task_field_user_values__project_members} 는 보관 여부를 모르므로 남기면 멤버십 삭제가 실패한다). 호출자(task 의
     * {@code ProjectMemberRemoving} 리스너)가 바뀐 Task 마다 {@code version} 을 올리고 활동 이력({@code cause = MEMBER_REMOVED})을
     * 남긴다. 발행자가 프로젝트 행을 배타 잠금하고 있어 그 사이 새 값이 생기지 않는다.
     *
     * @return 지운 값(Task {@code id} → 필드 순) — 이전 스냅샷에 그 사람의 그때 표시 이름이 들어 있다
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<ValueChange> clearUserValues(UUID projectId, UUID userId) {
        Objects.requireNonNull(projectId, "projectId");
        Objects.requireNonNull(userId, "userId");
        List<StoredValue> referencing = values.findUserValuesOf(projectId, userId);
        if (referencing.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> names = users.displayNames(List.of(userId));
        int deleted = values.deleteUserValuesOf(projectId, userId);
        if (deleted != referencing.size()) {
            throw new IllegalStateException("프로젝트 행을 잠근 채 읽은 USER 값과 지운 행 수가 다르다: " + projectId);
        }
        return referencing.stream()
                .map(value -> new ValueChange(value.taskId(), value.fieldId(),
                        CustomFieldSnapshots.of(value.fieldKey(), value.fieldName(), CustomFieldType.USER, value.value(),
                                CustomFieldSnapshots.Options.NONE, names),
                        null))
                .toList();
    }

    // ── 검사 ─────────────────────────────────────────────────────────────────────

    /** ③ 이 프로젝트의 활성 필드인가 — 해석되면 fieldKey 경로, 아니면 제출한 fieldId 경로(D-060). */
    private static void requireResolved(List<ValueInput> submitted, Map<UUID, CustomFieldDefinition> definitions) {
        List<FieldViolation> violations = new ArrayList<>();
        for (ValueInput input : submitted) {
            CustomFieldDefinition field = definitions.get(input.fieldId());
            if (field == null) {
                violations.add(new FieldViolation(PATH + input.fieldId(), FieldErrorCode.INVALID_VALUE,
                        "The custom field is not an active custom field of the project."));
            } else if (field.archived()) {
                violations.add(new FieldViolation(PATH + field.fieldKey(), FieldErrorCode.INVALID_VALUE,
                        "The custom field is not an active custom field of the project."));
            }
        }
        throwIfAny(ErrorCode.CUSTOM_FIELD_NOT_IN_PROJECT, violations);
    }

    /** ④ 제출한 유형 = 정의의 유형. */
    private static void requireMatchingTypes(List<ValueInput> submitted, Map<UUID, CustomFieldDefinition> definitions) {
        List<FieldViolation> violations = new ArrayList<>();
        for (ValueInput input : submitted) {
            CustomFieldDefinition field = definitions.get(input.fieldId());
            if (field.fieldType() != input.fieldType()) {
                violations.add(new FieldViolation(PATH + field.fieldKey(), FieldErrorCode.INVALID_VALUE,
                        "fieldType does not match the custom field definition."));
            }
        }
        throwIfAny(ErrorCode.CUSTOM_FIELD_TYPE_MISMATCH, violations);
    }

    /**
     * ⑤ 선택값은 그 필드의 활성 옵션 — 단 이 Task 가 이미 가진 옵션은 "새 선택"이 아니라 그대로 둘 수 있다(계약: 보관된 옵션은 새로
     * 선택할 수 없고 이미 저장된 값은 유지된다 — 폼이 바뀌지 않은 값을 다시 보내도 저장이 막히지 않게). 다른 필드·없는 옵션은 언제나
     * 거부. 제출한 선택형 필드의 옵션(보관 포함)을 한 번에 읽는다 — 그 라벨이 스냅샷의 {@code display} 가 된다.
     *
     * @return 제출한 선택형 필드의 옵션 표(스냅샷용 라벨·순서)
     */
    private CustomFieldSnapshots.Options requireSelectableOptions(List<ValueInput> submitted,
            Map<UUID, CustomFieldDefinition> definitions, Map<UUID, Object> current) {
        List<UUID> selectFields = submitted.stream().filter(input -> input.fieldType().selectable())
                .map(ValueInput::fieldId).toList();
        if (selectFields.isEmpty()) {
            return CustomFieldSnapshots.Options.NONE;
        }
        List<CustomFieldOption> options = fields.listOptions(selectFields);
        Map<UUID, Set<UUID>> activeByField = new HashMap<>();
        for (CustomFieldOption option : options) {
            if (!option.archived()) {
                activeByField.computeIfAbsent(option.fieldId(), id -> new LinkedHashSet<>()).add(option.id());
            }
        }
        List<FieldViolation> violations = new ArrayList<>();
        for (ValueInput input : submitted) {
            if (!input.fieldType().selectable() || input.value() == null) {
                continue;
            }
            Set<UUID> selectable = new HashSet<>(activeByField.getOrDefault(input.fieldId(), Set.of()));
            Object held = current.get(input.fieldId());
            if (held != null) {
                selectable.addAll(optionIds(input.fieldType(), held));
            }
            if (!selectable.containsAll(optionIds(input.fieldType(), input.value()))) {
                violations.add(new FieldViolation(PATH + definitions.get(input.fieldId()).fieldKey(),
                        FieldErrorCode.INVALID_VALUE, "The option is not an active option of the custom field."));
            }
        }
        throwIfAny(ErrorCode.CUSTOM_FIELD_OPTION_INVALID, violations);
        return CustomFieldSnapshots.Options.of(options);
    }

    /** ⑤ USER 값은 프로젝트의 명시적 구성원(역할 무관 — 암묵적 MANAGER·비구성원·다른 워크스페이스 사용자는 구분 없이 422). */
    private void requireMembers(UUID projectId, List<ValueInput> submitted,
            Map<UUID, CustomFieldDefinition> definitions) {
        Set<UUID> requested = new LinkedHashSet<>();
        for (ValueInput input : submitted) {
            if (input.fieldType() == CustomFieldType.USER && input.value() != null) {
                requested.add((UUID) input.value());
            }
        }
        if (requested.isEmpty()) {
            return;
        }
        Set<UUID> members = projectAccess.explicitMemberIds(projectId, requested);
        List<FieldViolation> violations = new ArrayList<>();
        for (ValueInput input : submitted) {
            if (input.fieldType() == CustomFieldType.USER && input.value() != null
                    && !members.contains((UUID) input.value())) {
                violations.add(new FieldViolation(PATH + definitions.get(input.fieldId()).fieldKey(),
                        FieldErrorCode.INVALID_VALUE, "The user is not a member of the project."));
            }
        }
        throwIfAny(ErrorCode.CUSTOM_FIELD_VALUE_INVALID, violations);
    }

    /** ⑥ 제출 후 상태에 활성 필수 필드가 모두 있는가 — 필드 순서(활성 먼저 → position → id)대로 빠진 것마다 한 항목. */
    private static void requireRequiredFields(List<ValueInput> submitted, Map<UUID, CustomFieldDefinition> definitions,
            Map<UUID, Object> current) {
        Map<UUID, Object> after = new HashMap<>(current);
        submitted.forEach(input -> after.put(input.fieldId(), input.value()));
        List<FieldViolation> violations = new ArrayList<>();
        for (CustomFieldDefinition field : definitions.values()) {
            if (field.activelyRequired() && after.get(field.id()) == null) {
                violations.add(new FieldViolation(PATH + field.fieldKey(), FieldErrorCode.REQUIRED,
                        "A value is required for this custom field."));
            }
        }
        throwIfAny(ErrorCode.CUSTOM_FIELD_REQUIRED, violations);
    }

    private static void throwIfAny(ErrorCode code, List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new DomainException(code, code.defaultDetail(), violations);
        }
    }

    // ── 쓰기 ─────────────────────────────────────────────────────────────────────

    /** 이 Task 의 활성 필드 값(필드 ID → 값). */
    private Map<UUID, Object> currentValues(UUID taskId) {
        Map<UUID, Object> current = new HashMap<>();
        values.findValues(List.of(taskId), true).forEach(value -> current.put(value.fieldId(), value.value()));
        return current;
    }

    private List<ValueChange> write(UUID projectId, UUID taskId, List<ValueInput> submitted,
            Map<UUID, CustomFieldDefinition> definitions, Map<UUID, Object> current,
            CustomFieldSnapshots.Options options) {
        List<ValueInput> changed = submitted.stream()
                .filter(input -> !CustomFieldPolicies.sameValue(input.fieldType(), current.get(input.fieldId()),
                        input.value()))
                .toList();
        if (changed.isEmpty()) {
            return List.of();
        }
        Map<UUID, String> userNames = userNames(changed, current);
        List<ValueChange> changes = new ArrayList<>();
        for (ValueInput input : changed) {
            CustomFieldDefinition field = definitions.get(input.fieldId());
            Object before = current.get(input.fieldId());
            Object after = input.value();
            if (before == null) {
                values.insert(projectId, taskId, field.id(), field.fieldType(), after);
            } else if (after == null) {
                values.delete(taskId, field.id(), field.fieldType());
            } else {
                values.replace(projectId, taskId, field.id(), field.fieldType(), before, after);
            }
            changes.add(new ValueChange(taskId, field.id(),
                    CustomFieldSnapshots.of(field.fieldKey(), field.name(), field.fieldType(), before, options,
                            userNames),
                    CustomFieldSnapshots.of(field.fieldKey(), field.name(), field.fieldType(), after, options,
                            userNames)));
        }
        return changes;
    }

    /** 바뀌는 USER 값(전·후)의 표시 이름 — 한 번에(스냅샷의 {@code display}). */
    private Map<UUID, String> userNames(List<ValueInput> changed, Map<UUID, Object> current) {
        Set<UUID> ids = new LinkedHashSet<>();
        for (ValueInput input : changed) {
            if (input.fieldType() == CustomFieldType.USER) {
                addIfUuid(ids, current.get(input.fieldId()));
                addIfUuid(ids, input.value());
            }
        }
        return ids.isEmpty() ? Map.of() : users.displayNames(ids);
    }

    private static void addIfUuid(Collection<UUID> ids, Object value) {
        if (value instanceof UUID id) {
            ids.add(id);
        }
    }

    /** 선택값의 옵션 ID — SINGLE_SELECT 는 하나, MULTI_SELECT 는 목록. */
    @SuppressWarnings("unchecked")
    private static Collection<UUID> optionIds(CustomFieldType type, Object value) {
        return type == CustomFieldType.MULTI_SELECT ? (Collection<UUID>) value : List.of((UUID) value);
    }
}
