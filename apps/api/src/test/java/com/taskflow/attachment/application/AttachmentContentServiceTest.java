package com.taskflow.attachment.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.taskflow.attachment.application.port.AttachmentRepository;
import com.taskflow.attachment.application.port.FileStorage;
import com.taskflow.attachment.domain.Attachment;
import com.taskflow.attachment.domain.StorageKeys;
import com.taskflow.project.application.ProjectAccess;
import com.taskflow.project.domain.ProjectRole;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.workspace.domain.WorkspaceType;
import java.io.UncheckedIOException;
import java.nio.file.NoSuchFileException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * 미리보기·다운로드 ↔ 삭제의 경쟁 (D-078 — 삭제가 커밋되면 파일을 지운다): 권한 판정을 통과한 뒤 파일을 열기 전에 그 첨부의 삭제가 커밋되고
 * 파일이 지워졌으면 삭제된 첨부와 같은 404 다(판정을 조금 늦게 했으면 받았을 응답 — 500 이 아니다). 첨부가 살아 있는데 파일이 없으면 여전히
 * 500 이다(백업 불일치 등 — ADR-008 §6). 경쟁의 순간은 통합 테스트로 고정할 수 없어 저장소를 가짜로 둔다.
 */
class AttachmentContentServiceTest {

    private static final UUID ACTOR = UUID.fromString("0192f1a0-0000-7000-8000-00000000a101");
    private static final UUID PROJECT = UUID.fromString("0192f1a0-0000-7000-8000-00000000b101");
    private static final UUID TASK = UUID.fromString("0192f1a0-0000-7000-8000-00000000c101");
    private static final UUID ID = UUID.fromString("0192f1a0-0000-7000-8000-00000000d101");

    private final AttachmentReader reader = mock(AttachmentReader.class);
    private final FileStorage storage = mock(FileStorage.class);
    private final AttachmentRepository attachments = mock(AttachmentRepository.class);
    private final AttachmentContentService service = new AttachmentContentService(reader, storage, attachments);
    private final Attachment png = new Attachment(ID, TASK, null, ACTOR, "그림.png", StorageKeys.forAttachment(ID),
            "image/png", 3, new byte[32], null, null, Instant.parse("2026-10-25T02:00:00Z"));

    @BeforeEach
    void theFileIsGone() throws Exception {
        when(reader.locate(ACTOR, ID)).thenReturn(new AttachmentReader.Located(png, new ProjectAccess(PROJECT,
                UUID.fromString("0192f1a0-0000-7000-8000-00000000e101"), WorkspaceType.TEAM, "프로젝트", ACTOR,
                ProjectRole.VIEWER, ProjectRole.VIEWER, false)));
        when(storage.open(png.storageKey())).thenThrow(new NoSuchFileException(png.storageKey()));
    }

    @Test
    void aFileRemovedByADeletionThatCommittedAfterTheCheckAnswersLikeADeletedAttachment() {
        when(attachments.findActive(ID)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.openDownload(ACTOR, ID)).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.RESOURCE_NOT_FOUND));
        assertThatThrownBy(() -> service.openPreview(ACTOR, ID)).isInstanceOfSatisfying(DomainException.class,
                e -> assertThat(e.getMessage()).as("첨부 경로의 404 본문 하나")
                        .isEqualTo(AttachmentErrors.attachmentNotFound().getMessage()));
    }

    @Test
    void aMissingFileOfALiveAttachmentIsStillAServerError() {
        when(attachments.findActive(ID)).thenReturn(Optional.of(png));

        assertThatThrownBy(() -> service.openDownload(ACTOR, ID)).isInstanceOf(UncheckedIOException.class)
                .hasCauseInstanceOf(NoSuchFileException.class);
    }
}
