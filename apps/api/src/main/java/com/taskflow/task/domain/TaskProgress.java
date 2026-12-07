package com.taskflow.task.domain;

/**
 * 요약 Task 의 진척(계약 {@code TaskProgress} — D-129): 보관되지 않은 잎 자손 가운데 CANCELLED 카테고리를 뺀 수({@code total})와 그중 DONE
 * 카테고리 수({@code done}). 날짜·기간 가중 없음. 잎은 진척이 없고(null), 잎이 모두 CANCELLED 인 요약은 {@code {0, 0}} 이다. 읽을 때 계산하고
 * 저장하지 않는다 — 계산은 {@link TaskTree}.
 */
public record TaskProgress(int done, int total) {

    public TaskProgress {
        if (done < 0 || total < done) {
            throw new IllegalArgumentException("0 ≤ done ≤ total: " + done + "/" + total);
        }
    }
}
