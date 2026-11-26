package org.openkaryon.karyoforge.languages.packs;

import com.google.gson.Gson;
import com.intellij.openapi.util.SystemInfo;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class ClangdIntegrationTest extends NativeLanguageServerTestCase {
    public void testC17UsesTheHeaderDefinitionAndSharesItsServerWithCpp() throws Exception {
        var header = myFixture.addFileToProject("numbers.h", """
                #pragma once

                static inline int sample_value(void) { return 42; }
                """).getVirtualFile();
        String source = """
                #include "numbers.h"

                _Static_assert(sizeof(int) >= 2, "int must have at least two bytes");

                int main(void) {
                    return sample_value() + missing_c_value();
                }
                """;
        var file = myFixture.addFileToProject("main.c", source).getVirtualFile();
        var cpp = myFixture.addFileToProject("second.cpp", """
                namespace sample {
                    constexpr int value = 42;
                }
                """).getVirtualFile();

        var profile = profile();
        compilationDatabase(Map.of("main.c", "c17", "second.cpp", "c++20"));
        verifyServer(LanguagePack.C_CPP, profile, new Fixture(file, header, "sample_value()",
                "missing_c_value", "main", source.replace("missing_c_value()", "0")), cpp);
    }

    public void testCpp20ResolvesAConstexprFunctionFromTheHeader() throws Exception {
        var header = myFixture.addFileToProject("numbers.hpp", """
                #pragma once

                namespace samples {
                    constexpr int sample_value() { return 42; }
                }
                """).getVirtualFile();
        String source = """
                #include "numbers.hpp"

                int main() {
                    constexpr int value = samples::sample_value();
                    return value + missing_cpp_value();
                }
                """;
        var file = myFixture.addFileToProject("main.cpp", source).getVirtualFile();

        var profile = profile();
        compilationDatabase(Map.of("main.cpp", "c++20"));
        verifyServer(LanguagePack.C_CPP, profile, new Fixture(file, header, "sample_value()",
                "missing_cpp_value", "main", source.replace("missing_cpp_value()", "0")));
    }

    private LanguagePackSettings.Profile profile() throws Exception {
        Path clangd = Path.of(System.getProperty("karyoforge.clangd.executable")).toAbsolutePath();
        assertTrue("Supply an installed clangd with -PclangdExecutable", Files.isRegularFile(clangd));
        var profile = new LanguagePackSettings.Profile();
        profile.enabled = true;
        profile.executable = clangd.toString();
        profile.arguments.addAll(List.of("--background-index=false", "--clang-tidy=false", "--header-insertion=never",
                "--compile-commands-dir=" + workspace()));
        return profile;
    }

    private void compilationDatabase(Map<String, String> standards) throws Exception {
        Path root = workspace();
        Path clangd = Path.of(System.getProperty("karyoforge.clangd.executable")).toAbsolutePath();
        String configuredClang = System.getProperty("karyoforge.clang.executable");
        Path clang = configuredClang.isBlank() ? clangd.resolveSibling(SystemInfo.isWindows ? "clang.exe" : "clang")
                : Path.of(configuredClang).toAbsolutePath();
        assertTrue("Supply the matching compiler with -PclangExecutable", Files.isRegularFile(clang));
        var entries = standards.entrySet().stream().map(entry -> {
            String source = root.resolve(entry.getKey()).toString();
            return Map.of("directory", root.toString(), "file", source,
                    "arguments", List.of(clang.toString(), "-std=" + entry.getValue(), "-fsyntax-only", source));
        }).toList();
        myFixture.addFileToProject("compile_commands.json", new Gson().toJson(entries));
    }
}
