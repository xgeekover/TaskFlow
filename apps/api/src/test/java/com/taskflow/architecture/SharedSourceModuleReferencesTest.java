package com.taskflow.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.Tree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * P8-FIX-B7 ③ (P8-FIX-B6 리뷰 R3) — main 소스에서 {@code com.taskflow.shared} 가 다른 모듈을 가리키는 곳(import·완전한 이름)을 정확히 고정한다.
 * {@link ArchitectureRulesTest} AR-07(shared 는 어떤 모듈에도 의존하지 않는다)은 바이트코드를 보므로 javac 가 값을 복사하는 컴파일 시간 상수의
 * 참조는 보지 못한다 — 그 문서화된 예외(P8-FIX-B6 ②, D-103·D-104) 말고 새 참조가 생기면 여기서 빨개진다. 예외를 늘리려면 이 목록과 AR-07 위의
 * 예외 설명을 함께 고치고 리뷰를 받는다(규칙을 완화하는 것이 아니라 이 목록이 그 예외의 정본이다).
 *
 * <p>읽는 법: JDK 컴파일러 파서({@code com.sun.source})로 구문 트리만 만든다(타입 해석 없음) — 주석·문자열·텍스트 블록 안의 이름은 참조가 아니고,
 * {@code import}(정적 포함)와 코드 안의 완전한 이름({@code com.taskflow.<모듈>.…})은 참조다 — 타입 선언 안과 {@code package-info.java} 의 패키지
 * 애너테이션 안 모두(P8-FIX-B8, FIX-B7 리뷰 R2). javac 가 파싱 중 ERROR 진단을 내면 실패한다 — 일부만 읽은 파일이 "참조 없음"으로 지나가지
 * 않게. 대상 모듈 이름은 AR-01 의 {@link ArchitectureRulesTest#MODULES} 와 같다.
 */
class SharedSourceModuleReferencesTest {

    static final Path SHARED_MAIN_SOURCES = Path.of("src/main/java/com/taskflow/shared");

    /**
     * 허용 목록(파일 → 다른 모듈의 이름) — 지금은 하나: 보안 체인의 헤더 작성기 빈 이름 상수(P8-FIX-B6 ② — D-103·D-104, ArchitectureRulesTest 의
     * "문서화된 예외"). 경로는 {@link #SHARED_MAIN_SOURCES} 기준.
     */
    static final Map<String, Set<String>> EXPECTED = Map.of(
            "presentation/web/WebFilterConfiguration.java",
            Set.of("import com.taskflow.identity.infrastructure.security.SecurityConfiguration"));

    private static final Pattern OTHER_MODULE = Pattern.compile(
            "com\\.taskflow\\.(?!shared\\.)(?:" + ArchitectureRulesTest.MODULES + ")\\..+");

    @Test
    void sharedMainSourcesReferenceOtherModulesOnlyThroughTheDocumentedException() {
        assertThat(SHARED_MAIN_SOURCES.resolve("presentation/web")).as("작업 디렉터리 = apps/api").isDirectory();

        assertThat(otherModuleReferences(SHARED_MAIN_SOURCES))
                .as("shared main 소스가 다른 모듈을 가리키는 곳(파일 → import·완전한 이름) — 새 참조는 AR-07 위반(상수라 ArchUnit 이 못 본다)")
                .isEqualTo(EXPECTED);
    }

    /** 가드 — 임시 트리의 가짜 shared 소스: import(정적 포함)·코드 안의 완전한 이름은 잡고, 주석·문자열·shared 자신·모듈 아닌 이름은 잡지 않는다. */
    @Test
    void theScanFindsImportsAndQualifiedNamesButNotCommentsOrStrings(@TempDir Path scratch) throws IOException {
        write(scratch, "x/NewConstantImport.java", """
                package com.taskflow.shared.x;

                import com.taskflow.task.application.TaskService;
                import static com.taskflow.workspace.domain.WorkspaceRole.OWNER;
                import com.taskflow.shared.domain.Ids;
                import com.taskflowextra.identity.Other;

                class NewConstantImport {
                }
                """);
        write(scratch, "x/QualifiedName.java", """
                package com.taskflow.shared.x;

                class QualifiedName {
                    @org.springframework.beans.factory.annotation.Qualifier(
                            com.taskflow.identity.infrastructure.security.SecurityConfiguration.SECURITY_HEADER_WRITER)
                    Object writer;
                }
                """);
        write(scratch, "x/OnlyCommentsAndStrings.java", """
                package com.taskflow.shared.x;

                /** {@link com.taskflow.identity.infrastructure.security.SecurityConfiguration} 를 쓰지 않는다. */
                class OnlyCommentsAndStrings {
                    // import com.taskflow.task.application.TaskService;
                    String name = "com.taskflow.identity.infrastructure.security.SecurityConfiguration";
                    String block = \"""
                            import com.taskflow.team.application.TeamService;
                            \""";
                    Object same = com.taskflow.shared.domain.Ids.class;
                }
                """);
        write(scratch, "y/package-info.java", """
                /** {@link com.taskflow.team.application.TeamService} — 주석은 참조가 아니다. */
                @com.taskflow.task.domain.TaskMarker
                @org.springframework.lang.NonNullApi
                @Deprecated(since = com.taskflow.workspace.domain.WorkspaceRole.OWNER)
                package com.taskflow.shared.y;
                """);

        assertThat(otherModuleReferences(scratch)).isEqualTo(Map.of(
                "x/NewConstantImport.java", Set.of("import com.taskflow.task.application.TaskService",
                        "import static com.taskflow.workspace.domain.WorkspaceRole.OWNER"),
                "x/QualifiedName.java",
                Set.of("com.taskflow.identity.infrastructure.security.SecurityConfiguration.SECURITY_HEADER_WRITER"),
                "y/package-info.java", Set.of("com.taskflow.task.domain.TaskMarker",
                        "com.taskflow.workspace.domain.WorkspaceRole.OWNER")));
    }

    /** 가드 — javac 가 파싱하지 못하는 파일은 "참조 없음"이 아니라 실패다(그 뒤의 완전한 이름을 못 볼 수 있다). */
    @Test
    void aFileJavacCannotParseFailsTheScanInsteadOfPassingAsReferenceFree(@TempDir Path scratch) throws IOException {
        write(scratch, "z/Broken.java", """
                package com.taskflow.shared.z;

                class Broken {
                    void half( {
                    Object hidden = com.taskflow.task.application.TaskService.class;
                }
                """);

        assertThatThrownBy(() -> otherModuleReferences(scratch)).isInstanceOf(AssertionError.class)
                .hasMessageContaining("javac 가 파싱하지 못한 소스").hasMessageContaining("Broken.java");
    }

    /** 파일(상대 경로) → 다른 모듈을 가리키는 import·완전한 이름(파일 순서와 무관하게 정렬). 가리키지 않는 파일은 빠진다. */
    static Map<String, Set<String>> otherModuleReferences(Path root) {
        Map<String, Set<String>> references = new TreeMap<>();
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        try (Stream<Path> walk = Files.walk(root);
                StandardJavaFileManager files = compiler.getStandardFileManager(null, null, StandardCharsets.UTF_8)) {
            List<Path> sources = walk.filter(path -> path.toString().endsWith(".java")).sorted().toList();
            assertThat(sources).as("읽을 소스가 있다(검사가 헛돌지 않는다)").isNotEmpty();
            Iterable<? extends JavaFileObject> units = files.getJavaFileObjectsFromPaths(sources);
            DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
            JavacTask task = (JavacTask) compiler.getTask(null, files, diagnostics, List.of("-proc:none"), null, units);
            Iterable<? extends CompilationUnitTree> parsed = task.parse();
            assertThat(diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR)
                    .map(d -> (d.getSource() == null ? "?" : d.getSource().getName()) + ":" + d.getLineNumber() + ": "
                            + d.getMessage(Locale.ROOT)).toList())
                    .as("javac 가 파싱하지 못한 소스 — 일부만 읽은 파일을 \"참조 없음\"으로 넘기지 않는다").isEmpty();
            for (CompilationUnitTree unit : parsed) {
                Set<String> found = new TreeSet<>();
                for (ImportTree importTree : unit.getImports()) {
                    String name = importTree.getQualifiedIdentifier().toString();
                    if (OTHER_MODULE.matcher(name).matches()) {
                        found.add((importTree.isStatic() ? "import static " : "import ") + name);
                    }
                }
                if (unit.getPackage() != null) {
                    for (AnnotationTree annotation : unit.getPackage().getAnnotations()) {
                        annotation.accept(new QualifiedNames(found), null); // package-info.java 의 패키지 애너테이션
                    }
                }
                for (Tree type : unit.getTypeDecls()) {
                    type.accept(new QualifiedNames(found), null);
                }
                if (!found.isEmpty()) {
                    String path = root.toAbsolutePath().normalize()
                            .relativize(Path.of(unit.getSourceFile().toUri()).normalize()).toString().replace('\\', '/');
                    references.put(path, found);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return references;
    }

    /** 코드 안의 {@code com.taskflow.<다른 모듈>.…} 완전한 이름 — 가장 바깥 이름 하나만(안쪽 접두사는 다시 세지 않는다). */
    private static final class QualifiedNames extends TreeScanner<Void, Void> {

        private final Set<String> found;

        QualifiedNames(Set<String> found) {
            this.found = found;
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree node, Void unused) {
            String name = node.toString();
            if (OTHER_MODULE.matcher(name).matches()) {
                found.add(name);
                return null;
            }
            return super.visitMemberSelect(node, unused);
        }
    }

    private static void write(Path root, String path, String content) throws IOException {
        Path file = root.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
