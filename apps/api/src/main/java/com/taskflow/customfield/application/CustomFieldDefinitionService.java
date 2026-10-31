package com.taskflow.customfield.application;

import com.taskflow.customfield.application.CustomFieldViews.CustomFieldChange;
import com.taskflow.customfield.application.CustomFieldViews.CustomFieldDefinitionView;
import com.taskflow.customfield.application.CustomFieldViews.CustomFieldOptionView;
import com.taskflow.customfield.application.CustomFieldViews.NewCustomField;
import com.taskflow.customfield.application.CustomFieldViews.NewOption;
import com.taskflow.customfield.application.CustomFieldViews.OptionChange;
import com.taskflow.customfield.application.port.CustomFieldRepository;
import com.taskflow.customfield.domain.CustomFieldDefinition;
import com.taskflow.customfield.domain.CustomFieldOption;
import com.taskflow.customfield.domain.CustomFieldPolicies;
import com.taskflow.customfield.domain.CustomFieldSettings;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.application.ProjectAccessService;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.application.AuditEntry;
import com.taskflow.shared.application.AuditLogService;
import com.taskflow.shared.application.RequestOrigin;
import com.taskflow.shared.domain.AuditEventType;
import com.taskflow.shared.domain.AuditTargetType;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.shared.domain.IdGenerator;
import com.taskflow.shared.domain.Texts;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사용자 정의 필드 정의·옵션 관리 (계약 {@code listCustomFields}·{@code createCustomField}·{@code updateCustomField}·
 * {@code archiveCustomField}·{@code restoreCustomField}·{@code createCustomFieldOption}·{@code updateCustomFieldOption}·
 * {@code archiveCustomFieldOption}, D-021·D-021a·D-048 A-16·A-23·D-049).
 *
 * <h2>권한·판정 순서 (README §2.2)</h2>
 * 요청 본문만으로 판정하는 조합 오류 400(필드 생성의 유형 ↔ 설정·옵션 — D-048 A-16 ①) → 404(필드·옵션 없음 또는 소속 프로젝트를 읽을 수
 * 없음 — 같은 본문, 경로에 프로젝트가 없는 오퍼레이션은 엔터티의 프로젝트로 판정) → 403(쓰기는 유효 MANAGER — 워크스페이스 OWNER·
 * ADMIN 의 암묵적 MANAGER 포함, D-013) → 409 {@code PROJECT_ARCHIVED} → 409 {@code CUSTOM_FIELD_ARCHIVED}(보관된 필드 자신·그 옵션의
 * 수정 — D-049) → 409 {@code VERSION_CONFLICT} → 422. 보관·복원은 멱등이라 이미 그 상태면 {@code version} 을 보지 않고 200 이다.
 * 목록은 프로젝트를 읽을 수 있으면 누구나(VIEWER 포함).
 *
 * <h2>잠금 (ADR-011 §3.4: projects → 필드 행 → 옵션 행)</h2>
 * 필드 정의 쓰기는 프로젝트 행 {@code FOR UPDATE} — 활성 필드 50(생성·복원)·{@code fieldKey} 유일·형제 위치를 직렬화하고, Task 값
 * 쓰기(프로젝트 행 공유 잠금)와도 직렬화된다. 옵션 쓰기는 프로젝트 행 공유 잠금({@code requireWritable}) → 그 필드 행 {@code FOR UPDATE}
 * — 옵션 100·형제 위치·"필드가 보관됐는가"가 같은 필드의 다른 옵션 쓰기·필드 보관과 직렬화된다.
 *
 * <h2>위치</h2>
 * {@code position} 은 활성 형제 사이의 목표 위치(0부터, 넘치면 끝, 생략하면 끝)이고 서버가 형제를 빈틈 없이 다시 매긴다 — 형제의
 * {@code version}·{@code updatedAt} 은 그대로다(README §5). 보관하면 남은 활성 형제를 다시 매기고, 복원한 필드는 끝으로 간다.
 */
