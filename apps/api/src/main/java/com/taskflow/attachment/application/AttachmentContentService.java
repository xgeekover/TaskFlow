package com.taskflow.attachment.application;

import com.taskflow.attachment.application.AttachmentViews.AttachmentContent;
import com.taskflow.attachment.application.port.FileStorage;
import com.taskflow.attachment.application.port.FileStorage.StoredFile;
import com.taskflow.attachment.domain.Attachment;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;
import org.springframework.stereotype.Service;

/**
 * 첨부 미리보기·다운로드 (계약 {@code previewAttachment}·{@code downloadAttachment}, D-025, ADR-008 §3.5). 권한을 <b>매 요청</b>
 * 검사한다(소속 프로젝트 읽기 — VIEWER 포함, 보관된 Task 의 첨부도 — FR-229). 판정 순서: 404(없음·삭제됨·읽을 수 없음) → (미리보기)
 * 422 {@code PREVIEW_NOT_SUPPORTED} — 읽을 수 없으면 형식과 관계없이 404 다(TS-10: 비구성원의 PDF 미리보기가 422 면 존재가 드러난다).
 *
 * <p>권한 판정은 짧은 읽기 트랜잭션이고, 파일은 그 뒤 트랜잭션 밖에서 연다 — 바이트 전송 동안 DB 커넥션을 쥐지 않는다. 스트림은
 * presentation 이 응답을 다 쓰고 닫는다(파일 전체를 메모리에 올리지 않는다).
 */
@Service
public class AttachmentContentService {

    private final AttachmentReader reader;
    private final FileStorage storage;

    AttachmentContentService(AttachmentReader reader, FileStorage storage) {
        this.reader = reader;
        this.storage = storage;
    }

    /** 래스터 이미지(PNG·JPEG·GIF·WebP)만 — 그 외 422. */
    public AttachmentContent openPreview(UUID actorId, UUID attachmentId) {
        Attachment attachment = reader.locate(actorId, attachmentId).attachment();
        if (!attachment.previewable()) {
            throw AttachmentErrors.previewNotSupported();
        }
        return open(attachment);
    }

    /** 모든 형식. */
    public AttachmentContent openDownload(UUID actorId, UUID attachmentId) {
        return open(reader.locate(actorId, attachmentId).attachment());
    }

    private AttachmentContent open(Attachment attachment) {
        StoredFile stored;
        try {
            stored = storage.open(attachment.storageKey());
        } catch (IOException e) {
            // 메타데이터는 있는데 파일이 없다(백업 불일치 등 — ADR-008 §6) → 500. 키만 남긴다(파일명·내용은 로그에 남기지 않는다).
            throw new UncheckedIOException("첨부 " + attachment.id() + " 의 파일을 열지 못했다", e);
        }
        if (stored.size() != attachment.sizeBytes()) {
            try {
                stored.content().close();
            } catch (IOException ignored) {
                // 이미 실패를 알리는 중이다
            }
            throw new IllegalStateException("첨부 " + attachment.id() + " 의 저장된 크기가 메타데이터와 다르다");
        }
        return new AttachmentContent(attachment.id(), attachment.fileName(), attachment.contentType(),
                attachment.sizeBytes(), stored.content());
    }
}
