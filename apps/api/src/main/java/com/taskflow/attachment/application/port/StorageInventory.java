package com.taskflow.attachment.application.port;

import java.io.IOException;
import java.time.Instant;

/**
 * 첨부 저장소 둘러보기·정리 — 고아 파일 정리(P8-T22, D-076·D-078·D-079)만 쓰는 파일 경계 포트. 어댑터는 {@link FileStorage} 와 같은 로컬
 * 파일 시스템 저장소({@code attachment.infrastructure.storage.LocalFileStorage})다.
 *
 * <p>안전 규칙(어댑터가 지킨다):
 * <ul>
 *   <li>심볼릭 링크를 <b>따라가지 않는다</b> — 링크 파일·링크 디렉터리는 열지도 지우지도 않고 "건너뜀"으로만 센다.</li>
 *   <li>저장소가 만들 수 있는 이름만 알린다 — 저장 위치는 저장 키 형식의 상대 경로, 임시 영역은 업로드 임시 파일 이름. 그 밖의 항목
 *       (일반 파일이 아닌 것·모르는 이름·읽지 못한 항목)은 이름 없이 {@link Visitor#skipped()} 로만 센다(로그에 이름이 나가지 않게).</li>
 *   <li>{@link #removeIfOlder} 는 지우기 직전에 다시 본다: 이름 형식, 경로가 저장소 루트 안인지, 상위 디렉터리의 실제 경로가 그 경로
 *       그대로인지(중간에 링크 없음), 아직 일반 파일인지(링크 아님), 아직 기준 시각보다 오래됐는지.</li>
 * </ul>
 * 단일 인스턴스 가정(Phase 8 은 API 하나) — 같은 저장소를 두 인스턴스가 정리하면 서로 경쟁한다(지원하지 않는다).
 */
public interface StorageInventory {

    /** 항목의 자리. */
    enum Area {
        /** 저장 위치 {@code <root>/<storageKey>} — {@link Entry#name()} 은 저장 키. */
        STORED,
        /** 임시 영역 {@code <root>/.staging} — {@link Entry#name()} 은 임시 파일 이름. */
        STAGING
    }

    /**
     * 둘러보기가 찾은 일반 파일 하나(링크를 따라가지 않고 읽은 속성).
     *
     * @param area         자리
     * @param name         저장 키({@link Area#STORED} — 형식을 확인한 값) 또는 임시 파일 이름({@link Area#STAGING})
     * @param lastModified 마지막 수정 시각(파일 시스템 시계)
     */
    record Entry(Area area, String name, Instant lastModified) {
    }

    /** 둘러보기 콜백. */
    interface Visitor {

        /** 저장소가 만들 수 있는 이름의 일반 파일. */
        void file(Entry entry);

        /** 정리 대상이 될 수 없는 항목(링크·일반 파일이 아닌 것·모르는 이름·읽지 못한 항목) — 이름은 넘기지 않는다. */
        void skipped();

        /**
         * 저장소 루트 자체를 읽지 못했다(없음·권한·디렉터리가 아님 — 마운트가 빠졌거나 지워졌다). 이때 어댑터는 이 한 번만 부르고 다른 항목은
         * 알리지 않는다(임시 영역도 보지 않는다) — 경로는 넘기지 않는다. 빈 저장소와 구별된다(P8-FIX-B8, T22 리뷰 R4).
         */
        void rootUnreadable();
    }

    /** {@link #removeIfOlder} 의 결과. */
    enum Removal {
        /** 지웠다. */
        DELETED,
        /** 이미 없다. */
        GONE,
        /** 그 사이 바뀌었다(기준 시각 이후 수정) — 남긴다. */
        CHANGED,
        /** 지우지 않는다 — 형식이 아닌 이름·루트 밖·중간 링크·일반 파일이 아님. */
        REFUSED
    }

    /**
     * 저장 위치와 임시 영역을 둘러본다(링크를 따라가지 않는다). 루트를 읽지 못하면 {@link Visitor#rootUnreadable()} 하나로 끝난다(예외 아님).
     * 콜백의 런타임 예외는 그대로 던진다.
     *
     * @throws IOException 루트 아래에서 둘러보기가 흡수하지 못한 입출력 오류(예: 임시 영역 목록을 읽지 못함)
     */
    void scan(Visitor visitor) throws IOException;

    /**
     * 그 항목을 지운다 — 지우기 직전에 다시 확인한 결과 아직 그 자리의 일반 파일이고 {@code cutoff} 보다 <b>전에</b> 수정됐을 때만.
     *
     * @throws IOException 지우기가 실패했다(권한 등)
     */
    Removal removeIfOlder(Entry entry, Instant cutoff) throws IOException;
}