@Service
public class CustomFieldDefinitionService {

    private final CustomFieldRepository fields;
    private final ProjectAccessService projectAccess;
    private final AuditLogService audit;
    private final IdGenerator idGenerator;
    private final Clock clock;

    public CustomFieldDefinitionService(CustomFieldRepository fields, ProjectAccessService projectAccess,
            AuditLogService audit, IdGenerator idGenerator, Clock clock) {
        this.fields = fields;
        this.projectAccess = projectAccess;
        this.audit = audit;
        this.idGenerator = idGenerator;
        this.clock = clock;
    }

    // ── 조회 ─────────────────────────────────────────────────────────────────────

    /** 프로젝트를 읽을 수 있으면(아니면 404) — 기본은 활성 필드만, 옵션은 보관된 것도 함께(기존 값 표시용). */
    @Transactional(readOnly = true)
    public List<CustomFieldDefinitionView> list(UUID actorId, UUID projectId, boolean includeArchived) {
        projectAccess.requireRead(actorId, projectId);
        return views(fields.list(projectId, includeArchived));
    }

    // ── 필드 ─────────────────────────────────────────────────────────────────────

    /**
     * 생성 — 판정 순서: 400(유형 ↔ 설정·옵션 조합) → 404 → 403 → (프로젝트 잠금) → 409 {@code PROJECT_ARCHIVED} → 409
     * {@code CUSTOM_FIELD_KEY_DUPLICATE}(보관 포함) → 422 {@code LIMIT_EXCEEDED}(활성 50). 값이 없는 기존 Task 가 있어도
     * {@code required=true} 로 만들 수 있다(필수 검증은 값을 제출할 때 — D-021).
     */
    @Transactional
    public CustomFieldDefinitionView create(UUID actorId, UUID projectId, NewCustomField draft) {
        requireValidCombination(draft);
        lockProjectForFieldWrite(actorId, projectId);
        if (fields.existsKey(projectId, draft.fieldKey())) {
            throw CustomFieldErrors.keyDuplicate();
        }
        List<CustomFieldDefinition> active = fields.list(projectId, false);
        if (active.size() >= CustomFieldPolicies.MAX_ACTIVE_FIELDS_PER_PROJECT) {
            throw CustomFieldErrors.fieldLimitExceeded();
        }
        Instant now = clock.instant();
        UUID id = idGenerator.newId();
        List<UUID> order = CustomFieldPolicies.placeAt(fieldIds(active), id, draft.position());
        CustomFieldDefinition field = new CustomFieldDefinition(id, projectId, draft.fieldKey(),
                Texts.strip(draft.name()), draft.fieldType(), draft.required(), order.indexOf(id),
                draft.settings().applyTo(CustomFieldSettings.defaultsFor(draft.fieldType())), null, 0, now, now);
        fields.updatePositions(movedSiblingFields(active, order, id));
        fields.insert(field);
        insertInitialOptions(id, draft.options(), now);
        return view(field);
    }

