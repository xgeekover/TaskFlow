package com.taskflow.attachment.application;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

/**
 * 업로드 요청의 multipart 모양 — 계약 {@code AttachmentUploadForm}({@code required: [file]}, {@code additionalProperties: false}, "file
 * 파트 1개" — D-025). 두 업로드 오퍼레이션(Task 첨부 — attachment, 댓글 첨부 — collaboration)의 presentation 이 같은 규칙으로 판정하게
 * 여기 둔다(웹 타입 없이 파일 파트 이름만 받는다).
 *
 * <p>판정하는 것은 <b>파일 파트</b>(파일명이 있는 파트)뿐이다: 텍스트 파트는 서블릿 API 에서 쿼리 파라미터와 구별되지 않아(다른 오퍼레이션의
 * 모르는 쿼리 파라미터처럼) 읽지 않고 무시한다 — {@code _csrf} 텍스트 필드도 읽지 않는다(D-012a, CSRF 는 보안 필터가 헤더로만 판정했다).
 */
public final class AttachmentUploadForm {

    /** 파일 파트 이름 — 계약 {@code AttachmentUploadForm.file}. */
    public static final String FILE_PART = "file";

    private AttachmentUploadForm() {
    }

    /**
     * 파일 파트가 {@code file} 하나뿐인지 판정한다 — 아니면 400 {@code VALIDATION_FAILED}: {@code file} 이 없으면 ({@code file},
     * {@code REQUIRED}), 둘 이상이면 ({@code file}, {@code INVALID_FORMAT} — 파일 하나 자리에 여럿), 다른 이름의 파일 파트는
     * ({@code <이름>}, {@code UNKNOWN_FIELD}).
     *
     * @param filePartNames 파일 파트의 이름 — 같은 이름이 여러 번이면 그만큼 반복된다
     */
    public static void requireSingleFile(Collection<String> filePartNames) {
        List<FieldViolation> violations = new ArrayList<>();
        long files = filePartNames.stream().filter(FILE_PART::equals).count();
        if (files == 0) {
            violations.add(new FieldViolation(FILE_PART, FieldErrorCode.REQUIRED, "A file part named 'file' is required."));
        } else if (files > 1) {
            violations.add(new FieldViolation(FILE_PART, FieldErrorCode.INVALID_FORMAT, "Send exactly one file part."));
        }
        for (String unknown : new TreeSet<>(filePartNames.stream().filter(name -> !FILE_PART.equals(name)).toList())) {
            violations.add(new FieldViolation(unknown, FieldErrorCode.UNKNOWN_FIELD, null));
        }
        if (!violations.isEmpty()) {
            throw new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                    violations);
        }
    }
}
