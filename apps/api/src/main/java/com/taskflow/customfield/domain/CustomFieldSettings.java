package com.taskflow.customfield.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 필드 정의의 유형별 <b>표시 힌트</b>(D-021 {@code settings}, 계약 {@code CustomFieldSettings}) — 값 검증·저장 정밀도에는 영향이 없다.
 * 키는 유형마다 정해져 있다: TEXT 는 {@code multiline}(항상 true/false), NUMBER 는 {@code decimalPlaces}(0~9 또는 null = 입력값
 * 그대로), 그 밖의 유형은 키가 없다. 해당 유형이 아닌 키는 응답에서 항상 null 이다.
 *
 * @param multiline     TEXT 전용 — TEXT 면 non-null, 그 밖에는 null
 * @param decimalPlaces NUMBER 전용 — 0~9 또는 null. NUMBER 가 아니면 null
 */
public record CustomFieldSettings(Boolean multiline, Integer decimalPlaces) {

    public static final int MAX_DECIMAL_PLACES = 9;

    /** 설정 키 — 계약 이름과 소속 유형. */
    public enum Key {
        MULTILINE("multiline", CustomFieldType.TEXT),
        DECIMAL_PLACES("decimalPlaces", CustomFieldType.NUMBER);

        private final String jsonName;
        private final CustomFieldType owner;

        Key(String jsonName, CustomFieldType owner) {
            this.jsonName = jsonName;
            this.owner = owner;
        }

        /** 계약 속성 이름({@code settings.<이름>}). */
        public String jsonName() {
            return jsonName;
        }

        public boolean belongsTo(CustomFieldType type) {
            return owner == type;
        }
    }

    public CustomFieldSettings {
        if (decimalPlaces != null && (decimalPlaces < 0 || decimalPlaces > MAX_DECIMAL_PLACES)) {
            throw new IllegalArgumentException("decimalPlaces 는 0~9: " + decimalPlaces);
        }
    }

    /** 생성 때 설정을 보내지 않은 필드의 값 — TEXT 는 한 줄({@code multiline=false}), 그 밖에는 키 없음. */
    public static CustomFieldSettings defaultsFor(CustomFieldType type) {
        Objects.requireNonNull(type, "type");
        return type == CustomFieldType.TEXT ? new CustomFieldSettings(false, null) : new CustomFieldSettings(null, null);
    }

    /**
     * 보낸 설정 키(부분 변경). 생성은 기본값 위에, 수정은 저장된 값 위에 얹는다 — 보내지 않은 키는 그대로다. {@code multiline} 은 null 을
     * 받지 않는다(요청 스키마 {@code boolean}), {@code decimalPlaces} 의 null 은 "입력값 그대로"로 되돌린다.
     */
    public record Patch(boolean multilineSent, Boolean multiline, boolean decimalPlacesSent, Integer decimalPlaces) {

        public static final Patch NONE = new Patch(false, null, false, null);

        public Patch {
            if (multilineSent && multiline == null) {
                throw new IllegalArgumentException("multiline 은 null 일 수 없다");
            }
            if (!multilineSent && multiline != null || !decimalPlacesSent && decimalPlaces != null) {
                throw new IllegalArgumentException("보내지 않은 키에 값이 있다");
            }
        }

        public boolean empty() {
            return !multilineSent && !decimalPlacesSent;
        }

        /** 이 유형에 속하지 않는데 보낸 키(계약 순서) — 생성이면 400, 수정이면 422 {@code CUSTOM_FIELD_TYPE_MISMATCH}(D-048 A-16). */
        public List<Key> keysNotAllowedFor(CustomFieldType type) {
            List<Key> keys = new ArrayList<>();
            if (multilineSent && !Key.MULTILINE.belongsTo(type)) {
                keys.add(Key.MULTILINE);
            }
            if (decimalPlacesSent && !Key.DECIMAL_PLACES.belongsTo(type)) {
                keys.add(Key.DECIMAL_PLACES);
            }
            return keys;
        }

        /** {@code base} 위에 보낸 키를 얹는다 — 유형에 맞는 키만 보냈는지는 호출자가 먼저 확인했다. */
        public CustomFieldSettings applyTo(CustomFieldSettings base) {
            return new CustomFieldSettings(multilineSent ? multiline : base.multiline(),
                    decimalPlacesSent ? decimalPlaces : base.decimalPlaces());
        }
    }
}