    /**
     * 수정 — {@code name}·{@code required}·{@code position}·{@code settings} 만(키·유형은 요청 스키마에 없다 — 400 {@code UNKNOWN_FIELD}).
     * 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} → 409 {@code CUSTOM_FIELD_ARCHIVED} → 409 {@code VERSION_CONFLICT} → 422
     * {@code CUSTOM_FIELD_TYPE_MISMATCH}(저장된 유형에 없는 설정 키 — D-048 A-16 ②). 같은 값이면 {@code version} 을 올리지 않는다(D-055).
     */
    @Transactional
    public CustomFieldDefinitionView update(UUID actorId, UUID fieldId, CustomFieldChange change) {
        CustomFieldDefinition current = lockFieldForDefinitionWrite(actorId, fieldId).field();
        if (current.archived()) {
            throw CustomFieldErrors.fieldArchived();
        }
        requireVersion(current, change.version());
        if (change.settings() != null) {
            List<FieldViolation> wrongKeys = settingsViolations(change.settings(), current);
            if (!wrongKeys.isEmpty()) {
                throw CustomFieldErrors.typeMismatch(wrongKeys);
            }
        }
        CustomFieldDefinition next = current;
        if (change.name() != null) {
            next = next.withName(Texts.strip(change.name()));
        }
        if (change.required() != null) {
            next = next.withRequired(change.required());
        }
        if (change.settings() != null) {
            next = next.withSettings(change.settings().applyTo(current.settings()));
        }
        Map<UUID, Integer> siblings = Map.of();
        if (change.position() != null) {
            List<CustomFieldDefinition> active = fields.list(current.projectId(), false);
            List<UUID> order = CustomFieldPolicies.placeAt(fieldIds(active), fieldId, change.position());
            next = next.withPosition(order.indexOf(fieldId));
            siblings = movedSiblingFields(active, order, fieldId);
        }
        if (!next.equals(current)) {
            updateField(next, current.version());
        }
        fields.updatePositions(siblings);
        return view(fields.findById(fieldId).orElseThrow(CustomFieldErrors::fieldNotFound));
    }

    /**
     * 보관 — 값은 보존되고 Task 응답·폼에서 숨으며 필수로 보지 않고 새 값을 받지 않는다(D-021). 이미 보관이면 변경 없이 200(멱등 —
     * {@code version} 검사·감사 없음). 남은 활성 필드의 위치를 다시 매긴다. 감사 {@code CUSTOM_FIELD_ARCHIVED}(D-027).
     */
    @Transactional
    public CustomFieldDefinitionView archive(UUID actorId, UUID fieldId, long version, RequestOrigin origin) {
        LockedField locked = lockFieldForDefinitionWrite(actorId, fieldId);
        CustomFieldDefinition current = locked.field();
        if (current.archived()) {
            return view(current);
        }
        requireVersion(current, version);
        Instant now = clock.instant();
        updateField(current.withArchivedAt(now), current.version());
        List<CustomFieldDefinition> active = fields.list(current.projectId(), false);
        fields.updatePositions(movedSiblingFields(active, fieldIds(active), null));
        ProjectAccess project = locked.project();
        audit.record(AuditEntry.of(AuditEventType.CUSTOM_FIELD_ARCHIVED, actorId)
                .inWorkspace(project.workspaceId())
                .inProject(current.projectId())
                .target(AuditTargetType.CUSTOM_FIELD, fieldId)
                .with("fieldKey", current.fieldKey()), origin);
        return view(fields.findById(fieldId).orElseThrow(CustomFieldErrors::fieldNotFound));
    }

    /**
     * 복원 — 보존된 값이 다시 보인다(같은 {@code fieldKey}·유형). 보관되지 않았으면 변경 없이 200(멱등). 판정 순서: 404 → 403 → 409
     * {@code PROJECT_ARCHIVED} → 409 {@code VERSION_CONFLICT} → 422 {@code LIMIT_EXCEEDED}(활성 50). 복원한 필드는 활성 필드의 끝으로
     * 간다. {@code required=true} 여도 기존 Task 를 막지 않는다(D-021). 감사 대상이 아니다(스키마 명세 §2.5).
     */
    @Transactional
    public CustomFieldDefinitionView restore(UUID actorId, UUID fieldId, long version) {
        CustomFieldDefinition current = lockFieldForDefinitionWrite(actorId, fieldId).field();
        if (!current.archived()) {
            return view(current);
        }
        requireVersion(current, version);
        List<CustomFieldDefinition> active = fields.list(current.projectId(), false);
        if (active.size() >= CustomFieldPolicies.MAX_ACTIVE_FIELDS_PER_PROJECT) {
            throw CustomFieldErrors.fieldLimitExceeded();
        }
        List<UUID> order = CustomFieldPolicies.placeAt(fieldIds(active), fieldId, null);
        updateField(current.withArchivedAt(null).withPosition(order.indexOf(fieldId)), current.version());
        fields.updatePositions(movedSiblingFields(active, order, fieldId));
        return view(fields.findById(fieldId).orElseThrow(CustomFieldErrors::fieldNotFound));
    }

