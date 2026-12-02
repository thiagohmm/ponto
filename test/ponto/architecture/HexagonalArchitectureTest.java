package ponto.architecture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lightweight Hexagonal Architecture fitness function (zero external dependencies).
 * Scans every Java source file under src/main/java/ponto and fails the build if
 * any layer violates the Ports & Adapters Dependency Rule.
 */
class HexagonalArchitectureTest {

    private static final Path SRC = Path.of("src/main/java/ponto");
    private static final Pattern IMPORT_RE = Pattern.compile("^import\\s+(?:static\\s+)?([\\w.*]+);", Pattern.MULTILINE);

    private static final List<String> INFRA_FRAMEWORKS = List.of(
            "java.sql.", "javax.sql.", "io.javalin.", "tools.jackson.",
            "org.postgresql.", "com.zaxxer.", "org.apache.poi.", "org.apache.pdfbox.",
            "org.eclipse.jetty."
    );

    @Test
    void domainHasNoOuterOrFrameworkDependencies() throws IOException {
        List<String> forbidden = new ArrayList<>(INFRA_FRAMEWORKS);
        forbidden.addAll(List.of("ponto.application.", "ponto.adapter.", "ponto.bootstrap."));
        assertNoViolations(SRC.resolve("domain"), forbidden, "domain");
    }

    @Test
    void applicationCoreDependsOnlyOnDomainAndJdk() throws IOException {
        List<String> forbidden = new ArrayList<>(INFRA_FRAMEWORKS);
        forbidden.addAll(List.of("ponto.adapter.", "ponto.bootstrap."));
        assertNoViolations(SRC.resolve("application"), forbidden, "application");
    }

    @Test
    void drivingAdaptersNeverDependOnDrivenAdaptersOrConcreteUseCases() throws IOException {
        List<String> forbidden = List.of(
                "ponto.adapter.out.", "ponto.bootstrap.", "ponto.application.usecase.",
                "java.sql.", "javax.sql.", "org.postgresql.", "com.zaxxer."
        );
        assertNoViolations(SRC.resolve("adapter/in"), forbidden, "adapter.in");
    }

    @Test
    void drivenAdaptersNeverDependOnDrivingAdaptersOrUseCases() throws IOException {
        List<String> forbidden = List.of(
                "ponto.adapter.in.", "ponto.bootstrap.", "ponto.application.usecase.", "io.javalin."
        );
        assertNoViolations(SRC.resolve("adapter/out"), forbidden, "adapter.out");
    }

    private static void assertNoViolations(Path dir, List<String> forbiddenPrefixes, String layer) throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dir)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String content = Files.readString(file);
                Matcher m = IMPORT_RE.matcher(content);
                while (m.find()) {
                    String imp = m.group(1);
                    for (String bad : forbiddenPrefixes) {
                        if (imp.startsWith(bad)) {
                            violations.add(SRC.relativize(file) + " imports forbidden " + imp);
                        }
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "Hexagonal boundary violation(s) in " + layer + ":\n  - " + String.join("\n  - ", violations));
    }
}
