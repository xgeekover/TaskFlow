package com.taskflow.wiki;

import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.wiki.application.port.WikiDocumentCodec.ParsedContent;
import com.taskflow.wiki.infrastructure.content.StreamingWikiDocumentCodec;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 허용 목록 어긋남 검사의 서버 쪽 (ADR-013 §3.5, AC-371 — 카드 W10). 프런트 테스트
 * {@code apps/web/tests/features/wiki/editor/schema-drift.test.ts} 가 고정한 TipTap 스키마의 실제 {@code getJSON()} 으로 만든 공유 픽스처
 * ({@code src/test/resources/wiki/schema-drift-fixture.json} — 두 테스트가 같은 파일을 읽는다)의 문서를 하나씩 서버 검증기에 넣어,
 * 거부 없이 받고 정규형이 보낸 문서와 글자 그대로 같은지(키 순서 포함) 확인한다. 픽스처에는 범위 밖 HTML 을 스키마로 해석한 문서
 * (링크 {@code rel}·{@code target}·{@code class}, {@code language-JSON}·{@code language-c_cpp}, 501 자·501 보조 평면 문자 {@code alt}·{@code title},
 * R15 의 {@code colwidth}·{@code width}·{@code height}·{@code start}) 도 들어 있다 — 클라이언트 정규화가 서버 범위 안으로 맞춘다.
 * W11 의 붙여넣은 문서, W13(AC-374)의 Markdown 에서 만든 문서({@code JSON}·{@code c_cpp}·{@code ts} 펜스, 링크, 위키 그림 — {@code markdown-fences-links-image})도 같다.
 * 픽스처를 읽는 데 databind 를 쓰므로 검증기 패키지 밖에 둔다 — 그 패키지는 databind 에 의존하지 않는다는 ArchUnit 규칙(NFR-W04, 테스트 클래스도 센다)이 있다.
 */
class WikiSchemaFixtureRoundTripTest {

    private static final String FIXTURE = "/wiki/schema-drift-fixture.json";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID FILE_A = UUID.fromString("0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6b");
    private static final UUID FILE_B = UUID.fromString("0192a3b4-c5d6-7e8f-9a0b-1c2d3e4f5a6c");

    private final StreamingWikiDocumentCodec codec = new StreamingWikiDocumentCodec();

    static Stream<Arguments> fixtureDocuments() throws IOException {
        List<Arguments> documents = new ArrayList<>();
        for (JsonNode entry : fixture().get("documents")) {
            documents.add(Arguments.of(entry.get("name").asString(), MAPPER.writeValueAsString(entry.get("doc"))));
        }
        return documents.stream();
    }

    private static JsonNode fixture() throws IOException {
        try (InputStream in = WikiSchemaFixtureRoundTripTest.class.getResourceAsStream(FIXTURE)) {
            assertThat(in).as(FIXTURE).isNotNull();
            return MAPPER.readTree(in);
        }
    }

    private ParsedContent save(String doc) {
        return codec.parseRequest(("{\"version\":0,\"doc\":" + doc + "}").getBytes(StandardCharsets.UTF_8));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtureDocuments")
    @Tag("AC-371")
    void theValidatorTakesEveryFixtureDocumentAndRoundTripsItToTheSameCanonicalForm(String name, String doc) {
        assertThat(save(doc).canonicalDoc()).as(name).isEqualTo(doc);
    }

    @Test
    @Tag("AC-371")
    void theFixtureCoversTheRichAndTheNormalisedDocumentsAndItsFileReferences() throws IOException {
        List<String> names = new ArrayList<>();
        fixture().get("documents").forEach(entry -> names.add(entry.get("name").asString()));
        assertThat(names).contains("empty-editor", "every-node-and-mark-from-html", "table-from-commands",
                "normalised-link-rel-target-class", "normalised-code-block-language", "normalised-image-alt-title",
                "normalised-value-ranges-r15", "pasted-excel-html", "pasted-excel-tsv", "pasted-web-page-link",
                "markdown-fences-links-image");
        String rich = MAPPER.writeValueAsString(fixture().get("documents").get(1).get("doc"));
        assertThat(save(rich).fileIds()).containsExactlyInAnyOrder(FILE_A, FILE_B);
        assertThat(MAPPER.writeValueAsString(fixture().get("documents").get(0).get("doc")))
                .isEqualTo("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\"}]}");
    }
}