    // ── 옵션 ─────────────────────────────────────────────────────────────────────

    /**
     * 옵션 추가 — 판정 순서: 404 → 403 → 409 {@code PROJECT_ARCHIVED} → 409 {@code CUSTOM_FIELD_ARCHIVED}(옵션을 담은 필드가 보관됨) →
     * 422 {@code CUSTOM_FIELD_TYPE_MISMATCH}(선택형이 아닌 필드 — 저장된 유형과 비교) → 422 {@code LIMIT_EXCEEDED}(활성 옵션 100).
     * 필드의 {@code version} 은 바뀌지 않는다(옵션은 각자 version 을 가진다).
     */
    @Transactional
    public CustomFieldOptionView createOption(UUID actorId, UUID fieldId, NewOption draft) {
        CustomFieldDefinition field = lockFieldForOptionWrite(actorId, fieldId, CustomFieldErrors::fieldNotFound);
        if (field.archived()) {
            throw CustomFieldErrors.fieldArchived();
        }
        if (!field.fieldType().selectable()) {
            throw CustomFieldErrors.typeMismatch(List.of());
        }
        List<CustomFieldOption> active = activeOptions(fieldId);
        if (active.size() >= CustomFieldPolicies.MAX_ACTIVE_OPTIONS_PER_FIELD) {
            throw CustomFieldErrors.optionLimitExceeded();
        }
        Instant now = clock.instant();
        UUID id = idGenerator.newId();
        List<UUID> order = CustomFieldPolicies.placeAt(optionIds(active), id, draft.position());
        CustomFieldOption option = new CustomFieldOption(id, fieldId, Texts.strip(draft.label()), draft.color(),
                order.indexOf(id), null, 0, now, now);
        fields.updateOptionPositions(movedSiblingOptions(active, order, id));
        fields.insertOption(option);
        return optionView(option);
    }

    /**
     * 옵션 수정(라벨·색·위치) — 보관된 옵션도 라벨·색은 고칠 수 있다(기존 값 표시용). 위치는 활성 옵션 사이의 목표 위치이고, 보관된
     * 옵션의 위치는 형제를 다시 매기지 않고 그 값만 바꾼다(보관된 항목의 위치는 목록에서 활성 뒤의 순서일 뿐이다). 판정 순서: 404 → 403
     * → 409 {@code PROJECT_ARCHIVED} → 409 {@code CUSTOM_FIELD_ARCHIVED}(옵션이 속한 필드가 보관됨) → 409 {@code VERSION_CONFLICT}.
     */
    @Transactional
    public CustomFieldOptionView updateOption(UUID actorId, UUID optionId, OptionChange change) {
        CustomFieldOption snapshot = fields.findOptionById(optionId).orElseThrow(CustomFieldErrors::optionNotFound);
        CustomFieldDefinition field = lockFieldForOptionWrite(actorId, snapshot.fieldId(),
                CustomFieldErrors::optionNotFound);
        CustomFieldOption current = fields.findOptionById(optionId).orElseThrow(CustomFieldErrors::optionNotFound);
        if (field.archived()) {
            throw CustomFieldErrors.fieldArchived();
        }
        requireOptionVersion(current, change.version());
        CustomFieldOption next = current;
        if (change.label() != null) {
            next = next.withLabel(Texts.strip(change.label()));
        }
        if (change.colorSent()) {
            next = next.withColor(change.color());
        }
        Map<UUID, Integer> siblings = Map.of();
        if (change.position() != null) {
            if (current.archived()) {
                next = next.withPosition(change.position());
            } else {
                List<CustomFieldOption> active = activeOptions(current.fieldId());
                List<UUID> order = CustomFieldPolicies.placeAt(optionIds(active), optionId, change.position());
                next = next.withPosition(order.indexOf(optionId));
                siblings = movedSiblingOptions(active, order, optionId);
            }
        }
        if (!next.equals(current)) {
            updateOption(next, current.version());
        }
        fields.updateOptionPositions(siblings);
        return optionView(fields.findOptionById(optionId).orElseThrow(CustomFieldErrors::optionNotFound));
    }

