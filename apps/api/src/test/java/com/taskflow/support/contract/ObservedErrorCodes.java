package com.taskflow.support.contract;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 오류 코드 커버리지 (테스트 전략 §7 P-21 — Phase 2 부터 수집, Phase 8 게이트에서 빈 목록). 계약 검증을 거친 응답의 problem
 * {@code code} 를 모으고, 테스트 JVM 이 끝날 때 관측한 코드와 <b>아직 관측하지 않은 계약 코드</b>를
 * {@code build/reports/contract/observed-error-codes.txt} 에 쓴다(실패시키지는 않는다 — 보고용).
 */
public final class ObservedErrorCodes {

    private static final Set<String> OBSERVED = ConcurrentHashMap.newKeySet();
    private static final AtomicBoolean HOOK_INSTALLED = new AtomicBoolean();

    private ObservedErrorCodes() {
    }

    public static void record(String code) {
        OBSERVED.add(code);
        if (HOOK_INSTALLED.compareAndSet(false, true)) {
            Runtime.getRuntime().addShutdownHook(new Thread(ObservedErrorCodes::writeReport, "error-code-coverage"));
        }
    }

    public static Set<String> observed() {
        return Set.copyOf(OBSERVED);
    }

    private static void writeReport() {
        try {
            Set<String> contract = ContractValidator.shared().errorCodes();
            Set<String> observed = new TreeSet<>(OBSERVED);
            Set<String> unobserved = new TreeSet<>(contract);
            unobserved.removeAll(observed);
            Path report = Path.of("build", "reports", "contract", "observed-error-codes.txt");
            Files.createDirectories(report.getParent());
            Files.writeString(report, "# 계약 ErrorCode " + contract.size() + "개 중 통합 테스트 응답에서 관측 " + observed.size()
                    + "개 (테스트 전략 P-21)\n\n## 관측함\n" + String.join("\n", observed)
                    + "\n\n## 아직 관측하지 않음 (" + unobserved.size() + ")\n" + String.join("\n", unobserved) + "\n",
                    StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException ignored) {
            // 보고서 쓰기 실패가 테스트 결과를 바꾸지 않는다.
        }
    }
}
