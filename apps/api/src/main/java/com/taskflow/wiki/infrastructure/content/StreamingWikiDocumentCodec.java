package com.taskflow.wiki.infrastructure.content;

import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.wiki.application.port.WikiDocumentCodec;
import com.taskflow.wiki.domain.WikiDocumentRules;
import com.taskflow.wiki.domain.WikiMarkType;
import com.taskflow.wiki.domain.WikiNodeType;
import com.taskflow.wiki.domain.WikiTableGrid;
import com.taskflow.wiki.domain.WikiValueCheck;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.core.exc.StreamReadException;
import tools.jackson.core.json.JsonFactory;

/**
 * 위키 본문의 스트리밍 판독·검증·정규형 복사 (ADR-013 §3.5·§3.6, D-124, NFR-W04 — 카드 W6). <b>전체 JSON 트리를 만들지 않는다</b> — 위키 전용
 * {@link JsonFactory} 의 스트리밍 파서로 토큰을 하나씩 읽으며 허용 목록({@link WikiNodeType}·{@link WikiMarkType}·{@link WikiDocumentRules})·
 * href/src 규칙({@code WikiLinkPolicy})·개수(노드·표 — {@link WikiTableGrid})를 보고, 지난 것만 정규형 버퍼로 옮긴다. 요청당 메모리는 문서 크기에
 * 비례한다(databind 의 {@code JsonNode}·{@code ObjectMapper} 를 쓰지 않는다 — 단위 테스트가 의존성으로 확인한다).
 *
 * <p><b>위키 전용 {@link JsonFactory}</b>(전역 MVC 상한 — 2 MiB·문자열 64 Ki·깊이 32·토큰 20,000 — 을 쓰지 않는다, ADR-013 §3.6):
 * {@code STRICT_DUPLICATE_DETECTION}(중복 키 — {@code doc} 안이면 400 {@code VALIDATION_FAILED} {@code DUPLICATE}, 감싼 객체면 전역과 같은 400
 * {@code MALFORMED_REQUEST}) · 중첩 상한 {@value #MAX_JSON_NESTING_DEPTH}(Jackson 은 최상위 객체를 1 로 센다 — 감싼 객체 1 + 노드 깊이 32 × 2 +
 * 마크 배열·마크 객체·마크 {@code attrs} 3, 테스트가 경계를 고정) · 문서·문자열·토큰 상한 = 요청 본문 상한(값 하나가 본문보다 길 수 없다).
 * 중첩 상한은 바깥 울타리다 — 노드 깊이는 검증기가 따로 세어 33 을 400 {@code VALIDATION_FAILED} 로 거부한다.
 *
 * <p><b>키 순서</b>: 노드·마크 객체의 <b>첫 키는 {@code type}</b> 이어야 한다(아니면 {@code …type} {@code REQUIRED}) — 스트리밍으로 자식을 부모
 * 유형에 비추어 보려면 유형이 먼저다. ProseMirror·TipTap 의 {@code toJSON()} 은 늘 {@code type} 을 먼저 쓴다(W10 이 직렬화 픽스처로 확인). 나머지
 * 키는 어떤 순서든 받는다.
 *
 * <p><b>정규형</b>: 공백 없음 · 노드 키 순서 {@code type}·{@code attrs}·{@code content}·{@code marks}·{@code text}, 마크 키 {@code type}·
 * {@code attrs} · {@code attrs} 안은 허용 목록 표의 순서, 받은 키만(선택 속성을 채우지 않는다 — 값을 고치지 않는다) · 빈 {@code content}·
 * {@code marks} 배열은 쓰지 않는다(ProseMirror 의 {@code toJSON()} 과 같다 — 의미가 같다) · 마크 순서는 받은 그대로 · 문자열은 RFC 8259
 * 최소 이스케이프({@code "}·{@code \}·제어 문자). 정규형 {@code doc} 이 {@value WikiDocumentRules#MAX_CANONICAL_DOC_BYTES} UTF-8 바이트를 넘으면
 * 413(저장 CHECK 는 마지막 방어선).
 *
 * <p>위반은 처음 하나에서 멈추고 400 {@code VALIDATION_FAILED} 의 필드 하나로 알린다(경로 예 {@code doc.content[3].attrs.level}). 알 수 없는 키는
 * 그 키 이름을 경로에 싣지 않는다(받은 값을 응답에 되돌리지 않는다 — 경로는 그 객체까지).
 */