    /**
     * 옵션 보관 — 새로 선택할 수 없고(422 {@code CUSTOM_FIELD_OPTION_INVALID}) 기존 값의 표시는 유지된다(D-021). 이미 보관이면 변경 없이
     * 200(멱등). 남은 활성 옵션의 위치를 다시 매긴다. 판정 순서는 {@link #updateOption} 과 같다. 감사 대상이 아니다.
     */
    @Transactional
    public CustomFieldOptionView archiveOption(UUID actorId, UUID optionId, long version) {
        CustomFieldOption snapshot = fields.findOptionById(optionId).orElseThrow(CustomFieldErrors::optionNotFound);
        CustomFieldDefinition field = lockFieldForOptionWrite(actorId, snapshot.fieldId(),
                CustomFieldErrors::optionNotFound);
        CustomFieldOption current = fields.findOptionById(optionId).orElseThrow(CustomFieldErrors::optionNotFound);
        if (field.archived()) {
            throw CustomFieldErrors.fieldArchived();
        }
        if (current.archived()) {
            return optionView(current);
        }
        requireOptionVersion(current, version);
        updateOption(current.withArchivedAt(clock.instant()), current.version());
        List<CustomFieldOption> active = activeOptions(current.fieldId());
        fields.updateOptionPositions(movedSiblingOptions(active, optionIds(active), null));
        return optionView(fields.findOptionById(optionId).orElseThrow(CustomFieldErrors::optionNotFound));
    }

    // ── 판정·잠금 ──────────────────────────────────────────────────────────────────

    /**
     * 400 — 같은 본문 안의 유형 ↔ 설정·옵션 조합(D-048 A-16 ①). 프로젝트 접근 확인 <b>전</b>(README §2.2 — 요청 형식이 먼저). 옵션은
     * 선택형에만(빈 목록은 "옵션 없음"이라 어느 유형이든 받는다).
     */
    private static void requireValidCombination(NewCustomField draft) {
        List<FieldViolation> violations = new ArrayList<>();
        for (CustomFieldSettings.Key key : draft.settings().keysNotAllowedFor(draft.fieldType())) {
            violations.add(new FieldViolation("settings." + key.jsonName(), FieldErrorCode.INVALID_VALUE,
                    "The setting does not apply to this field type."));
        }
        if (!draft.options().isEmpty() && !draft.fieldType().selectable()) {
            violations.add(new FieldViolation("options", FieldErrorCode.INVALID_VALUE,
                    "Options are allowed only for SINGLE_SELECT and MULTI_SELECT fields."));
        }
        if (!violations.isEmpty()) {
            throw CustomFieldErrors.invalidRequest(violations);
        }
    }

    /** 422 의 위치 — 저장된 유형에 없는 설정 키({@code settings.<키>}). */
    private static List<FieldViolation> settingsViolations(CustomFieldSettings.Patch settings,
            CustomFieldDefinition field) {
        return settings.keysNotAllowedFor(field.fieldType()).stream()
                .map(key -> new FieldViolation("settings." + key.jsonName(), FieldErrorCode.INVALID_VALUE,
                        "The setting does not apply to the stored field type."))
                .toList();
    }

    /**
     * 404 → 403(MANAGER) → 프로젝트 행 배타 잠금 → 다시 판정 → 409 {@code PROJECT_ARCHIVED}. 배타 잠금을 공유 잠금보다 먼저 얻는다
     * ({@code requireWritable} 의 공유 잠금은 이미 쥔 배타 잠금 안에서 바로 얻어진다 — 공유 잠금을 쥔 둘이 배타로 올리면 교착이다).
     */
    private ProjectAccess lockProjectForFieldWrite(UUID actorId, UUID projectId) {
        projectAccess.requireRole(actorId, projectId, ProjectRole.MANAGER);
        projectAccess.lockForUpdate(projectId);
        return projectAccess.requireWritable(actorId, projectId, ProjectRole.MANAGER);
    }

