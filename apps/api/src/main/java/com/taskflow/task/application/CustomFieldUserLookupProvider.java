package com.taskflow.task.application;

import com.taskflow.customfield.application.spi.CustomFieldUserLookup;
import com.taskflow.task.application.port.TaskRepository;
import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 조회 SPI {@link CustomFieldUserLookup} 의 구현(정확히 하나) → USER 필드 값의 표시 이름(계약 {@code UserCustomFieldValue.user},
 * 활동 이력 스냅샷의 {@code display}). customfield 는 identity 에 의존할 수 없어(AR-07) task 가 자기 포트로 이름을 읽어 준다 —
 * 담당자·참여자 스냅샷과 같은 조회({@code TaskRepository.displayNames}, 한 문장). AR-15a: customfield 를 {@code spi} 밖으로 되부르지
 * 않는다. 조회만, 호출자 트랜잭션 안에서.
 */
@Component
public class CustomFieldUserLookupProvider implements CustomFieldUserLookup {

    private final TaskRepository tasks;

    public CustomFieldUserLookupProvider(TaskRepository tasks) {
        this.tasks = tasks;
    }

    @Override
    public Map<UUID, String> displayNames(Collection<UUID> userIds) {
        return userIds.isEmpty() ? Map.of() : tasks.displayNames(userIds);
    }
}