@Component
public class StreamingWikiDocumentCodec implements WikiDocumentCodec {

    /** 요청 본문 전체의 상한(1 MiB) — 표현 계층이 이미 이만큼만 읽는다. 파서의 문서·문자열·토큰 상한에도 쓴다. */
    static final int MAX_INPUT_BYTES = 1_048_576;

    /** JSON 중첩 상한 — ADR-013 §3.5 의 67(Jackson 3.1 이 최상위 객체를 1 로 세는 방식에 맞는다 — 단위 테스트가 경계 고정). */
    static final int MAX_JSON_NESTING_DEPTH = 67;

    private static final Logger log = LoggerFactory.getLogger(StreamingWikiDocumentCodec.class);
    private static final Pattern REPORTABLE_KEY = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,31}");
    private static final Object ABSENT = new Object();
    private static final Path VERSION = Path.ROOT.key("version");
    private static final Object NOT_SCALAR_NUMBER = Double.valueOf(Double.NaN);

    private final JsonFactory factory;
    private final int maxCanonicalBytes;

    public StreamingWikiDocumentCodec() {
        this(WikiDocumentRules.MAX_CANONICAL_DOC_BYTES);
    }

    /** 테스트용 — 정규형 재측정 상한을 줄여 413 경로를 시험한다. */
    StreamingWikiDocumentCodec(int maxCanonicalBytes) {
        this.factory = wikiJsonFactory();
        this.maxCanonicalBytes = maxCanonicalBytes;
    }

    /** 위키 전용 팩토리 — 전역 JsonMapper 의 팩토리와 따로다. */
    static JsonFactory wikiJsonFactory() {
        return JsonFactory.builder()
                .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                .streamReadConstraints(StreamReadConstraints.builder()
                        .maxNestingDepth(MAX_JSON_NESTING_DEPTH)
                        .maxDocumentLength(MAX_INPUT_BYTES)
                        .maxStringLength(MAX_INPUT_BYTES)
                        .maxTokenCount(MAX_INPUT_BYTES)
                        .build())
                .build();
    }

    @Override
    public ParsedContent parseRequest(byte[] body) {
        try (JsonParser parser = factory.createParser(ObjectReadContext.empty(), body)) {
            return readRequest(parser, body.length);
        } catch (DomainException e) {
            throw e;
        } catch (JacksonException e) {
            throw malformed();
        }
    }

    @Override
    public Set<UUID> referencedFileIds(String storedDoc) {
        try (JsonParser parser = factory.createParser(ObjectReadContext.empty(), storedDoc)) {
            Walk walk = new Walk();
            if (next(parser, Path.DOC) != JsonToken.START_OBJECT) {
                return Set.of();
            }
            node(parser, Path.DOC, 1, null, false, walk, new StringBuilder(storedDoc.length()));
            return walk.fileIds;
        } catch (DomainException | JacksonException e) {
            log.warn("Stored wiki content does not pass the current allowlist ({}); all file references count as new",
                    e.getClass().getSimpleName());
            return Set.of();
        }
    }

    private ParsedContent readRequest(JsonParser parser, int sizeHint) {
        if (next(parser, Path.ROOT) != JsonToken.START_OBJECT) {
            throw malformed();
        }
        Walk walk = new Walk();
        Long version = null;
        String doc = null;
        JsonToken token;
        while ((token = next(parser, Path.ROOT)) == JsonToken.PROPERTY_NAME) {
            String key = parser.currentName();
            switch (key) {
                case "version" -> version = version(parser, next(parser, Path.ROOT));
                case "doc" -> {
                    JsonToken value = next(parser, Path.ROOT);
                    if (value == JsonToken.VALUE_NULL) {
                        throw invalid(Path.DOC, FieldErrorCode.REQUIRED, "doc is required.");
                    }
                    if (value != JsonToken.START_OBJECT) {
                        throw invalid(Path.DOC, FieldErrorCode.INVALID_FORMAT, "doc must be an object.");
                    }
                    StringBuilder out = new StringBuilder(sizeHint);
                    node(parser, Path.DOC, 1, null, false, walk, out);
                    doc = out.toString();
                }
                default -> throw unknownKey(Path.ROOT, key);
            }
        }
        if (token != JsonToken.END_OBJECT || next(parser, Path.ROOT) != null) {
            throw malformed();
        }
        if (version == null) {
            throw invalid(VERSION, FieldErrorCode.REQUIRED, "version is required.");
        }
        if (doc == null) {
            throw invalid(Path.DOC, FieldErrorCode.REQUIRED, "doc is required.");
        }
        if (utf8Length(doc) > maxCanonicalBytes) {
            throw new DomainException(ErrorCode.PAYLOAD_TOO_LARGE, "The canonical wiki document exceeds 1,048,576 bytes.");
        }
        return new ParsedContent(version, doc, walk.fileIds);
    }

    private static long version(JsonParser parser, JsonToken token) {
        if (token == JsonToken.VALUE_NULL) {
            throw invalid(VERSION, FieldErrorCode.REQUIRED, "version is required.");
        }
        if (token != JsonToken.VALUE_NUMBER_INT) {
            throw invalid(VERSION, FieldErrorCode.INVALID_FORMAT, "version must be an integer.");
        }
        JsonParser.NumberType type = parser.getNumberType();
        if (type == JsonParser.NumberType.BIG_INTEGER || parser.getLongValue() < 0) {
            throw invalid(VERSION, FieldErrorCode.OUT_OF_RANGE, "version must be 0 or greater.");
        }
        return parser.getLongValue();
    }

    /** 문서 하나를 걸으며 모으는 것. 표 안의 표는 거부되므로 열린 표는 많아야 하나다. */
    private static final class Walk {
        final Set<UUID> fileIds = new LinkedHashSet<>();
        int nodes;
        WikiTableGrid table;
    }

    /**
     * 오류 경로 — 노드마다 작은 객체 하나만 만들고 문자열은 거부할 때만 만든다(정상 경로의 할당을 줄인다).
     */
    static final class Path {

        static final Path ROOT = new Path(null, null, -1);
        static final Path DOC = ROOT.key("doc");

        private final Path parent;
        private final String key;
        private final int index;

        private Path(Path parent, String key, int index) {
            this.parent = parent;
            this.key = key;
            this.index = index;
        }

        Path key(String name) {
            return new Path(this, name, -1);
        }

        Path index(int position) {
            return new Path(this, null, position);
        }

        boolean isRoot() {
            return parent == null;
        }

        @Override
        public String toString() {
            if (parent == null) {
                return "";
            }
            String prefix = parent.toString();
            if (key == null) {
                return prefix + "[" + index + "]";
            }
            return prefix.isEmpty() ? key : prefix + "." + key;
        }
    }

    /**
     * 노드 객체 하나(현재 토큰 = 그 {@code START_OBJECT})의 정규형을 {@code out} 에 잇는다. 되부름 깊이는 노드 깊이 상한(32)으로 묶인다 — 33 은
     * 내려가기 전에 거부.
     */
    private static void node(JsonParser parser, Path path, int depth, WikiNodeType parent, boolean firstChild, Walk walk,
            StringBuilder out) {
        if (depth > WikiDocumentRules.MAX_NODE_DEPTH) {
            throw invalid(path, FieldErrorCode.INVALID_VALUE, "Node depth exceeds 32.");
        }
        if (++walk.nodes > WikiDocumentRules.MAX_NODES) {
            throw invalid(Path.DOC, FieldErrorCode.TOO_LONG, "The document has more than 100,000 nodes.");
        }
        WikiNodeType type = nodeType(parser, path, depth, parent, firstChild, walk);
        boolean opensTable = type == WikiNodeType.TABLE;
        if (opensTable) {
            walk.table = new WikiTableGrid();
        } else if (type == WikiNodeType.TABLE_ROW) {
            tableLimit(walk.table.startRow(), path);
        }

        Object[] attrs = null;
        StringBuilder content = null;
        int children = 0;
        StringBuilder marks = null;
        String text = null;
        JsonToken token;
        while ((token = next(parser, path)) == JsonToken.PROPERTY_NAME) {
            String key = parser.currentName();
            switch (key) {
                case "attrs" -> {
                    if (type.attributeNames().isEmpty()) {
                        throw unknownKey(path, key);
                    }
                    attrs = nodeAttributes(parser, path.key("attrs"), type, walk);
                }
                case "content" -> {
                    if (type.isLeaf()) {
                        throw unknownKey(path, key);
                    }
                    content = new StringBuilder();
                    children = children(parser, path.key("content"), depth, type, walk, content);
                }
                case "marks" -> {
                    if (!type.takesMarks()) {
                        throw unknownKey(path, key);
                    }
                    marks = new StringBuilder();
                    marks(parser, path.key("marks"), parent, marks, walk);
                }
                case "text" -> {
                    if (type != WikiNodeType.TEXT) {
                        throw unknownKey(path, key);
                    }
                    if (next(parser, path) != JsonToken.VALUE_STRING) {
                        throw invalid(path.key("text"), FieldErrorCode.INVALID_FORMAT, "text must be a string.");
                    }
                    text = parser.getString();
                    reject(WikiDocumentRules.checkText(text), path.key("text"));
                }
                default -> throw unknownKey(path, key);
            }
        }
        endOfObject(token);
        if (type == WikiNodeType.TEXT && text == null) {
            throw invalid(path.key("text"), FieldErrorCode.REQUIRED, "A text node needs text.");
        }
        for (String required : WikiDocumentRules.requiredNodeAttributes(type)) {
            if (attrs == null || attrs[type.attributeNames().indexOf(required)] == ABSENT) {
                throw invalid(path.key("attrs").key(required), FieldErrorCode.REQUIRED, "A required attribute is missing.");
            }
        }
        if (children < type.minChildren()) {
            throw invalid(path.key("content"), FieldErrorCode.TOO_SHORT, "This node needs at least one child.");
        }
        if (type == WikiNodeType.TABLE_CELL || type == WikiNodeType.TABLE_HEADER) {
            tableLimit(walk.table.addCell(((Long) attrs[0]).intValue(), ((Long) attrs[1]).intValue()), path);
        } else if (type == WikiNodeType.TABLE_ROW) {
            walk.table.endRow();
        } else if (opensTable) {
            walk.table = null;
        }

        out.append("{\"type\":");
        appendString(out, type.jsonName());
        if (attrs != null) {
            out.append(",\"attrs\":");
            appendAttributes(out, type.attributeNames(), attrs);
        }
        if (content != null && children > 0) {
            out.append(",\"content\":[").append(content).append(']');
        }
        if (marks != null && !marks.isEmpty()) {
            out.append(",\"marks\":[").append(marks).append(']');
        }
        if (text != null) {
            out.append(",\"text\":");
            appendString(out, text);
        }
        out.append('}');
    }

    /** 첫 키 {@code type} 을 읽고 자리(부모·첫 자식·표 안의 표)를 판정한다. */
    private static WikiNodeType nodeType(JsonParser parser, Path path, int depth, WikiNodeType parent, boolean firstChild,
            Walk walk) {
        if (next(parser, path) != JsonToken.PROPERTY_NAME || !"type".equals(parser.currentName())) {
            throw invalid(path.key("type"), FieldErrorCode.REQUIRED, "type must be the first key of a node.");
        }
        if (next(parser, path) != JsonToken.VALUE_STRING) {
            throw invalid(path.key("type"), FieldErrorCode.INVALID_FORMAT, "type must be a string.");
        }
        WikiNodeType type = WikiNodeType.byJsonName(parser.getString())
                .orElseThrow(() -> invalid(path.key("type"), FieldErrorCode.INVALID_VALUE, "Unknown node type."));
        boolean allowed = depth == 1 ? type == WikiNodeType.DOC : type.allowedIn(parent);
        if (!allowed) {
            throw invalid(path.key("type"), FieldErrorCode.INVALID_VALUE, "This node type is not allowed here.");
        }
        if (parent == WikiNodeType.LIST_ITEM && firstChild && type != WikiNodeType.PARAGRAPH) {
            throw invalid(path.key("type"), FieldErrorCode.INVALID_VALUE, "A list item starts with a paragraph.");
        }
        if (type == WikiNodeType.TABLE && walk.table != null) {
            throw invalid(path.key("type"), FieldErrorCode.INVALID_VALUE, "A table cannot contain a table.");
        }
        return type;
    }

    /** {@code content} 배열 — 자식 노드마다 정규형을 {@code out} 에 잇는다. 자식 수를 돌려준다. */
    private static int children(JsonParser parser, Path path, int depth, WikiNodeType type, Walk walk, StringBuilder out) {
        if (next(parser, path) != JsonToken.START_ARRAY) {
            throw invalid(path, FieldErrorCode.INVALID_FORMAT, "content must be an array.");
        }
        int index = 0;
        JsonToken token;
        while ((token = next(parser, path)) != JsonToken.END_ARRAY) {
            Path childPath = path.index(index);
            if (token != JsonToken.START_OBJECT) {
                throw invalid(childPath, FieldErrorCode.INVALID_FORMAT, "A node must be an object.");
            }
            if (index > 0) {
                out.append(',');
            }
            node(parser, childPath, depth + 1, type, index == 0, walk, out);
            index++;
        }
        return index;
    }

    private static Object[] nodeAttributes(JsonParser parser, Path path, WikiNodeType type, Walk walk) {
        List<String> names = type.attributeNames();
        Object[] values = attributeObject(parser, path, names);
        JsonToken token;
        while ((token = next(parser, path)) == JsonToken.PROPERTY_NAME) {
            String name = parser.currentName();
            int index = names.indexOf(name);
            if (index < 0) {
                throw unknownKey(path, name);
            }
            Object value = scalar(parser, next(parser, path), path, name);
            WikiValueCheck check = WikiDocumentRules.checkNodeAttribute(type, name, value);
            reject(check, path.key(name));
            if (check.fileId() != null) {
                walk.fileIds.add(check.fileId());
            }
            values[index] = value;
        }
        endOfObject(token);
        return values;
    }

    /** 마크 배열 — 정규형 마크를 {@code out} 에 잇는다. */
    private static void marks(JsonParser parser, Path path, WikiNodeType textParent, StringBuilder out, Walk walk) {
        if (next(parser, path) != JsonToken.START_ARRAY) {
            throw invalid(path, FieldErrorCode.INVALID_FORMAT, "marks must be an array.");
        }
        EnumSet<WikiMarkType> seen = EnumSet.noneOf(WikiMarkType.class);
        int index = 0;
        JsonToken token;
        while ((token = next(parser, path)) != JsonToken.END_ARRAY) {
            Path markPath = path.index(index);
            if (textParent == WikiNodeType.CODE_BLOCK) {
                throw invalid(markPath, FieldErrorCode.INVALID_VALUE, "Text in a code block has no marks.");
            }
            if (token != JsonToken.START_OBJECT) {
                throw invalid(markPath, FieldErrorCode.INVALID_FORMAT, "A mark must be an object.");
            }
            if (next(parser, markPath) != JsonToken.PROPERTY_NAME || !"type".equals(parser.currentName())) {
                throw invalid(markPath.key("type"), FieldErrorCode.REQUIRED, "type must be the first key of a mark.");
            }
            if (next(parser, markPath) != JsonToken.VALUE_STRING) {
                throw invalid(markPath.key("type"), FieldErrorCode.INVALID_FORMAT, "type must be a string.");
            }
            WikiMarkType type = WikiMarkType.byJsonName(parser.getString())
                    .orElseThrow(() -> invalid(markPath.key("type"), FieldErrorCode.INVALID_VALUE, "Unknown mark type."));
            if (!seen.add(type)) {
                throw invalid(markPath.key("type"), FieldErrorCode.DUPLICATE, "The same mark appears twice.");
            }
            if (seen.contains(WikiMarkType.CODE) && seen.size() > 1) {
                throw invalid(markPath.key("type"), FieldErrorCode.INVALID_VALUE, "code is not combined with other marks.");
            }
            Object[] attrs = null;
            JsonToken key;
            while ((key = next(parser, markPath)) == JsonToken.PROPERTY_NAME) {
                String name = parser.currentName();
                if (!"attrs".equals(name) || type.attributeNames().isEmpty()) {
                    throw unknownKey(markPath, name);
                }
                attrs = markAttributes(parser, markPath.key("attrs"), type, walk);
            }
            endOfObject(key);
            for (String required : WikiDocumentRules.requiredMarkAttributes(type)) {
                if (attrs == null || attrs[type.attributeNames().indexOf(required)] == ABSENT) {
                    throw invalid(markPath.key("attrs").key(required), FieldErrorCode.REQUIRED, "A required attribute is missing.");
                }
            }
            if (index > 0) {
                out.append(',');
            }
            out.append("{\"type\":");
            appendString(out, type.jsonName());
            if (attrs != null) {
                out.append(",\"attrs\":");
                appendAttributes(out, type.attributeNames(), attrs);
            }
            out.append('}');
            index++;
        }
    }

    private static Object[] markAttributes(JsonParser parser, Path path, WikiMarkType type, Walk walk) {
        List<String> names = type.attributeNames();
        Object[] values = attributeObject(parser, path, names);
        JsonToken token;
        while ((token = next(parser, path)) == JsonToken.PROPERTY_NAME) {
            String name = parser.currentName();
            int index = names.indexOf(name);
            if (index < 0) {
                throw unknownKey(path, name);
            }
            Object value = scalar(parser, next(parser, path), path, name);
            WikiValueCheck check = WikiDocumentRules.checkMarkAttribute(type, name, value);
            reject(check, path.key(name));
            if (check.fileId() != null) {
                walk.fileIds.add(check.fileId());
            }
            values[index] = value;
        }
        endOfObject(token);
        return values;
    }

    private static Object[] attributeObject(JsonParser parser, Path path, List<String> names) {
        if (next(parser, path) != JsonToken.START_OBJECT) {
            throw invalid(path, FieldErrorCode.INVALID_FORMAT, "attrs must be an object.");
        }
        Object[] values = new Object[names.size()];
        Arrays.fill(values, ABSENT);
        return values;
    }

    /** 속성 값 — 객체·배열은 어떤 속성도 받지 않는다. 표현은 {@link WikiDocumentRules} 의 설명. */
    private static Object scalar(JsonParser parser, JsonToken token, Path attrsPath, String name) {
        return switch (token) {
            case VALUE_NULL -> null;
            case VALUE_STRING -> parser.getString();
            case VALUE_TRUE -> Boolean.TRUE;
            case VALUE_FALSE -> Boolean.FALSE;
            case VALUE_NUMBER_INT -> parser.getNumberType() == JsonParser.NumberType.BIG_INTEGER
                    ? parser.getBigIntegerValue() : (Object) parser.getLongValue();
            case VALUE_NUMBER_FLOAT -> NOT_SCALAR_NUMBER;
            default -> throw invalid(attrsPath.key(name), FieldErrorCode.INVALID_FORMAT, "An attribute value must be a scalar.");
        };
    }

    private static void endOfObject(JsonToken token) {
        if (token != JsonToken.END_OBJECT) {
            throw malformed();
        }
    }

    private static void tableLimit(WikiTableGrid.Breach breach, Path path) {
        switch (breach) {
            case NONE -> {
            }
            case TOO_MANY_ROWS -> throw invalid(path, FieldErrorCode.TOO_LONG, "A table has at most 500 rows.");
            case TOO_MANY_COLUMNS -> throw invalid(path, FieldErrorCode.TOO_LONG, "A table has at most 50 columns.");
            case TOO_MANY_CELLS -> throw invalid(path, FieldErrorCode.TOO_LONG, "A table has at most 10,000 cells.");
        }
    }

    /** 다음 토큰 — 파서 오류를 계약의 오류로. 중복 키는 그 객체의 경로로(감싼 객체는 전역과 같이 형식 오류). */
    private static JsonToken next(JsonParser parser, Path objectPath) {
        try {
            return parser.nextToken();
        } catch (StreamConstraintsException e) {
            throw malformed();
        } catch (StreamReadException e) {
            if (!objectPath.isRoot() && isDuplicateKey(e)) {
                throw invalid(objectPath, FieldErrorCode.DUPLICATE, "A key appears twice in the same object.");
            }
            throw malformed();
        }
    }

    /** jackson-core 3.1 {@code JsonReadContext._checkDup} 의 메시지(단위 테스트가 고정한다). */
    static boolean isDuplicateKey(StreamReadException e) {
        String message = e.getOriginalMessage();
        return message != null && message.startsWith("Duplicate Object property");
    }

    private static void reject(WikiValueCheck check, Path path) {
        if (!check.accepted()) {
            throw invalid(path, check.violation(), "This value is not allowed.");
        }
    }

    /** 알 수 없는 키 — 짧은 식별자 모양이면 경로에 싣고, 아니면 그 객체까지만(받은 값을 응답에 되돌리지 않는다). */
    private static DomainException unknownKey(Path objectPath, String key) {
        Path field = REPORTABLE_KEY.matcher(key).matches() ? objectPath.key(key)
                : objectPath.isRoot() ? Path.ROOT.key("body") : objectPath;
        return invalid(field, FieldErrorCode.UNKNOWN_FIELD, "Unknown property.");
    }

    private static DomainException invalid(Path field, FieldErrorCode code, String message) {
        return new DomainException(ErrorCode.VALIDATION_FAILED, ErrorCode.VALIDATION_FAILED.defaultDetail(),
                List.of(new FieldViolation(field.toString(), code, message)));
    }

    private static DomainException malformed() {
        return new DomainException(ErrorCode.MALFORMED_REQUEST, ErrorCode.MALFORMED_REQUEST.defaultDetail());
    }

    private static void appendAttributes(StringBuilder out, List<String> names, Object[] values) {
        out.append('{');
        boolean first = true;
        for (int i = 0; i < names.size(); i++) {
            if (values[i] == ABSENT) {
                continue;
            }
            if (!first) {
                out.append(',');
            }
            first = false;
            appendString(out, names.get(i));
            out.append(':');
            Object value = values[i];
            if (value == null) {
                out.append("null");
            } else if (value instanceof String text) {
                appendString(out, text);
            } else {
                out.append(((Long) value).longValue());
            }
        }
        out.append('}');
    }

    /** RFC 8259 의 최소 이스케이프 — {@code "}·{@code \}·U+0000~U+001F. 그 밖의 문자는 그대로(UTF-8 로 저장). */
    static void appendString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append("\\u00").append(Character.forDigit(c >> 4, 16)).append(Character.forDigit(c & 0xF, 16));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }

    /** UTF-8 바이트 수(짝 없는 서로게이트는 검증에서 이미 거부 — 짝은 4 바이트). */
    static long utf8Length(String value) {
        long bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < 0x80) {
                bytes += 1;
            } else if (c < 0x800) {
                bytes += 2;
            } else if (Character.isHighSurrogate(c)) {
                bytes += 4;
                i++;
            } else {
                bytes += 3;
            }
        }
        return bytes;
    }
}
