package com.taskflow.wiki.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.taskflow.shared.domain.DomainException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** 위키 페이지 값 — 생성자 불변식 = V10 CHECK (ADR-013 §3.2, 스키마 명세 §2.35) — 순수 Java 단위 테스트. */
class WikiPageTest {

    private static final Instant NOW = Instant.parse("2026-11-24T00:00:00Z");
    private static final Instant LATER = Instant.parse("2026-11-24T01:00:00Z");
    private static final UUID WORKSPACE = UUID.fromString("01a19400-0000-7000-8000-000000000001");
    private static final UUID OWNER = UUID.fromString("01a19400-0000-7000-8000-000000000002");
    private static final UUID MEMBER = UUID.fromString("01a19400-0000-7000-8000-000000000003");

    private static WikiPage page(UUID parent, String title, Instant deletedAt, UUID deletedBy, UUID trashRoot) {
        UUID id = UUID.randomUUID();
        return new WikiPage(id, WORKSPACE, parent, 0, title, OWNER, NOW, OWNER, NOW, 0, deletedAt, deletedBy, trashRoot);
    }

    @Test
    void aNewPageIsLiveAtVersionZeroWithTheNormalizedTitle() {
        UUID id = UUID.randomUUID();
        WikiPage page = WikiPage.create(id, WORKSPACE, null, 3, "  회의록　", OWNER, NOW);
        assertThat(page.title()).isEqualTo("회의록");
        assertThat(page.version()).isZero();
        assertThat(page.position()).isEqualTo(3);
        assertThat(page.isRoot()).isTrue();
        assertThat(page.trashed()).isFalse();
        assertThat(page.isTrashRoot()).isFalse();
        assertThat(page.createdBy()).isEqualTo(page.updatedBy()).isEqualTo(OWNER);
        assertThat(page.createdAt()).isEqualTo(page.updatedAt()).isEqualTo(NOW);
    }

    @Test
    void createAndRenameRejectInvalidTitles() {
        assertThatThrownBy(() -> WikiPage.create(UUID.randomUUID(), WORKSPACE, null, 0, " 　 ", OWNER, NOW))
                .isInstanceOf(DomainException.class);
        assertThatThrownBy(() -> WikiPage.create(UUID.randomUUID(), WORKSPACE, null, 0, "x".repeat(201), OWNER, NOW))
                .isInstanceOf(DomainException.class);
        WikiPage page = WikiPage.create(UUID.randomUUID(), WORKSPACE, null, 0, "설계", OWNER, NOW);
        assertThatThrownBy(() -> page.rename("줄\n바꿈", MEMBER, LATER)).isInstanceOf(DomainException.class);
    }

    @Test
    void renameKeepsTheCreatorAndRecordsTheEditor() {
        WikiPage page = WikiPage.create(UUID.randomUUID(), WORKSPACE, null, 0, "설계", OWNER, NOW);
        WikiPage renamed = page.rename(" 설계 v2 ", MEMBER, LATER);
        assertThat(renamed.title()).isEqualTo("설계 v2");
        assertThat(renamed.createdBy()).isEqualTo(OWNER);
        assertThat(renamed.createdAt()).isEqualTo(NOW);
        assertThat(renamed.updatedBy()).isEqualTo(MEMBER);
        assertThat(renamed.updatedAt()).isEqualTo(LATER);
        assertThat(renamed.version()).as("version 은 저장소의 조건부 UPDATE 가 올린다").isEqualTo(page.version());
    }

    @Test
    void invariantsMatchTheV10Checks() {
        UUID id = UUID.randomUUID();
        assertThatThrownBy(() -> new WikiPage(id, WORKSPACE, id, 0, "t", OWNER, NOW, OWNER, NOW, 0, null, null, null))
                .as("ck_wiki_pages__not_own_parent").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WikiPage(id, WORKSPACE, null, -1, "t", OWNER, NOW, OWNER, NOW, 0, null, null, null))
                .as("ck_wiki_pages__position_not_negative").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page(null, "   ", null, null, null)).as("ck_wiki_pages__title_not_blank").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page(null, "가".repeat(201), null, null, null)).as("VARCHAR(200)").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new WikiPage(id, WORKSPACE, null, 0, "t", OWNER, NOW, OWNER, NOW, -1, null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page(null, null, null, null, null)).isInstanceOf(NullPointerException.class);
        assertThatCode(() -> page(null, "　", null, null, null)).as("저장된 행은 읽힌다 — DB CHECK 는 ASCII 공백만 본다")
                .doesNotThrowAnyException();
    }

    @Test
    void trashColumnsAreSetTogether() {
        UUID root = UUID.randomUUID();
        assertThatThrownBy(() -> page(null, "t", NOW, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page(null, "t", NOW, OWNER, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page(null, "t", null, OWNER, root)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> page(null, "t", null, null, root)).isInstanceOf(IllegalArgumentException.class);

        WikiPage member = page(root, "t", NOW, OWNER, root);
        assertThat(member.trashed()).isTrue();
        assertThat(member.isTrashRoot()).isFalse();
        WikiPage bundleRoot = new WikiPage(root, WORKSPACE, null, 0, "t", OWNER, NOW, OWNER, NOW, 0, NOW, OWNER, root);
        assertThat(bundleRoot.isTrashRoot()).isTrue();
    }

    @Test
    void toStringDoesNotLeakTheTitle() {
        WikiPage page = WikiPage.create(UUID.randomUUID(), WORKSPACE, null, 0, "비밀 계획", OWNER, NOW);
        assertThat(page.toString()).doesNotContain("비밀").contains("5 code points");
    }
}