    /** 잠금 뒤 다시 읽은 필드와 그 프로젝트 판정. */
    private record LockedField(CustomFieldDefinition field, ProjectAccess project) {
    }

    /**
     * 경로가 필드인 정의 쓰기 — 필드의 프로젝트로 판정(없음·읽을 수 없음은 같은 404), 프로젝트 행을 잠근 <b>뒤</b> 필드를 다시 읽는다
     * (정의 쓰기는 모두 프로젝트 행 배타 잠금 아래라 잠근 뒤 읽기가 최신이다 — D-042).
     */
    private LockedField lockFieldForDefinitionWrite(UUID actorId, UUID fieldId) {
        UUID projectId = locate(actorId, fieldId, CustomFieldErrors::fieldNotFound);
        ProjectAccess project = lockProjectForFieldWrite(actorId, projectId);
        return new LockedField(fields.findById(fieldId).orElseThrow(CustomFieldErrors::fieldNotFound), project);
    }

    /**
     * 옵션 쓰기 — 404 → 403 → 프로젝트 행 공유 잠금·409 {@code PROJECT_ARCHIVED}({@code requireWritable} 이 이 순서로 판정한다) → 필드 행
     * {@code FOR UPDATE}.
     */
    private CustomFieldDefinition lockFieldForOptionWrite(UUID actorId, UUID fieldId,
            Supplier<RuntimeException> notFound) {
        UUID projectId = locate(actorId, fieldId, notFound);
        projectAccess.requireWritable(actorId, projectId, ProjectRole.MANAGER);
        return fields.lockById(fieldId).orElseThrow(notFound);
    }

    /** 필드의 프로젝트 — 필드가 없거나 그 프로젝트를 읽을 수 없으면 같은 404(존재 은닉 — D-010). */
    private UUID locate(UUID actorId, UUID fieldId, Supplier<RuntimeException> notFound) {
        CustomFieldDefinition field = fields.findById(fieldId).orElseThrow(notFound);
        if (projectAccess.access(actorId, field.projectId()).isEmpty()) {
            throw notFound.get();
        }
        return field.projectId();
    }

    private static void requireVersion(CustomFieldDefinition field, long version) {
        if (field.version() != version) {
            throw CustomFieldErrors.fieldVersionConflict(field.version());
        }
    }

    private static void requireOptionVersion(CustomFieldOption option, long version) {
        if (option.version() != version) {
            throw CustomFieldErrors.optionVersionConflict(option.version());
        }
    }

    /** 잠금 뒤의 버전 조건 UPDATE — 0행은 정상 경로에서 오지 않는다(방어). */
    private void updateField(CustomFieldDefinition next, long expectedVersion) {
        if (!fields.update(next, expectedVersion, clock.instant())) {
            long latest = fields.findById(next.id()).map(CustomFieldDefinition::version)
                    .orElseThrow(CustomFieldErrors::fieldNotFound);
            throw CustomFieldErrors.fieldVersionConflict(latest);
        }
    }

    private void updateOption(CustomFieldOption next, long expectedVersion) {
        if (!fields.updateOption(next, expectedVersion, clock.instant())) {
            long latest = fields.findOptionById(next.id()).map(CustomFieldOption::version)
                    .orElseThrow(CustomFieldErrors::optionNotFound);
            throw CustomFieldErrors.optionVersionConflict(latest);
        }
    }

    // ── 위치 ─────────────────────────────────────────────────────────────────────

