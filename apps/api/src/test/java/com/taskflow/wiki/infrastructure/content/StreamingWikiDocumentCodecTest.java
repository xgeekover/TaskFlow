package com.taskflow.wiki.infrastructure.content;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.management.ThreadMXBean;
import com.taskflow.shared.domain.DomainException;
import com.taskflow.shared.domain.ErrorCode;
import com.taskflow.shared.domain.FieldErrorCode;
import com.taskflow.shared.domain.FieldViolation;
import com.taskflow.wiki.application.port.WikiDocumentCodec.ParsedContent;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.core.ObjectReadContext;
import tools.jackson.core.exc.StreamConstraintsException;

/**
 * 위키 본문 스트리밍 검증기 (ADR-013 §3.5·§3.6, AC-362·AC-363 — 카드 W6). 허용 목록의 부정 벡터는 모두 400 {@code VALIDATION_FAILED} 와
 * {@code doc…} 경로, 정규형 왕복, 노드 깊이 32/33 과 JSON 중첩 67/68 의 경계, 중복 키, 정규형 재측정 413, "트리를 만들지 않는다" 를 고정한다.
 * 문서는 작은따옴표로 쓰고 {@link #json} 이 큰따옴표로 바꾼다.
 */
class StreamingWikiDocumentCodecTest {

    private static final String FILE_A = "0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b";
    private static final String FILE_B = "0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6c";

    private final StreamingWikiDocumentCodec codec = new StreamingWikiDocumentCodec();

    /** 제목·중첩 목록·링크·병합 셀 표·이미지 — TipTap 의 getJSON() 모양(이미 정규형). */
    static final String RICH_DOC = json("{'type':'doc','content':["
            + "{'type':'heading','attrs':{'level':1},'content':[{'type':'text','text':'제목 😀'}]},"
            + "{'type':'paragraph','content':[{'type':'text','marks':[{'type':'bold'},{'type':'italic'}],'text':'굵게'},"
            + "{'type':'hardBreak'},{'type':'text','marks':[{'type':'link','attrs':{'href':'https://example.com/a?b=1',"
            + "'target':'_blank','rel':'noopener noreferrer nofollow','class':null}}],'text':'링크'},"
            + "{'type':'text','marks':[{'type':'link','attrs':{'href':'/api/v1/wiki/files/" + FILE_A + "/download',"
            + "'target':null,'rel':null,'class':null}}],'text':'파일'}]},"
            + "{'type':'bulletList','content':[{'type':'listItem','content':[{'type':'paragraph','content':[{'type':'text','text':'하나'}]},"
            + "{'type':'orderedList','attrs':{'start':3,'type':null},'content':[{'type':'listItem','content':[{'type':'paragraph'}]}]}]}]},"
            + "{'type':'codeBlock','attrs':{'language':'c++'},'content':[{'type':'text','text':'a \\\"q\\\" \\\\ \\n\\t\\u0001'}]},"
            + "{'type':'blockquote','content':[{'type':'paragraph','content':[{'type':'text','marks':[{'type':'code'}],'text':'x'}]}]},"
            + "{'type':'horizontalRule'},"
            + "{'type':'table','content':[{'type':'tableRow','content':["
            + "{'type':'tableHeader','attrs':{'colspan':2,'rowspan':1,'colwidth':null},'content':[{'type':'paragraph'}]}]},"
            + "{'type':'tableRow','content':[{'type':'tableCell','attrs':{'colspan':1,'rowspan':2,'colwidth':null},'content':[{'type':'paragraph'}]},"
            + "{'type':'tableCell','attrs':{'colspan':1,'rowspan':1,'colwidth':null},'content':[{'type':'paragraph'}]}]},"
            + "{'type':'tableRow','content':[{'type':'tableCell','attrs':{'colspan':1,'rowspan':1,'colwidth':null},'content':[{'type':'paragraph'}]}]}]},"
            + "{'type':'image','attrs':{'src':'/api/v1/wiki/files/" + FILE_B + "/preview','alt':'그림','title':null,'width':null,'height':null}}"
            + "]}");

