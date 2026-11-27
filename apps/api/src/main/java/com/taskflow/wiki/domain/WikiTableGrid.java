package com.taskflow.wiki.domain;

/**
 * 표 하나의 한도 판정(FR-355 — ≤ {@value WikiDocumentRules#MAX_TABLE_ROWS} 행·≤ {@value WikiDocumentRules#MAX_TABLE_COLUMNS} 열·
 * ≤ {@value WikiDocumentRules#MAX_TABLE_CELLS} 셀). 열 수는 병합을 반영한 격자 폭이다 — 위 행의 {@code rowspan} 이 차지한 칸을 건너뛰고 셀을
 * 왼쪽부터 놓는다(ProseMirror {@code TableMap} 과 같은 배치). 폭이 상한을 넘는 셀에서 바로 거부하므로 추적 배열은 상한 크기로 충분하다.
 * 행 단위로 쓴다: {@link #startRow} → 셀마다 {@link #addCell} → {@link #endRow}. 순수 Java, 상태가 있다(표 하나에 하나).
 */
public final class WikiTableGrid {

    /** 판정 결과. */
    public enum Breach {
        NONE, TOO_MANY_ROWS, TOO_MANY_COLUMNS, TOO_MANY_CELLS
    }

    /** 열마다 아직 차지된 남은 행 수(지금 행 포함). */
    private final int[] occupied = new int[WikiDocumentRules.MAX_TABLE_COLUMNS];
    private int rows;
    private int cells;
    private int column;

    public Breach startRow() {
        rows++;
        column = 0;
        return rows > WikiDocumentRules.MAX_TABLE_ROWS ? Breach.TOO_MANY_ROWS : Breach.NONE;
    }

    /** 지금 행에 셀 하나를 놓는다. 병합 값은 이미 범위 판정을 지난 것(1 이상). */
    public Breach addCell(int colspan, int rowspan) {
        cells++;
        if (cells > WikiDocumentRules.MAX_TABLE_CELLS) {
            return Breach.TOO_MANY_CELLS;
        }
        while (column < occupied.length && occupied[column] > 0) {
            column++;
        }
        if (column + colspan > occupied.length) {
            return Breach.TOO_MANY_COLUMNS;
        }
        for (int c = column; c < column + colspan; c++) {
            occupied[c] = rowspan;
        }
        column += colspan;
        return Breach.NONE;
    }

    public void endRow() {
        for (int c = 0; c < occupied.length; c++) {
            if (occupied[c] > 0) {
                occupied[c]--;
            }
        }
    }
}