    /** 처음 옵션을 나열 순서대로 넣는다 — 각자의 {@code position} 이 있으면 그때까지의 목록에서 그 자리에. */
    private void insertInitialOptions(UUID fieldId, List<NewOption> drafts, Instant now) {
        List<UUID> order = new ArrayList<>();
        Map<UUID, NewOption> byId = new LinkedHashMap<>();
        for (NewOption draft : drafts) {
            UUID id = idGenerator.newId();
            byId.put(id, draft);
            order = CustomFieldPolicies.placeAt(order, id, draft.position());
        }
        for (Map.Entry<UUID, NewOption> entry : byId.entrySet()) {
            NewOption draft = entry.getValue();
            fields.insertOption(new CustomFieldOption(entry.getKey(), fieldId, Texts.strip(draft.label()),
                    draft.color(), order.indexOf(entry.getKey()), null, 0, now, now));
        }
    }

    private List<CustomFieldOption> activeOptions(UUID fieldId) {
        return fields.listOptions(List.of(fieldId)).stream().filter(option -> !option.archived()).toList();
    }

    private static List<UUID> fieldIds(List<CustomFieldDefinition> definitions) {
        return definitions.stream().map(CustomFieldDefinition::id).toList();
    }

    private static List<UUID> optionIds(List<CustomFieldOption> options) {
        return options.stream().map(CustomFieldOption::id).toList();
    }

    /**
     * 새 순서에서 위치가 바뀌는 <b>형제</b>(움직이는 대상 {@code moving} 자신은 빼고 — 그것은 호출자가 {@code version} 과 함께 쓴다).
     * 위치만 바뀌는 형제는 {@code version}·{@code updatedAt} 을 바꾸지 않는다(README §5).
     *
     * @param moving 움직이는 대상(없으면 null — 보관 뒤 다시 매기기)
     */
    private static Map<UUID, Integer> movedSiblingFields(List<CustomFieldDefinition> active, List<UUID> order,
            UUID moving) {
        Map<UUID, Integer> moved = new HashMap<>();
        for (CustomFieldDefinition sibling : active) {
            int index = order.indexOf(sibling.id());
            if (!sibling.id().equals(moving) && index >= 0 && index != sibling.position()) {
                moved.put(sibling.id(), index);
            }
        }
        return moved;
    }

    private static Map<UUID, Integer> movedSiblingOptions(List<CustomFieldOption> active, List<UUID> order,
            UUID moving) {
        Map<UUID, Integer> moved = new HashMap<>();
        for (CustomFieldOption sibling : active) {
            int index = order.indexOf(sibling.id());
            if (!sibling.id().equals(moving) && index >= 0 && index != sibling.position()) {
                moved.put(sibling.id(), index);
            }
        }
        return moved;
    }

    // ── 표현 ─────────────────────────────────────────────────────────────────────

    private CustomFieldDefinitionView view(CustomFieldDefinition field) {
        return views(List.of(field)).getFirst();
    }

    /** 선택형 필드의 옵션(보관 포함)을 한 번에 읽어 붙인다. */
    private List<CustomFieldDefinitionView> views(List<CustomFieldDefinition> definitions) {
        List<UUID> selectable = definitions.stream().filter(field -> field.fieldType().selectable())
                .map(CustomFieldDefinition::id).toList();
        Map<UUID, List<CustomFieldOptionView>> optionsByField = new HashMap<>();
        if (!selectable.isEmpty()) {
            for (CustomFieldOption option : fields.listOptions(selectable)) {
                optionsByField.computeIfAbsent(option.fieldId(), id -> new ArrayList<>()).add(optionView(option));
            }
        }
        return definitions.stream()
                .map(field -> new CustomFieldDefinitionView(field.id(), field.projectId(), field.fieldKey(),
                        field.name(), field.fieldType(), field.required(), field.position(), field.settings(),
                        optionsByField.getOrDefault(field.id(), List.of()), field.archivedAt(), field.version(),
                        field.createdAt(), field.updatedAt()))
                .toList();
    }

    private static CustomFieldOptionView optionView(CustomFieldOption option) {
        return new CustomFieldOptionView(option.id(), option.fieldId(), option.label(), option.color(),
                option.position(), option.archivedAt(), option.version());
    }
}
