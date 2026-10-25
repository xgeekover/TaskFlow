package com.taskflow.workspace.application;

import com.taskflow.identity.application.spi.PersonalWorkspaceLookup;
import com.taskflow.workspace.application.port.WorkspaceRepository;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * identity 의 상향 조회 SPI 구현 — {@code CurrentUser.personalWorkspaceId}(overview §3.3·§4.2 E8). 자기 테이블만 읽고 identity 를
 * spi 밖으로 되부르지 않는다(AR-15a).
 */
@Service
public class PersonalWorkspaceLookupService implements PersonalWorkspaceLookup {

    private final WorkspaceRepository workspaces;

    public PersonalWorkspaceLookupService(WorkspaceRepository workspaces) {
        this.workspaces = workspaces;
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<UUID> personalWorkspaceIdOf(UUID userId) {
        return workspaces.findPersonalWorkspaceId(userId);
    }
}
