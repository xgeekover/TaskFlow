package com.taskflow.customfield.application.port;

import com.taskflow.customfield.domain.CustomFieldDefinition;
import com.taskflow.customfield.domain.CustomFieldOption;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * {@code custom_field_definitions}·{@code custom_field_options} 영속성 포트 (스키마 명세 §2.20·§2.21). 정렬은 계약의 고정 순서
 * "활성 먼저 → {@code position} → {@code id}"(README §4). 수정은 {@code WHERE id = ? AND version = ?} 이고 {@code version} 을 1
 * 올린다(D-009). 형제의 위치만 다시 매기는 쓰기는 {@code version}·{@code updated_at} 을 바꾸지 않는다(README §5).
 */
public interface CustomFieldRepository {

    // ── 필드 정의 ──────────────────────────────────────────────────────────────────

    /** 잠그지 않고 읽는다. 없으면 비어 있다. */
    Optional<CustomFieldDefinition> findById(UUID fieldId);

    /**
     * 필드 행을 {@code FOR UPDATE} 로 잠그고 읽는다 — 그 필드의 옵션을 바꾸는 쓰기(옵션 100 상한·위치·보관된 필드 판정)를 직렬화한다
     * (ADR-011 §3.4: projects → 필드 행 → 옵션 행).
     */
    Optional<CustomFieldDefinition> lockById(UUID fieldId);

    /** 프로젝트의 필드 — 활성만 또는 보관 포함. 활성 먼저 → {@code position} → {@code id}. */
    List<CustomFieldDefinition> list(UUID projectId, boolean includeArchived);

    /**
     * Task 값 쓰기에 필요한 필드 — 그 프로젝트의 <b>활성 필드 전부</b>(필수 검사) + {@code fieldIds} 중 그 프로젝트의 보관된 필드(오류
     * 위치를 {@code fieldKey} 로 — D-060). 다른 프로젝트의 필드는 읽지 않는다(존재 은닉 — D-050).
     */
    List<CustomFieldDefinition> findForValues(UUID projectId, Collection<UUID> fieldIds);

    /** 그 프로젝트에 이 {@code fieldKey} 가 있는가(보관 포함 — D-021). */
    boolean existsKey(UUID projectId, String fieldKey);

    void insert(CustomFieldDefinition field);

    /** 이름·필수·위치·설정·보관 시각을 {@code field} 의 값으로 바꾸고 {@code version} +1, {@code updated_at}. 0행이면 false. */
    boolean update(CustomFieldDefinition field, long expectedVersion, Instant updatedAt);

    /** 형제 필드의 위치만 바꾼다({@code version}·{@code updated_at} 그대로). */
    void updatePositions(Map<UUID, Integer> positions);

    // ── 옵션 ──────────────────────────────────────────────────────────────────────

    Optional<CustomFieldOption> findOptionById(UUID optionId);

    /** 필드들의 옵션 전부(보관 포함) — 필드별로 활성 먼저 → {@code position} → {@code id}. */
    List<CustomFieldOption> listOptions(Collection<UUID> fieldIds);

    void insertOption(CustomFieldOption option);

    /** 라벨·색·위치·보관 시각을 {@code option} 의 값으로, {@code version} +1, {@code updated_at}. 0행이면 false. */
    boolean updateOption(CustomFieldOption option, long expectedVersion, Instant updatedAt);

    /** 형제 옵션의 위치만 바꾼다({@code version}·{@code updated_at} 그대로). */
    void updateOptionPositions(Map<UUID, Integer> positions);
}
