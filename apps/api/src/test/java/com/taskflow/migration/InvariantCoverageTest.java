package com.taskflow.migration;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * erd-v1 §4 의 "DB 가 강제하는 불변식" INV-01~INV-48 이 모두 최소 1개의 제약 테스트를 갖는지 확인한다
 * (테스트의 {@code @DisplayName} 에 적힌 INV 번호로 추적). 불변식을 추가하면 이 숫자와 테스트를 함께 늘린다.
 */
class InvariantCoverageTest {

    static final int INVARIANT_COUNT = 48;

    static final List<Class<?>> CONSTRAINT_SUITES = List.of(
            IdentityWorkspaceConstraintsTest.class,
            TaskConstraintsTest.class,
            CustomFieldConstraintsTest.class,
            CollaborationConstraintsTest.class,
            MemberRemovalOrderTest.class,
            DepthGuardConcurrencyTest.class,
            NopadCollationTest.class,
            WikiSchemaMigrationTest.class);

    private static final Pattern INVARIANT_ID = Pattern.compile("INV-(\\d{2})");

    @Test
    @DisplayName("INV-01~INV-48 각각에 최소 1개의 부정 테스트가 있다")
    void everyInvariantIsTested() {
        Set<String> covered = new TreeSet<>();
        for (Class<?> suite : CONSTRAINT_SUITES) {
            for (Method method : suite.getDeclaredMethods()) {
                DisplayName name = method.getAnnotation(DisplayName.class);
                if (name != null && method.isAnnotationPresent(Test.class)) {
                    Matcher m = INVARIANT_ID.matcher(name.value());
                    while (m.find()) {
                        covered.add(m.group());
                    }
                }
            }
        }
        Set<String> expected = IntStream.rangeClosed(1, INVARIANT_COUNT)
                .mapToObj(i -> String.format("INV-%02d", i))
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(covered).containsExactlyElementsOf(expected);
    }
}
