package com.taskflow.team.presentation.rest;

import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import com.taskflow.shared.presentation.rest.validation.NotBlankText;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.hibernate.validator.constraints.CodePointLength;

/** team 요청 본문 — 계약 스키마와 같은 제약(길이는 코드 포인트). 알 수 없는 속성은 전역 설정이 400 으로 거부한다. */
final class TeamRequests {

    private TeamRequests() {
    }

    /** 계약 {@code CreateTeamRequest} — 이름 필수(공백뿐 불가), 설명은 선택(null 가능). */
    record CreateTeamRequest(
            @NotNull @NotBlankText @CodePointLength(max = 100) String name,
            @CodePointLength(max = 1000) String description) {
    }

    /** 계약 {@code AddTeamMemberRequest}. */
    record AddTeamMemberRequest(@NotNull UUID userId) {
    }

    /**
     * 계약 {@code UpdateTeamRequest} — {@code version} + 바꿀 항목 1개 이상. {@code description: null} 은 설명을 지우고 생략은 그대로
     * 둔다 — 둘을 가르려고 setter 를 쓴다(접근자는 bean getter 이름을 쓰지 않는다 — 위조 속성 바인딩 차단). {@code name} 은 nullable
     * 이 아니라 명시적 null 은 400({@code REQUIRED}).
     */
    static final class UpdateTeamRequest {

        @NotNull
        @Min(0)
        private Long version;

        @NotBlankText
        @CodePointLength(max = 100)
        private String name;
        private boolean nameSent;

        @CodePointLength(max = 1000)
        private String description;
        private boolean descriptionSent;

        public void setVersion(Long version) {
            this.version = version;
        }

        @JsonSetter(nulls = Nulls.FAIL)
        public void setName(String name) {
            this.name = name;
            this.nameSent = true;
        }

        public void setDescription(String description) {
            this.description = description;
            this.descriptionSent = true;
        }

        long version() {
            return version;
        }

        String name() {
            return name;
        }

        String description() {
            return description;
        }

        boolean descriptionChanged() {
            return descriptionSent;
        }

        boolean hasChanges() {
            return nameSent || descriptionSent;
        }
    }
}
