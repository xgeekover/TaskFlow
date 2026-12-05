package com.taskflow.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * 위키 오퍼레이션의 단계·상태 고정(AC-353·AC-376 — W14 리뷰 R8): 계약에서 태그 {@code wiki} 인 오퍼레이션은 정확히 AC-353 의 15개이고,
 * 모두 {@code x-taskflow-phase: 9} 와 {@code x-taskflow-status: implemented} 다. 구현 매핑과의 대조(implemented ⊆ 실제 매핑)는
 * {@link ContractDriftTest} 가 한다 — 이 테스트는 위키가 v1.0 뒤 단계(9)에 묶여 있고 빠진 것이 없는지만 본다.
 */
@Tag("AC-353")
class WikiContractPhaseTest {

    private static final Set<String> WIKI_OPERATIONS = Set.of(
            "listWikiPages", "createWikiPage", "getWikiPage", "updateWikiPage", "replaceWikiPageContent",
            "moveWikiPage", "trashWikiPage", "listWikiTrash", "restoreWikiPage", "purgeWikiPage",
            "listWikiPageFiles", "uploadWikiPageFile", "downloadWikiFile", "previewWikiFile", "deleteWikiFile");

    @Test
    void everyWikiOperationIsPhaseNineAndImplemented() throws IOException {
        Path path = Path.of(System.getProperty("taskflow.contract.path", "../../contracts/openapi.yaml"))
                .toAbsolutePath().normalize();
        JsonNode root = YAMLMapper.builder().build().readTree(Files.readString(path, StandardCharsets.UTF_8));
        Map<String, String> wiki = new TreeMap<>();
        for (Iterator<Map.Entry<String, JsonNode>> paths = root.path("paths").properties().iterator(); paths.hasNext();) {
            for (Iterator<Map.Entry<String, JsonNode>> ops = paths.next().getValue().properties().iterator(); ops.hasNext();) {
                JsonNode operation = ops.next().getValue();
                boolean tagged = false;
                for (JsonNode tag : operation.path("tags")) {
                    tagged |= "wiki".equals(tag.asString(""));
                }
                if (tagged) {
                    wiki.put(operation.path("operationId").asString(""),
                            operation.path("x-taskflow-phase").asInt(-1) + "/"
                                    + operation.path("x-taskflow-status").asString(""));
                }
            }
        }
        assertThat(wiki.keySet()).as("태그 wiki 인 오퍼레이션 = AC-353 의 15개").containsExactlyInAnyOrderElementsOf(WIKI_OPERATIONS);
        assertThat(wiki).as("모두 단계 9·implemented").allSatisfy((id, phaseAndStatus) ->
                assertThat(phaseAndStatus).as(id).isEqualTo("9/implemented"));
    }
}