    static String json(String singleQuoted) {
        return singleQuoted.replace('\'', '"');
    }

    static byte[] request(long version, String doc) {
        return ("{\"version\":" + version + ",\"doc\":" + doc + "}").getBytes(StandardCharsets.UTF_8);
    }

    /** 문단 하나의 글 노드에 마크 하나를 단 문서. */
    static String withMark(String mark) {
        return json("{'type':'doc','content':[{'type':'paragraph','content':[{'type':'text','marks':[" + mark + "],'text':'x'}]}]}");
    }

    static String withLink(String href) {
        return withMark("{'type':'link','attrs':{'href':" + quoted(href) + "}}");
    }

    static String quoted(String value) {
        StringBuilder out = new StringBuilder();
        StreamingWikiDocumentCodec.appendString(out, value);
        return out.toString();
    }

    /** 판정에서 보는 것 — 필드 경로와 코드(메시지는 보지 않는다). */
    record Rejection(String field, FieldErrorCode code) {
    }

    private Rejection rejected(String doc) {
        return rejectedBody(request(0, doc));
    }

    private Rejection rejectedBody(byte[] body) {
        DomainException error = (DomainException) org.assertj.core.api.Assertions.catchThrowable(() -> codec.parseRequest(body));
        assertThat(error).as("rejected").isNotNull();
        assertThat(error.errorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThat(error.fieldViolations()).hasSize(1);
        FieldViolation first = error.fieldViolations().getFirst();
        return new Rejection(first.field(), first.code());
    }

    @Test
    @Tag("AC-362")
    void acceptsARichDocumentAndKeepsItsCanonicalFormByteForByte() {
        ParsedContent parsed = codec.parseRequest(request(7, RICH_DOC));
        assertThat(parsed.version()).isEqualTo(7);
        assertThat(parsed.canonicalDoc()).isEqualTo(RICH_DOC);
        assertThat(parsed.fileIds()).containsExactlyInAnyOrder(UUID.fromString(FILE_A), UUID.fromString(FILE_B));
        assertThat(codec.parseRequest(request(7, parsed.canonicalDoc())).canonicalDoc()).isEqualTo(RICH_DOC);
    }

    /** 공백·키 순서·속성 순서·빈 배열은 정규형으로 — 값은 바꾸지 않고, 선택 속성을 채우지 않는다. */
    @Test
    @Tag("AC-362")
    void rewritesWhitespaceKeyOrderAndEmptyArraysIntoTheCanonicalForm() {
        String input = json("{ 'type' : 'doc' , 'content' : [ {'type':'heading','content':[{'type':'text','text':'a','marks':[]}],"
                + "'attrs':{'level':2}}, {'type':'paragraph','content':[]}, {'type':'tableHeader_'} ] }")
                .replace(", {\"type\":\"tableHeader_\"}", "");
        String reordered = json("{'type':'doc','content':[{'type':'image','attrs':{'height':null,'alt':null,'src':'/api/v1/wiki/files/"
                + FILE_A + "/preview'}}]}");
        assertThat(codec.parseRequest(request(0, input)).canonicalDoc()).isEqualTo(json(
                "{'type':'doc','content':[{'type':'heading','attrs':{'level':2},'content':[{'type':'text','text':'a'}]},{'type':'paragraph'}]}"));
        assertThat(codec.parseRequest(request(0, reordered)).canonicalDoc()).isEqualTo(json(
                "{'type':'doc','content':[{'type':'image','attrs':{'src':'/api/v1/wiki/files/" + FILE_A + "/preview','alt':null,'height':null}}]}"));
        byte[] docFirst = ("{\"doc\":" + json("{'type':'doc','content':[{'type':'paragraph'}]}") + ",\"version\":3}")
                .getBytes(StandardCharsets.UTF_8);
        assertThat(codec.parseRequest(docFirst).version()).isEqualTo(3);
    }

    @Test
    @Tag("AC-362")
    void rejectsUnknownNodesAttributesKeysAndMarks() {
        assertThat(rejected(json("{'type':'doc','content':[{'type':'script'}]}")))
                .isEqualTo(violation("doc.content[0].type", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'Paragraph'}]}")).field()).isEqualTo("doc.content[0].type");
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':1,'onclick':'x'}}]}")))
                .isEqualTo(violation("doc.content[0].attrs.onclick", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','attrs':{}}]}")))
                .isEqualTo(violation("doc.content[0].attrs", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','style':'x'}]}")))
                .isEqualTo(violation("doc.content[0].style", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','<img src=x onerror=alert(1)>':1}]}")))
                .isEqualTo(violation("doc.content[0]", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','text':'x'}]}")))
                .isEqualTo(violation("doc.content[0].text", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'horizontalRule','content':[]}]}")))
                .isEqualTo(violation("doc.content[0].content", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(withMark("{'type':'highlight'}")))
                .isEqualTo(violation("doc.content[0].content[0].marks[0].type", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(withMark("{'type':'bold','attrs':{}}")))
                .isEqualTo(violation("doc.content[0].content[0].marks[0].attrs", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(withMark("{'type':'link','attrs':{'href':'/x','onclick':'x'}}")))
                .isEqualTo(violation("doc.content[0].content[0].marks[0].attrs.onclick", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(withMark("{'type':'link','attrs':{'href':'/x'},'x':1}")))
                .isEqualTo(violation("doc.content[0].content[0].marks[0].x", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph'}],'attrs':{}}")))
                .isEqualTo(violation("doc.attrs", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejectedBody("{\"version\":0,\"doc\":{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\"}]},\"title\":\"x\"}"
                .getBytes(StandardCharsets.UTF_8))).isEqualTo(violation("title", FieldErrorCode.UNKNOWN_FIELD));
    }

    @Test
    @Tag("AC-362")
    void rejectsMarksOnNonTextNodesEmptyTextAndMisplacedNodes() {
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','marks':[{'type':'bold'}]}]}")))
                .isEqualTo(violation("doc.content[0].marks", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'image','attrs':{'src':'/api/v1/wiki/files/" + FILE_A
                + "/preview'},'marks':[{'type':'link','attrs':{'href':'/x'}}]}]}")))
                .isEqualTo(violation("doc.content[0].marks", FieldErrorCode.UNKNOWN_FIELD));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','content':[{'type':'text','text':''}]}]}")))
                .isEqualTo(violation("doc.content[0].content[0].text", FieldErrorCode.TOO_SHORT));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','content':[{'type':'text'}]}]}")))
                .isEqualTo(violation("doc.content[0].content[0].text", FieldErrorCode.REQUIRED));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'text','text':'x'}]}")))
                .isEqualTo(violation("doc.content[0].type", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'doc','content':[{'type':'paragraph'}]}]}")))
                .isEqualTo(violation("doc.content[0].type", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'type':'paragraph'}"))).isEqualTo(violation("doc.type", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'type':'doc','content':[]}"))).isEqualTo(violation("doc.content", FieldErrorCode.TOO_SHORT));
        assertThat(rejected(json("{'type':'doc'}"))).isEqualTo(violation("doc.content", FieldErrorCode.TOO_SHORT));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'bulletList','content':[{'type':'listItem','content':"
                + "[{'type':'heading','attrs':{'level':1}}]}]}]}")))
                .isEqualTo(violation("doc.content[0].content[0].content[0].type", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'bulletList','content':[{'type':'paragraph'}]}]}")))
                .isEqualTo(violation("doc.content[0].content[0].type", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'codeBlock','content':[{'type':'text','marks':[{'type':'bold'}],'text':'x'}]}]}")))
                .isEqualTo(violation("doc.content[0].content[0].marks[0]", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'codeBlock','content':[{'type':'hardBreak'}]}]}")))
                .isEqualTo(violation("doc.content[0].content[0].type", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'content':[{'type':'paragraph'}],'type':'doc'}")))
                .isEqualTo(violation("doc.type", FieldErrorCode.REQUIRED));
        assertThat(rejected(withMark("{'attrs':{'href':'/x'},'type':'link'}")))
                .isEqualTo(violation("doc.content[0].content[0].marks[0].type", FieldErrorCode.REQUIRED));
    }

    @Test
    @Tag("AC-362")
    void rejectsTablesInTablesEvenThroughListsAndQuotes() {
        String inner = "{'type':'table','content':[{'type':'tableRow','content':[" + cell("{'type':'paragraph'}") + "]}]}";
        assertThat(rejected(json(table(cell(inner)))).field()).isEqualTo("doc.content[0].content[0].content[0].content[0].type");
        assertThat(rejected(json(table(cell("{'type':'bulletList','content':[{'type':'listItem','content':[{'type':'paragraph'},"
                + inner + "]}]}")))).code()).isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(rejected(json(table(cell("{'type':'blockquote','content':[" + inner + "]}")))).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(codec.parseRequest(request(0, json("{'type':'doc','content':[{'type':'bulletList','content':[{'type':'listItem',"
                + "'content':[{'type':'paragraph'}," + inner.replace("'", "'") + "]}]}]}"))).canonicalDoc()).contains("\"table\"");
    }

    static String cell(String content) {
        return "{'type':'tableCell','attrs':{'colspan':1,'rowspan':1,'colwidth':null},'content':[" + content + "]}";
    }

    static String table(String cells) {
        return "{'type':'doc','content':[{'type':'table','content':[{'type':'tableRow','content':[" + cells + "]}]}]}";
    }

    @Test
    @Tag("AC-362")
    void checksAttributeFormatsAndRanges() {
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':7}}]}")))
                .isEqualTo(violation("doc.content[0].attrs.level", FieldErrorCode.OUT_OF_RANGE));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':0}}]}")).code())
                .isEqualTo(FieldErrorCode.OUT_OF_RANGE);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':'1'}}]}")).code())
                .isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':1.0}}]}")).code())
                .isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':null}}]}")).code())
                .isEqualTo(FieldErrorCode.REQUIRED);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':[1]}}]}")).code())
                .isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading'}]}")))
                .isEqualTo(violation("doc.content[0].attrs.level", FieldErrorCode.REQUIRED));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':99999999999999999999999}}]}")).code())
                .isEqualTo(FieldErrorCode.OUT_OF_RANGE);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'codeBlock','attrs':{'language':'JSON'}}]}")).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'codeBlock','attrs':{'language':'" + "a".repeat(33) + "'}}]}")).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(codec.parseRequest(request(0, json("{'type':'doc','content':[{'type':'codeBlock','attrs':{'language':'"
                + "a".repeat(32) + "'}},{'type':'codeBlock','attrs':{'language':''}}]}"))).canonicalDoc()).contains("\"language\":\"\"");
        assertThat(rejected(json("{'type':'doc','content':[{'type':'orderedList','attrs':{'start':-1},'content':[{'type':'listItem','content':[{'type':'paragraph'}]}]}]}")).code())
                .isEqualTo(FieldErrorCode.OUT_OF_RANGE);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'orderedList','attrs':{'type':'disc'},'content':[{'type':'listItem','content':[{'type':'paragraph'}]}]}]}")).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(rejected(json(table("{'type':'tableCell','attrs':{'colspan':51,'rowspan':1},'content':[{'type':'paragraph'}]}"))).code())
                .isEqualTo(FieldErrorCode.OUT_OF_RANGE);
        assertThat(rejected(json(table("{'type':'tableCell','attrs':{'colspan':1,'rowspan':501},'content':[{'type':'paragraph'}]}"))).code())
                .isEqualTo(FieldErrorCode.OUT_OF_RANGE);
        assertThat(rejected(json(table("{'type':'tableCell','attrs':{'colspan':1,'rowspan':1,'colwidth':[120]},'content':[{'type':'paragraph'}]}"))).code())
                .isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(rejected(json(table("{'type':'tableCell','attrs':{'colspan':1,'rowspan':1,'colwidth':120},'content':[{'type':'paragraph'}]}"))).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(rejected(json(table("{'type':'tableCell','attrs':{'colspan':1},'content':[{'type':'paragraph'}]}"))).field())
                .endsWith(".attrs.rowspan");
        assertThat(rejected(json(table("{'type':'tableCell','attrs':{'colspan':1,'rowspan':1}}"))).code())
                .isEqualTo(FieldErrorCode.TOO_SHORT);
        assertThat(rejected(withMark("{'type':'link','attrs':{'href':'/x','target':'_self'}}")).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(rejected(withMark("{'type':'link','attrs':{'href':'/x','rel':'nofollow'}}")).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(rejected(withMark("{'type':'link','attrs':{'href':'/x','class':'evil'}}")).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(rejected(withMark("{'type':'link','attrs':{'target':'_blank'}}")))
                .isEqualTo(violation("doc.content[0].content[0].marks[0].attrs.href", FieldErrorCode.REQUIRED));
        assertThat(rejected(withMark("{'type':'link'}")).field()).endsWith("marks[0].attrs.href");
        assertThat(rejected(withMark("{'type':'bold'},{'type':'bold'}")))
                .isEqualTo(violation("doc.content[0].content[0].marks[1].type", FieldErrorCode.DUPLICATE));
        assertThat(rejected(withMark("{'type':'bold'},{'type':'code'}")).code()).isEqualTo(FieldErrorCode.INVALID_VALUE);
    }

    /** AC-363 의 href 벡터 — 검증기를 지나 링크 마크의 {@code href} 경로로 거부된다(규칙 자체는 {@code WikiLinkPolicyTest}). */
    @ParameterizedTest
    @Tag("AC-363")
    @ValueSource(strings = {"javascript:alert(1)", " JaVaScRiPt:x", "java\tscript:x", "data:text/html,x", "vbscript:x",
            "//evil.example", "/\\evil", "https://example.com/api/v1/wiki/files/0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b/download",
            "/api/v1/wiki/x/../files/0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b/download", "/a/%2E%2e/b",
            "/api/v1/wiki/files/0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b/download?x=1",
            "/api/v1/wiki/files/0192A3B4-C5D6-7E8F-9A0B-1C2D3E4F5A6B/download"})
    void rejectsDangerousHrefsInsideTheDocument(String href) {
        assertThat(rejected(withLink(href)))
                .isEqualTo(violation("doc.content[0].content[0].marks[0].attrs.href", FieldErrorCode.INVALID_VALUE));
    }

    @Test
    @Tag("AC-363")
    void urlAndImageTextLengthsAreCodePointsAndLoneSurrogatesAreRejected() {
        String prefix = "https://example.com/";
        assertThat(rejected(withLink(prefix + "a".repeat(2_049 - prefix.length()))).code()).isEqualTo(FieldErrorCode.TOO_LONG);
        assertThat(codec.parseRequest(request(0, withLink(prefix + "a".repeat(2_048 - prefix.length())))).fileIds()).isEmpty();
        String image = "{'type':'doc','content':[{'type':'image','attrs':{'src':'/api/v1/wiki/files/" + FILE_A + "/preview','alt':%s}}]}";
        assertThat(codec.parseRequest(request(0, json(image).formatted(quoted("😀".repeat(500))))).canonicalDoc()).contains("😀");
        assertThat(rejected(json(image).formatted(quoted("😀".repeat(501)))))
                .isEqualTo(violation("doc.content[0].attrs.alt", FieldErrorCode.TOO_LONG));
        assertThat(rejected(json(image).formatted("\"\\ud800\""))).isEqualTo(violation("doc.content[0].attrs.alt", FieldErrorCode.INVALID_FORMAT));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','content':[{'type':'text','text':'a\\udc00'}]}]}")))
                .isEqualTo(violation("doc.content[0].content[0].text", FieldErrorCode.INVALID_FORMAT));
        assertThat(rejected(withMark("{'type':'link','attrs':{'href':'/a\\ud800'}}")).code()).isEqualTo(FieldErrorCode.INVALID_FORMAT);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'image','attrs':{'src':'https://example.com/a.png'}}]}")))
                .isEqualTo(violation("doc.content[0].attrs.src", FieldErrorCode.INVALID_VALUE));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'image','attrs':{'src':'/api/v1/wiki/files/" + FILE_A + "/download'}}]}")).code())
                .isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(rejected(json("{'type':'doc','content':[{'type':'image','attrs':{'alt':'x'}}]}")))
                .isEqualTo(violation("doc.content[0].attrs.src", FieldErrorCode.REQUIRED));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'image','attrs':{'src':'/api/v1/wiki/files/" + FILE_A
                + "/preview','width':100}}]}")).code()).isEqualTo(FieldErrorCode.INVALID_VALUE);
    }

    /** 중복 키 — doc 안은 400 VALIDATION_FAILED(그 객체의 경로, DUPLICATE). Jackson 의 중복 키 메시지 모양도 여기서 고정한다. */
    @Test
    @Tag("AC-362")
    void rejectsDuplicateKeysWithAPathUnderDoc() {
        assertThat(rejected(json("{'type':'doc','content':[{'type':'heading','attrs':{'level':1,'level':2}}]}")))
                .isEqualTo(violation("doc.content[0].attrs", FieldErrorCode.DUPLICATE));
        assertThat(rejected(json("{'type':'doc','content':[{'type':'paragraph','content':[],'content':[]}]}")))
                .isEqualTo(violation("doc.content[0]", FieldErrorCode.DUPLICATE));
        assertThat(rejected(withMark("{'type':'link','attrs':{'href':'/ok','href':'javascript:x'}}")).code())
                .isEqualTo(FieldErrorCode.DUPLICATE);
        assertThat(rejected(json("{'type':'doc','type':'doc','content':[{'type':'paragraph'}]}")))
                .isEqualTo(violation("doc", FieldErrorCode.DUPLICATE));
        assertThatThrownBy(() -> codec.parseRequest("{\"version\":0,\"version\":1,\"doc\":{}}".getBytes(StandardCharsets.UTF_8)))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.MALFORMED_REQUEST));
    }

    @Test
    void rejectsMalformedJsonAndAWrongEnvelope() {
        for (String body : new String[] {"", "nope", "[]", "{\"version\":0,\"doc\":", "{\"version\":0} {}", "{\"version\":0,\"doc\":{\"type\":\"doc\"]}"}) {
            assertThatThrownBy(() -> codec.parseRequest(body.getBytes(StandardCharsets.UTF_8))).as(body)
                    .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.MALFORMED_REQUEST));
        }
        String doc = json("{'type':'doc','content':[{'type':'paragraph'}]}");
        assertThat(rejectedBody(("{\"doc\":" + doc + "}").getBytes(StandardCharsets.UTF_8))).isEqualTo(violation("version", FieldErrorCode.REQUIRED));
        assertThat(rejectedBody("{\"version\":0}".getBytes(StandardCharsets.UTF_8))).isEqualTo(violation("doc", FieldErrorCode.REQUIRED));
        assertThat(rejectedBody("{\"version\":0,\"doc\":null}".getBytes(StandardCharsets.UTF_8))).isEqualTo(violation("doc", FieldErrorCode.REQUIRED));
        assertThat(rejectedBody("{\"version\":0,\"doc\":\"{}\"}".getBytes(StandardCharsets.UTF_8))).isEqualTo(violation("doc", FieldErrorCode.INVALID_FORMAT));
        assertThat(rejectedBody(("{\"version\":\"0\",\"doc\":" + doc + "}").getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(violation("version", FieldErrorCode.INVALID_FORMAT));
        assertThat(rejectedBody(("{\"version\":-1,\"doc\":" + doc + "}").getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(violation("version", FieldErrorCode.OUT_OF_RANGE));
        assertThat(rejectedBody(("{\"version\":0.5,\"doc\":" + doc + "}").getBytes(StandardCharsets.UTF_8)))
                .isEqualTo(violation("version", FieldErrorCode.INVALID_FORMAT));
    }

    /** 노드 깊이: doc = 1 … text = 32 는 통과(가장 깊은 text 에 마크 attrs — JSON 67 단계), 33 은 400. */
    @Test
    @Tag("AC-362")
    void nodeDepth32PassesAndDepth33IsRejected() {
        String deepest = nested(32);
        assertThat(maxJsonDepth(request(0, deepest))).isEqualTo(StreamingWikiDocumentCodec.MAX_JSON_NESTING_DEPTH);
        assertThat(codec.parseRequest(request(0, deepest)).canonicalDoc()).isEqualTo(deepest);
        Rejection tooDeep = rejected(nested(33));
        assertThat(tooDeep.code()).isEqualTo(FieldErrorCode.INVALID_VALUE);
        assertThat(tooDeep.field()).startsWith("doc.content[0]").endsWith("content[0]");
    }

    /** 노드 깊이 {@code depth} 의 text 까지: doc → blockquote × (depth − 3) → paragraph → text(링크 마크). */
    static String nested(int depth) {
        String text = "{'type':'text','marks':[{'type':'link','attrs':{'href':'/x'}}],'text':'x'}";
        String node = "{'type':'paragraph','content':[" + text + "]}";
        for (int i = 0; i < depth - 3; i++) {
            node = "{'type':'blockquote','content':[" + node + "]}";
        }
        return json("{'type':'doc','content':[" + node + "]}");
    }

    /** Jackson 의 중첩 상한 경계: 67 단계는 지나고 68 단계는 파서가 끊는다(최상위 객체 = 1). */
    @Test
    @Tag("AC-362")
    void wikiJsonFactoryCutsNestingAbove67() {
        int limit = StreamingWikiDocumentCodec.MAX_JSON_NESTING_DEPTH;
        assertThat(limit).isEqualTo(67);
        drain("[".repeat(limit) + "]".repeat(limit));
        assertThatThrownBy(() -> drain("[".repeat(limit + 1) + "]".repeat(limit + 1))).isInstanceOf(StreamConstraintsException.class);
        String deep = "{\"version\":0,\"doc\":" + "[".repeat(80) + "]".repeat(80) + "}";
        assertThat(rejectedBody(deep.getBytes(StandardCharsets.UTF_8))).isEqualTo(violation("doc", FieldErrorCode.INVALID_FORMAT));
    }

    private static void drain(String json) {
        try (JsonParser parser = StreamingWikiDocumentCodec.wikiJsonFactory().createParser(ObjectReadContext.empty(), json)) {
            while (parser.nextToken() != null) {
                // 끝까지 읽는다
            }
        }
    }

    private static int maxJsonDepth(byte[] body) {
        int depth = 0;
        int max = 0;
        try (JsonParser parser = StreamingWikiDocumentCodec.wikiJsonFactory().createParser(ObjectReadContext.empty(), body)) {
            JsonToken token;
            while ((token = parser.nextToken()) != null) {
                if (token.isStructStart()) {
                    max = Math.max(max, ++depth);
                } else if (token.isStructEnd()) {
                    depth--;
                }
            }
        }
        return max;
    }

    @Test
    @Tag("AC-362")
    void tableLimitsCountRowsGridColumnsAndCells() {
        String fiftyWide = "{'type':'tableCell','attrs':{'colspan':50,'rowspan':2},'content':[{'type':'paragraph'}]}";
        String one = cell("{'type':'paragraph'}");
        String twoRows = "{'type':'doc','content':[{'type':'table','content':[{'type':'tableRow','content':[" + fiftyWide + "]},"
                + "{'type':'tableRow','content':[%s]}]}]}";
        assertThat(rejected(json(twoRows.formatted(one))).code()).isEqualTo(FieldErrorCode.TOO_LONG);
        assertThat(codec.parseRequest(request(0, json(table(fiftyWide)))).canonicalDoc()).contains("\"colspan\":50");
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < 501; i++) {
            rows.append(i == 0 ? "" : ",").append("{'type':'tableRow','content':[").append(one).append("]}");
        }
        assertThat(rejected(json("{'type':'doc','content':[{'type':'table','content':[" + rows + "]}]}")))
                .isEqualTo(violation("doc.content[0].content[500]", FieldErrorCode.TOO_LONG));
    }

    /** 정규형 doc 의 길이 재측정 — 상한을 넘으면 413(상한을 줄인 검증기로 시험; 정상 상한에서 정규형은 원본보다 길 수 없다). */
    @Test
    @Tag("AC-361")
    void canonicalDocLongerThanTheLimitIs413() {
        String doc = json("{'type':'doc','content':[{'type':'paragraph'}]}");
        StreamingWikiDocumentCodec exact = new StreamingWikiDocumentCodec(doc.length());
        assertThat(exact.parseRequest(request(0, doc)).canonicalDoc()).isEqualTo(doc);
        StreamingWikiDocumentCodec smaller = new StreamingWikiDocumentCodec(doc.length() - 1);
        assertThatThrownBy(() -> smaller.parseRequest(request(0, doc)))
                .isInstanceOfSatisfying(DomainException.class, e -> assertThat(e.errorCode()).isEqualTo(ErrorCode.PAYLOAD_TOO_LARGE));
        assertThat(StreamingWikiDocumentCodec.utf8Length("aé한😀")).isEqualTo(1 + 2 + 3 + 4);
    }

    /** 저장된 본문의 참조 — href·src 만(글 속의 같은 문자열은 아니다), 허용 목록을 못 지나면 빈 집합. */
    @Test
    @Tag("AC-364")
    void referencedFileIdsComeOnlyFromHrefAndSrc() {
        assertThat(codec.referencedFileIds(RICH_DOC)).containsExactlyInAnyOrder(UUID.fromString(FILE_A), UUID.fromString(FILE_B));
        String textOnly = json("{'type':'doc','content':[{'type':'paragraph','content':[{'type':'text','text':'/api/v1/wiki/files/"
                + FILE_A + "/download'}]}]}");
        assertThat(codec.referencedFileIds(textOnly)).isEmpty();
        assertThat(codec.referencedFileIds(json("{'type':'doc','content':[{'type':'script'}]}"))).isEqualTo(Set.of());
        assertThat(codec.referencedFileIds("not json")).isEmpty();
    }

    /**
     * 메모리 점검(NFR-W04 — 1 MiB 문서에 트리 없음): 검증기는 databind(JsonNode·ObjectMapper)에 의존하지 않고, 1 MiB 가까운 문서 하나를 검증하는
     * 동안 이 스레드의 할당은 문서 크기의 작은 배수다(JSON 트리는 노드마다 객체·맵을 만들어 이보다 훨씬 크다).
     */
    @Test
    @Tag("NFR-W04")
    void validatesANearlyOneMebibyteDocumentWithoutATree() {
        assertThat(noClasses().that().resideInAPackage("com.taskflow.wiki.infrastructure.content..")
                .should().dependOnClassesThat().resideInAPackage("tools.jackson.databind..")
                .allowEmptyShould(false)
                .evaluate(new ClassFileImporter().importPackages("com.taskflow.wiki.infrastructure.content"))
                .hasViolation()).isFalse();

        StringBuilder content = new StringBuilder();
        String paragraph = json("{'type':'paragraph','content':[{'type':'text','marks':[{'type':'bold'}],'text':'가나다라마바사 abcdefg'},"
                + "{'type':'text','marks':[{'type':'link','attrs':{'href':'https://example.com/x'}}],'text':'링크'}]}");
        int paragraphBytes = paragraph.getBytes(StandardCharsets.UTF_8).length + 1;
        for (int i = 0; i < 1_040_000 / paragraphBytes; i++) {
            content.append(content.isEmpty() ? "" : ",").append(paragraph);
        }
        byte[] body = request(0, "{\"type\":\"doc\",\"content\":[" + content + "]}");
        assertThat(body.length).isBetween(900_000, 1_048_576);
        codec.parseRequest(body); // JIT·클래스 적재를 뺀다

        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long before = threads.getCurrentThreadAllocatedBytes();
        ParsedContent parsed = codec.parseRequest(body);
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;
        assertThat(parsed.canonicalDoc()).hasSizeGreaterThan(500_000);
        assertThat(allocated).as("bytes allocated for a %d-byte document", body.length).isLessThan(32L * body.length);
    }

    private static Rejection violation(String field, FieldErrorCode code) {
        return new Rejection(field, code);
    }
}
