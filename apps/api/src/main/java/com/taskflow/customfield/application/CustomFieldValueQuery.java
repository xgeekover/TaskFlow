package com.taskflow.customfield.application;

import com.taskflow.customfield.application.CustomFieldViews.CustomFieldValueView;
import com.taskflow.customfield.application.CustomFieldViews.UserRef;
import com.taskflow.customfield.application.port.CustomFieldValueRepository;
import com.taskflow.customfield.application.port.CustomFieldValueRepository.StoredValue;
import com.taskflow.customfield.application.spi.CustomFieldUserLookup;
import com.taskflow.customfield.domain.CustomFieldPolicies;
import com.taskflow.customfield.domain.CustomFieldType;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 응답의 사용자 정의 필드 값 조회 — customfield 의 공개 application API (계약 {@code Task.customFieldValues}·
 * {@code TaskListItem.customFieldValues}, ADR-004 §3.5). task 가 상세·목록·생성·수정 응답을 조립할 때 부른다. 권한 판정은 하지 않는다
 * — 호출자가 Task 의 프로젝트를 읽을 수 있음을 먼저 확인했다.
 *
 * <ul>
 *   <li><b>활성 필드의 값만</b> 나온다 — 보관된 필드의 값은 값 테이블에 보존되지만 숨는다. 필드를 복원하면 같은 값이 다시 나온다(D-021,
 *       계약 {@code archiveCustomField}·{@code restoreCustomField}).</li>
 *   <li>Task 수와 무관하게 값 조회 1문장 + (USER 값이 있으면) 표시 이름 1문장(N+1 금지 — NFR-124, 테스트 전략 E-19).</li>
 *   <li>순서: 필드 {@code position} → {@code id}, MULTI_SELECT 의 옵션은 옵션 순서. 보관된 옵션을 가리키는 기존 값도 그대로
 *       나온다(표시용 — D-021).</li>
 * </ul>
 * 호출자 트랜잭션에 합류한다 — 쓰기 직후의 응답은 같은 트랜잭션의 값을 본다.
 */
@Service
public class CustomFieldValueQuery {

    private final CustomFieldValueRepository values;
    private final CustomFieldUserLookup users;

    public CustomFieldValueQuery(CustomFieldValueRepository values, CustomFieldUserLookup users) {
        this.values = values;
        this.users = users;
    }

    /**
     * @return Task ID → 값(값이 있는 활성 필드만, 필드 순서). 값이 없는 Task 는 빠진다
     */
    @Transactional(readOnly = true)
    public Map<UUID, List<CustomFieldValueView>> valuesFor(Collection<UUID> taskIds) {
        if (taskIds.isEmpty()) {
            return Map.of();
        }
        List<StoredValue> stored = values.findValues(new LinkedHashSet<>(taskIds), true);
        if (stored.isEmpty()) {
            return Map.of();
        }
        Set<UUID> userIds = new LinkedHashSet<>();
        stored.stream().filter(value -> value.fieldType() == CustomFieldType.USER)
                .forEach(value -> userIds.add((UUID) value.value()));
        Map<UUID, String> names = userIds.isEmpty() ? Map.of() : users.displayNames(userIds);
        Map<UUID, List<CustomFieldValueView>> byTask = new LinkedHashMap<>();
        for (StoredValue value : stored) {
            byTask.computeIfAbsent(value.taskId(), id -> new ArrayList<>()).add(view(value, names));
        }
        byTask.replaceAll((taskId, views) -> List.copyOf(views));
        return byTask;
    }

    private static CustomFieldValueView view(StoredValue value, Map<UUID, String> names) {
        Object javaValue = value.fieldType() == CustomFieldType.NUMBER
                ? CustomFieldPolicies.normalizeNumber((BigDecimal) value.value()) : value.value();
        UserRef user = null;
        if (value.fieldType() == CustomFieldType.USER) {
            UUID userId = (UUID) value.value();
            String name = names.get(userId);
            if (name == null) {
                // USER 값 → project_members → users 복합 FK 가 있어 정상 경로에서는 없다(사용자 삭제는 범위 밖 — D-046).
                throw new IllegalStateException("USER 값의 사용자를 찾지 못했다: " + value.fieldId());
            }
            user = new UserRef(userId, name);
        }
        return new CustomFieldValueView(value.fieldId(), value.fieldKey(), value.fieldType(), javaValue, user);
    }
}
