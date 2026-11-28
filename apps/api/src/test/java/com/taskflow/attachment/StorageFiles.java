package com.taskflow.attachment;

import com.taskflow.support.IntegrationTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * 통합 테스트의 첨부 저장소({@link IntegrationTest#attachmentStorageRoot()} — JVM 에 하나) 들여다보기 — "저장 경로 탈출 없음·고아 파일 없음·
 * 임시 파일 정리"를 파일 시스템으로 단언한다. 통합 테스트는 한 JVM 안에서 차례로 돌므로(병렬 없음 — E-13) 요청 앞뒤의 파일 집합 비교가
 * 결정적이다. 위키 파일(카드 W7)도 같은 저장소라 wiki 테스트도 쓴다.
 */
public final class StorageFiles {

    private StorageFiles() {
    }

    public static Path root() {
        return IntegrationTest.attachmentStorageRoot();
    }

    /** 저장소 안의 모든 일반 파일(루트 기준 상대 경로, 임시 영역 포함). */
    public static Set<String> all() {
        try (Stream<Path> paths = Files.walk(root())) {
            Set<String> files = new TreeSet<>();
            paths.filter(Files::isRegularFile).forEach(path -> files.add(root().relativize(path).toString()));
            return files;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 임시 영역({@code .staging})의 파일 — 요청이 끝나면 항상 비어 있어야 한다. */
    public static Set<String> staging() {
        Set<String> staging = new TreeSet<>();
        for (String file : all()) {
            if (file.startsWith(".staging/") || file.startsWith(".staging\\")) {
                staging.add(file);
            }
        }
        return staging;
    }

    /** 저장 키의 파일. */
    public static Path of(String storageKey) {
        return root().resolve(storageKey);
    }
}
