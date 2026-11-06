package com.taskflow.project.application;

import com.taskflow.project.application.port.ProjectRepository;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 접근 가능한 프로젝트의 범위 재료 — project 의 공개 application API (P7-T01 — dashboard 의 집계 범위, D-081). 목록·집계 SQL 을 먼저
 * 제한할 프로젝트 묶음을 {@link ProjectAccessService#accessibleProjectIds} 와 <b>같은 판정</b>(같은 SQL 조건 — 유효 역할 규칙 D-013)으로
 * 주고, 소속 워크스페이스와 보관 여부를 함께 준다. 호출자는 범위 파라미터({@code workspaceId})와 보관 제외(D-018)를 유효 역할 규칙을 다시
 * 쓰지 않고 정한다(overview §3.4 R2).
 */
@Service
public class ProjectScopeQueries {

    private final ProjectRepository projects;

    public ProjectScopeQueries(ProjectRepository projects) {
        this.projects = projects;
    }

    /**
     * 접근 가능한 프로젝트 하나의 범위 재료.
     *
     * @param archived 프로젝트가 보관됐는가 — 대시보드·기본 목록은 제외한다(D-018)
     */
    public record ProjectScope(UUID projectId, UUID workspaceId, boolean archived) {

        public ProjectScope {
            Objects.requireNonNull(projectId, "projectId");
            Objects.requireNonNull(workspaceId, "workspaceId");
        }
    }

    /** 그 사용자가 읽을 수 있는 프로젝트 전부(보관 포함, 순서 없음) — 한 문장. 결과를 캐시하지 않는다(역할 변경이 바로 반영된다). */
    @Transactional(readOnly = true)
    public List<ProjectScope> accessibleProjects(UUID userId) {
        return projects.accessibleScope(userId).stream()
                .map(row -> new ProjectScope(row.projectId(), row.workspaceId(), row.archivedAt() != null))
                .toList();
    }
}
