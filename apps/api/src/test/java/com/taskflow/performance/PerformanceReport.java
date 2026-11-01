package com.taskflow.performance;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 사람이 읽을 성능 기록 — Markdown 파일({@code build/reports/performance/<이름>.md}, 위치는 {@code perfTest} 의 시스템 속성
 * {@code taskflow.perf.report-dir})과 표준 출력({@code PERF| } 접두사 — JUnit XML 의 system-out 에 남는다). 환경 → 시드 → 측정 표 → 메모 순.
 */
final class PerformanceReport {

    static final String PREFIX = "PERF| ";

    private final String name;
    private final String title;
    private final List<String> environment = new ArrayList<>();
    private final List<String> seed = new ArrayList<>();
    private final List<String> tables = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();
    private String currentTable;

    PerformanceReport(String name, String title) {
        this.name = name;
        this.title = title;
    }

    void environment(List<String> lines) {
        environment.addAll(lines);
        lines.forEach(line -> print("환경 " + line));
    }

    void seed(String line) {
        seed.add(line);
        print("시드 " + line);
    }

    void note(String line) {
        notes.add(line);
        print("메모 " + line);
    }

    /** 새 측정 표(제목·열 머리). 이어지는 {@link #row} 가 이 표에 들어간다. */
    void table(String heading, String... columns) {
        currentTable = heading;
        StringBuilder builder = new StringBuilder();
        builder.append("\n### ").append(heading).append("\n\n|");
        for (String column : columns) {
            builder.append(' ').append(column).append(" |");
        }
        builder.append("\n|");
        for (int i = 0; i < columns.length; i++) {
            builder.append("---|");
        }
        tables.add(builder.toString());
        print("표 " + heading);
    }

    void row(Object... cells) {
        if (currentTable == null) {
            throw new IllegalStateException("table() 을 먼저 부른다");
        }
        StringBuilder builder = new StringBuilder("|");
        for (Object cell : cells) {
            builder.append(' ').append(String.valueOf(cell).replace("|", "\\|")).append(" |");
        }
        tables.add(builder.toString());
        print(builder.toString());
    }

    static String ms(double value) {
        return String.format(Locale.ROOT, "%,.1f", value);
    }

    static String number(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    /** 파일로 쓴다(덮어쓴다) — 경로를 돌려준다. */
    Path write() {
        Path dir = Path.of(System.getProperty("taskflow.perf.report-dir", "build/reports/performance"));
        Path file = dir.resolve(name + ".md");
        StringBuilder text = new StringBuilder();
        text.append("# ").append(title).append("\n\n");
        text.append("> `./gradlew perfTest` 가 만든 기록(테스트 전략 §12 — 기준은 로컬 개발 장비, 운영 용량 계획이 아니다 A-34). ")
                .append("시간 = 요청 직전 → 응답 본문 끝(실제 HTTP, 순차). 백분위 = 최근접 순위.\n\n");
        text.append("## 환경\n\n");
        environment.forEach(line -> text.append("- ").append(line).append('\n'));
        text.append("\n## 시드\n\n");
        seed.forEach(line -> text.append("- ").append(line).append('\n'));
        text.append("\n## 측정\n");
        tables.forEach(line -> text.append(line).append('\n'));
        if (!notes.isEmpty()) {
            text.append("\n## 메모\n\n");
            notes.forEach(line -> text.append("- ").append(line).append('\n'));
        }
        try {
            Files.createDirectories(dir);
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        print("기록 파일 " + file.toAbsolutePath());
        return file;
    }

    private static void print(String line) {
        System.out.println(PREFIX + line);
        System.out.flush();
    }
}
