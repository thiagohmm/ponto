package ponto.tools.architecture;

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
 * Lightweight Hexagonal Architecture fitness function for ponto-tools.
 * Enforces layer boundaries across shared, http and sql modules without external deps.
 */
class HexagonalArchitectureTest {

    private static final Path SRC = Path.of("src/main/java/ponto/tools");
    private static final Pattern IMPORT_RE = Pattern.compile("^import\\s+(?:static\\s+)?([\\w.*]+);", Pattern.MULTILINE);

    private static final List<String> FRAMEWORKS = List.of(
            "java.sql.", "javax.sql.", "io.javalin.", "tools.jackson.",
            "com.jcraft.jsch.", "org.yaml.snakeyaml."
    );

    @Test
    void domainPackagesStayPure() throws IOException {
        List<String> forbidden = new ArrayList<>(FRAMEWORKS);
        forbidden.addAll(List.of(".application.", ".adapter.", ".bootstrap."));
        checkMatchingDirs("domain", forbidden);
    }

    @Test
    void applicationPackagesNeverDependOnAdaptersOrFrameworks() throws IOException {
        List<String> forbidden = new ArrayList<>(FRAMEWORKS);
        forbidden.addAll(List.of(".adapter.", ".bootstrap."));
        checkMatchingDirs("application", forbidden);
    }

    @Test
    void drivingAdaptersNeverDependOnDrivenAdaptersOrUseCases() throws IOException {
        List<String> forbidden = List.of(".adapter.out.", ".bootstrap.", ".application.usecase.", "java.sql.");
        checkMatchingDirs("adapter/in", forbidden);
    }

    @Test
    void drivenAdaptersNeverDependOnDrivingAdaptersOrUseCases() throws IOException {
        List<String> forbidden = List.of(".bootstrap.", ".application.usecase.", "io.javalin.");
        checkMatchingDirs("adapter/out", forbidden);
    }

    private static void checkMatchingDirs(String suffix, List<String> forbiddenSubstrings) throws IOException {
        List<String> violations = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(SRC)) {
            for (Path file : walk.filter(p -> p.toString().endsWith(".java")).toList()) {
                String rel = SRC.relativize(file).toString().replace('\\', '/');
                if (!rel.contains("/" + suffix + "/") && !rel.startsWith(suffix + "/")) continue;
                String content = Files.readString(file);
                Matcher m = IMPORT_RE.matcher(content);
                while (m.find()) {
                    String imp = m.group(1);
                    for (String bad : forbiddenSubstrings) {
                        if (bad.startsWith(".") ? imp.contains(bad) : imp.startsWith(bad)) {
                            // Note: shared JsonMap is a pure JSON helper; adapter.out may use JsonMap for file storage
                            if (suffix.equals("adapter/out") && imp.equals("ponto.tools.shared.adapter.in.web.JsonMap")) continue;
                            violations.add(rel + " imports forbidden " + imp);
                        }
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(),
                "Hexagonal boundary violation(s) in " + suffix + ":\n  - " + String.join("\n  - ", violations));
    }
}
