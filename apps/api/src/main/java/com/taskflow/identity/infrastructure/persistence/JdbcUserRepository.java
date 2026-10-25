package com.taskflow.identity.infrastructure.persistence;

import com.taskflow.identity.application.port.UserRepository;
import com.taskflow.identity.domain.Language;
import com.taskflow.identity.domain.User;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.infrastructure.persistence.JdbcValues;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** {@code users} JDBC 어댑터 (스키마 명세 §2.1). 제약 위반은 제약 이름으로 도메인 예외로 바꾼다(overview §7.3 L4). */
@Repository
public class JdbcUserRepository implements UserRepository {

    static final String EMAIL_UNIQUE_CONSTRAINT = "uq_users__email";

    private static final String COLUMNS =
            "id, email, password_hash, display_name, locale, time_zone, version, created_at, updated_at";

    private final JdbcClient jdbc;

    public JdbcUserRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(User user) {
        try {
            jdbc.sql("""
                    INSERT INTO users (id, email, password_hash, display_name, locale, time_zone, version, created_at,
                                       updated_at)
                    VALUES (:id, :email, :passwordHash, :displayName, :locale, :timeZone, :version, :createdAt,
                            :updatedAt)
                    """)
                    .param("id", user.id())
                    .param("email", user.email())
                    .param("passwordHash", user.passwordHash())
                    .param("displayName", user.displayName())
                    .param("locale", user.language().code())
                    .param("timeZone", user.timeZone())
                    .param("version", user.version())
                    .param("createdAt", JdbcValues.utc(user.createdAt()))
                    .param("updatedAt", JdbcValues.utc(user.updatedAt()))
                    .update();
        } catch (DataIntegrityViolationException e) {
            // 동시 가입 경쟁 — 미리 본 중복 검사를 지나친 두 번째 요청. 메시지에 이메일이 들어 있으므로 원인을 남기지 않는다.
            if (violates(e, EMAIL_UNIQUE_CONSTRAINT)) {
                throw new DomainException(ErrorCode.EMAIL_ALREADY_REGISTERED,
                        ErrorCode.EMAIL_ALREADY_REGISTERED.defaultDetail());
            }
            throw e;
        }
    }

    @Override
    public Optional<User> findById(UUID id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE id = :id")
                .param("id", id)
                .query(JdbcUserRepository::map)
                .optional();
    }

    @Override
    public Optional<User> findByEmail(String normalizedEmail) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE email = :email")
                .param("email", normalizedEmail)
                .query(JdbcUserRepository::map)
                .optional();
    }

    @Override
    public boolean existsByEmail(String normalizedEmail) {
        return jdbc.sql("SELECT COUNT(*) FROM users WHERE email = :email")
                .param("email", normalizedEmail)
                .query(Long.class)
                .single() > 0;
    }

    @Override
    public OptionalLong findVersion(UUID id) {
        return jdbc.sql("SELECT version FROM users WHERE id = :id")
                .param("id", id)
                .query(Long.class)
                .optional()
                .map(OptionalLong::of)
                .orElse(OptionalLong.empty());
    }

    @Override
    public boolean lockById(UUID id) {
        return jdbc.sql("SELECT id FROM users WHERE id = :id FOR UPDATE")
                .param("id", id)
                .query((rs, rowNum) -> JdbcValues.getUuid(rs, "id"))
                .optional()
                .isPresent();
    }

    @Override
    public boolean updateProfile(User user, long expectedVersion) {
        return jdbc.sql("""
                UPDATE users
                   SET display_name = :displayName, locale = :locale, time_zone = :timeZone,
                       version = version + 1, updated_at = :updatedAt
                 WHERE id = :id AND version = :version
                """)
                .param("displayName", user.displayName())
                .param("locale", user.language().code())
                .param("timeZone", user.timeZone())
                .param("updatedAt", JdbcValues.utc(user.updatedAt()))
                .param("id", user.id())
                .param("version", expectedVersion)
                .update() == 1;
    }

    @Override
    public void updatePasswordHash(UUID id, String passwordHash, Instant updatedAt) {
        jdbc.sql("UPDATE users SET password_hash = :passwordHash, updated_at = :updatedAt WHERE id = :id")
                .param("passwordHash", passwordHash)
                .param("updatedAt", JdbcValues.utc(updatedAt))
                .param("id", id)
                .update();
    }

    private static User map(ResultSet rs, int rowNum) throws SQLException {
        String locale = rs.getString("locale");
        return new User(JdbcValues.getUuid(rs, "id"), rs.getString("email"), rs.getString("password_hash"),
                rs.getString("display_name"),
                Language.fromCode(locale).orElseThrow(() -> new IllegalStateException("알 수 없는 locale: " + locale)),
                rs.getString("time_zone"), rs.getLong("version"), JdbcValues.getInstant(rs, "created_at"),
                JdbcValues.getInstant(rs, "updated_at"));
    }

    /** 위반한 제약 이름이 원인 메시지에 있는가(MariaDB 1062: "Duplicate entry '…' for key 'uq_…'"). */
    static boolean violates(DataIntegrityViolationException e, String constraint) {
        String message = e.getMostSpecificCause().getMessage();
        return message != null && message.contains(constraint);
    }
}
