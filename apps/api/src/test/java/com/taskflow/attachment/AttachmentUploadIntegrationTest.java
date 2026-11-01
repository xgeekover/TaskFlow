package com.taskflow.attachment;

import static com.taskflow.support.api.AttachmentApi.taskAttachmentsPath;
import static com.taskflow.support.api.AttachmentApi.upload;
import static org.assertj.core.api.Assertions.assertThat;

import com.taskflow.support.IntegrationTest;
import com.taskflow.support.api.ApiResponse;
import com.taskflow.support.api.AttachmentApi;
import com.taskflow.support.api.AttachmentApi.Binary;
import com.taskflow.support.api.AttachmentApi.Samples;
import com.taskflow.support.api.ProjectWorld;
import com.taskflow.support.api.TaskApi;
import com.taskflow.support.api.TestApi;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * 업로드 정상 경로 — 형식별 판별·저장·응답·활동 이력·저장소 파일 (계약 {@code uploadTaskAttachment}·{@code listTaskAttachments}·
 * {@code downloadAttachment}, D-025·D-073).
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AttachmentUploadIntegrationTest extends IntegrationTest {

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcClient jdbc;

    private ProjectWorld world;

    @BeforeAll
    void createWorld() {
        world = ProjectWorld.create(new TestApi(mockMvc), "att-upload");
    }

    @Test
    void memberUploadsAPngAndGetsTheContractRepresentation() throws Exception {
        String task = TaskApi.createTask(world.pmember1(), world.p1(), "첨부 받을 업무");
        byte[] png = Samples.png();

        ApiResponse response = upload(world.pmember1().browser(), taskAttachmentsPath(task), "사진.png", png)
                .expectStatus(201);

        assertThat(response.<String>json("$.taskId")).isEqualTo(task);
        assertThat((Object) response.json("$.commentId")).isNull();
        assertThat(response.<String>json("$.fileName")).isEqualTo("사진.png");
        assertThat(response.<String>json("$.contentType")).isEqualTo("image/png");
        assertThat(response.<Integer>json("$.sizeBytes")).isEqualTo(png.length);
        assertThat(response.<Boolean>json("$.previewable")).isTrue();
        assertThat(response.<String>json("$.uploadedBy.id")).isEqualTo(world.pmember1().id().toString());
        assertThat(response.<String>json("$.uploadedBy.displayName")).isEqualTo(world.pmember1().displayName());
        assertThat(response.body()).doesNotContain("storage").doesNotContain("sha256");

        String id = response.json("$.id");
        Map<String, Object> row = jdbc.sql("SELECT storage_key, content_type, size_bytes, sha256 FROM attachments WHERE id = ?")
                .param(id).query().singleRow();
        assertThat((String) row.get("storage_key")).isEqualTo(id.substring(32, 34) + "/" + id.substring(34, 36) + "/" + id);
        assertThat((byte[]) row.get("sha256")).isEqualTo(MessageDigest.getInstance("SHA-256").digest(png));

        List<Map<String, Object>> items = AttachmentApi.list(world.viewer1(), task);
        assertThat(items).extracting(item -> item.get("id")).containsExactly(id);

        Binary download = AttachmentApi.download(world.viewer1().browser(), id).expectOk();
        assertThat(download.body()).isEqualTo(png);
        assertThat(download.contentType()).isEqualTo("image/png");
    }
}
