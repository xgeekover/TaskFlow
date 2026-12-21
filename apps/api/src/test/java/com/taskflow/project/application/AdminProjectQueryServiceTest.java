package com.taskflow.project.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.taskflow.identity.application.SystemAdminPolicy;
import com.taskflow.project.application.port.ProjectRepository;
import com.taskflow.project.application.port.ProjectRepository.AdminProjectRow;
import com.taskflow.shared.application.PageResult;
import com.taskflow.shared.domain.AttachmentCeilings;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workspace.domain.WorkspaceType;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * 관리 목록 서비스의 두 번째 방어 (D-147) — 보안 체인의 관리 영역 필터가 없어도 관리자가 아니면 목록을 읽기 전에 404 다.
 */
class AdminProjectQueryServiceTest {

    private final SystemAdminPolicy policy = mock(SystemAdminPolicy.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final AdminProjectQueryService service = new AdminProjectQueryService(policy, projects,
            new AttachmentCeilings(20L * 1024 * 1024, 2L * 1024 * 1024 * 1024));

    @Test
    void aNonAdministratorGets404BeforeAnyProjectIsRead() {
        UUID actor = UUID.fromString("0192f1a0-0000-7000-8000-000000000001");
        doThrow(new DomainException(ErrorCode.RESOURCE_NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND.defaultDetail()))
                .when(policy).requireSystemAdmin(actor);

        assertThatThrownBy(() -> service.list(actor, 0, 20))
                .isInstanceOfSatisfying(DomainException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        verify(projects, never()).adminPage(anyInt(), anyInt());
    }

    @Test
    void anAdministratorGetsTheMappedPage() {
        UUID actor = UUID.fromString("0192f1a0-0000-7000-8000-000000000002");
        UUID project = UUID.fromString("0192f1a0-0000-7000-8000-000000000003");
        UUID workspace = UUID.fromString("0192f1a0-0000-7000-8000-000000000004");
        UUID owner = UUID.fromString("0192f1a0-0000-7000-8000-000000000005");
        Instant archivedAt = Instant.parse("2026-12-21T00:00:00Z");
        when(projects.adminPage(1, 10)).thenReturn(new PageResult<>(List.of(new AdminProjectRow(project, "P", archivedAt,
                workspace, "W", WorkspaceType.TEAM, owner, "주인", 7, 5L * 1024 * 1024, 10L * 1024 * 1024)), 1, 10, 11));

        PageResult<AdminProjectQueryService.AdminProjectView> page = service.list(actor, 1, 10);

        verify(policy).requireSystemAdmin(actor);
        assertThat(page.totalElements()).isEqualTo(11);
        assertThat(page.items()).singleElement().satisfies(view -> {
            assertThat(view.id()).isEqualTo(project);
            assertThat(view.workspace().type()).isEqualTo(WorkspaceType.TEAM);
            assertThat(view.owner().displayName()).isEqualTo("주인");
            assertThat(view.archivedAt()).isEqualTo(archivedAt);
            // D-148: 설정값 그대로, 워크스페이스 값 min(S, W_f), 유효 값 min(S, W_f, P_f)
            assertThat(view.version()).isEqualTo(7);
            assertThat(view.attachmentMaxFileSizeBytes()).isEqualTo(5L * 1024 * 1024);
            assertThat(view.workspaceAttachmentMaxFileSizeBytes()).isEqualTo(10L * 1024 * 1024);
            assertThat(view.effectiveAttachmentMaxFileSizeBytes()).isEqualTo(5L * 1024 * 1024);
        });
    }
}
