-- =============================================================================
-- TaskFlow — 대표 규모 시드 확인 (representative-seed.sql 뒤에, 같은 DB 에서)
--
-- 표마다 행 수와 CHECKSUM TABLE 을 낸다. 같은 @seed_today 로 두 DB 에 적재하면 두 결과가 같아야 한다(결정성 — NFR-121
-- "시드 스크립트로 재현 가능"). flyway_schema_history 는 적용 시각이 들어 있어 빼고, 나머지 36개 표를 모두 본다(시드가 넣지
-- 않는 표는 0행·검사합 0). 앱을 띄워 쓰기 시작하면(로그인 세션·마감 작업의 알림 등) 값이 바뀐다 — 적재 직후에 잰다.
-- =============================================================================

SELECT 'users' AS table_name, COUNT(*) AS row_count FROM users
UNION ALL SELECT 'password_reset_tokens', COUNT(*) FROM password_reset_tokens
UNION ALL SELECT 'SPRING_SESSION', COUNT(*) FROM SPRING_SESSION
UNION ALL SELECT 'SPRING_SESSION_ATTRIBUTES', COUNT(*) FROM SPRING_SESSION_ATTRIBUTES
UNION ALL SELECT 'audit_logs', COUNT(*) FROM audit_logs
UNION ALL SELECT 'workspaces', COUNT(*) FROM workspaces
UNION ALL SELECT 'workspace_members', COUNT(*) FROM workspace_members
UNION ALL SELECT 'teams', COUNT(*) FROM teams
UNION ALL SELECT 'team_members', COUNT(*) FROM team_members
UNION ALL SELECT 'projects', COUNT(*) FROM projects
UNION ALL SELECT 'project_members', COUNT(*) FROM project_members
UNION ALL SELECT 'project_settings', COUNT(*) FROM project_settings
UNION ALL SELECT 'project_views', COUNT(*) FROM project_views
UNION ALL SELECT 'workflow_statuses', COUNT(*) FROM workflow_statuses
UNION ALL SELECT 'workflow_transitions', COUNT(*) FROM workflow_transitions
UNION ALL SELECT 'tasks', COUNT(*) FROM tasks
UNION ALL SELECT 'task_participants', COUNT(*) FROM task_participants
UNION ALL SELECT 'task_dependencies', COUNT(*) FROM task_dependencies
UNION ALL SELECT 'task_activities', COUNT(*) FROM task_activities
UNION ALL SELECT 'custom_field_definitions', COUNT(*) FROM custom_field_definitions
UNION ALL SELECT 'custom_field_options', COUNT(*) FROM custom_field_options
UNION ALL SELECT 'task_field_text_values', COUNT(*) FROM task_field_text_values
UNION ALL SELECT 'task_field_number_values', COUNT(*) FROM task_field_number_values
UNION ALL SELECT 'task_field_date_values', COUNT(*) FROM task_field_date_values
UNION ALL SELECT 'task_field_datetime_values', COUNT(*) FROM task_field_datetime_values
UNION ALL SELECT 'task_field_boolean_values', COUNT(*) FROM task_field_boolean_values
UNION ALL SELECT 'task_field_option_values', COUNT(*) FROM task_field_option_values
UNION ALL SELECT 'task_field_multi_option_values', COUNT(*) FROM task_field_multi_option_values
UNION ALL SELECT 'task_field_user_values', COUNT(*) FROM task_field_user_values
UNION ALL SELECT 'milestones', COUNT(*) FROM milestones
UNION ALL SELECT 'milestone_tasks', COUNT(*) FROM milestone_tasks
UNION ALL SELECT 'task_comments', COUNT(*) FROM task_comments
UNION ALL SELECT 'attachments', COUNT(*) FROM attachments
UNION ALL SELECT 'notifications', COUNT(*) FROM notifications
UNION ALL SELECT 'wiki_pages', COUNT(*) FROM wiki_pages
UNION ALL SELECT 'wiki_files', COUNT(*) FROM wiki_files;

CHECKSUM TABLE users, password_reset_tokens, SPRING_SESSION, SPRING_SESSION_ATTRIBUTES, audit_logs, workspaces,
               workspace_members, teams, team_members, projects, project_members, project_settings, project_views,
               workflow_statuses, workflow_transitions, tasks, task_participants, task_dependencies, task_activities,
               custom_field_definitions, custom_field_options, task_field_text_values, task_field_number_values,
               task_field_date_values, task_field_datetime_values, task_field_boolean_values, task_field_option_values,
               task_field_multi_option_values, task_field_user_values, milestones, milestone_tasks, task_comments,
               attachments, notifications, wiki_pages, wiki_files;
