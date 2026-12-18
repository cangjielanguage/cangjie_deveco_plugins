/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.cangjie.projectmgmt.sync.upgrade.impl;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Regression guard for DE-SEC-02 / DE-SEC-04: the project upgrade must not delete resource directories or
 * dependency archives that are only referenced by a configuration path.
 * <p>
 * Before the fix the TOML migration resolved {@code [dependencies.cj_res_<module>].path} and recursively
 * deleted the directory it pointed to, and the integration upgrade deleted the archive named by the
 * {@code @ohos/cangjie-build-support} entry of {@code hvigor-config.json5}. Neither target is owned by
 * the plugin, so both paths now only rewrite the obsolete declaration.
 * <p>
 * This runner verifies the three upgrade classes named by the issue:
 * <ul>
 *   <li>no filesystem deletion API is referenced any more, and</li>
 *   <li>the migration semantics are retained: the {@code cj_res_<module>} dependency and the
 *       {@code @ohos/cangjie-build-support} manifest entry are still removed from the written files.</li>
 * </ul>
 * It is a plain {@code main} runner with assertions so that it can be compiled and executed without the
 * IntelliJ Platform and ANTLR runtime ({@code project-mgmt} declares no test runtime). Run it from any
 * directory inside the repository:
 * <pre>
 *   javac -proc:none --release 21 -d &lt;out&gt; project-mgmt/src/test/java/com/huawei/cangjie/projectmgmt/
 *       sync/upgrade/impl/CangjieUpgradeOwnershipRegressionTest.java
 *   java -cp &lt;out&gt; com.huawei.cangjie.projectmgmt.sync.upgrade.impl.CangjieUpgradeOwnershipRegressionTest
 * </pre>
 * The process exits with a non-zero status and lists every failed assertion.
 *
 * @since 2026
 */
public final class CangjieUpgradeOwnershipRegressionTest {
    private static final System.Logger LOGGER = System.getLogger(CangjieUpgradeOwnershipRegressionTest.class.getName());

    private static final String SOURCE_DIR =
        "project-mgmt/src/main/java/com/huawei/cangjie/projectmgmt/sync/upgrade/impl/";

    private static final String BASE_TOML_UPDATE = "CangjieBaseTomlUpdateImpl.java";

    private static final String TOML_UPDATE = "CangjieTomlUpdateImpl.java";

    private static final String INTEGRATION_UPDATE = "CangjieIntegrationUpdateImpl.java";

    /**
     * Filesystem deletion entry points. The pre-fix code used {@code Files.walk} + {@code Files.delete} and
     * {@code Files.deleteIfExists}; the other entries are the equivalent IntelliJ and commons-io helpers.
     */
    private static final List<Pattern> DELETION_APIS = List.of(
        Pattern.compile("\\bFiles\\s*\\.\\s*(delete|deleteIfExists|walk|walkFileTree)\\s*\\("),
        Pattern.compile("\\.delete\\s*\\(\\s*\\)"),
        Pattern.compile("\\bFileUtilRt?\\s*\\.\\s*(delete|deleteRecursively)\\s*\\("),
        Pattern.compile("\\bVfsUtil(Core)?\\s*\\.\\s*delete\\w*\\s*\\("),
        Pattern.compile("\\bFileUtils\\s*\\.\\s*(forceDelete|delete\\w*|cleanDirectory)\\s*\\("));

    /** The obsolete {@code cj_res_<module>} dependency must still be dropped from the rewritten TOML. */
    private static final List<Pattern> TOML_MIGRATION_SEMANTICS = List.of(
        Pattern.compile("\"cj_res_\""),
        Pattern.compile("\\.remove\\s*\\(\\s*resKey\\s*\\)"));

    /** The obsolete manifest entry must still be dropped from the rewritten hvigor config. */
    private static final List<Pattern> INTEGRATION_MIGRATION_SEMANTICS = List.of(
        Pattern.compile("findProperty\\s*\\(\\s*CANGJIE_BUILD_KEY\\s*\\)"),
        Pattern.compile("\\bdeletePropWithComma\\s*\\("),
        Pattern.compile("\\bwriteTextToFile\\s*\\("));

    private static final Pattern BLOCK_COMMENT = Pattern.compile("(?s)/\\*.*?\\*/");

    private int assertions;

    private int failures;

    private CangjieUpgradeOwnershipRegressionTest() {
    }

    /**
     * Entry point.
     *
     * @param args unused
     * @throws IOException if a source file cannot be read
     */
    public static void main(String[] args) throws IOException {
        CangjieUpgradeOwnershipRegressionTest test = new CangjieUpgradeOwnershipRegressionTest();
        Path root = findRepoRoot();
        LOGGER.log(System.Logger.Level.INFO, "repository root: {0}", root);
        test.assertNoDeletionApi(root, BASE_TOML_UPDATE);
        test.assertNoDeletionApi(root, TOML_UPDATE);
        test.assertNoDeletionApi(root, INTEGRATION_UPDATE);
        test.assertMigrationSemantics(root, TOML_UPDATE, TOML_MIGRATION_SEMANTICS);
        test.assertMigrationSemantics(root, INTEGRATION_UPDATE, INTEGRATION_MIGRATION_SEMANTICS);
        LOGGER.log(System.Logger.Level.INFO, "{0}/{1} assertion(s) passed", test.assertions - test.failures,
            test.assertions);
        if (test.failures > 0) {
            throw new AssertionError(test.failures + " assertion(s) failed");
        }
    }

    private void assertNoDeletionApi(Path root, String fileName) throws IOException {
        String source = readSource(root.resolve(SOURCE_DIR).resolve(fileName));
        for (Pattern api : DELETION_APIS) {
            Matcher matcher = api.matcher(source);
            if (matcher.find()) {
                fail(fileName + ":" + lineOf(source, matcher.start()) + " references deletion API \""
                    + matcher.group() + "\"");
            } else {
                pass(fileName + " does not reference " + api.pattern());
            }
        }
    }

    private void assertMigrationSemantics(Path root, String fileName, List<Pattern> required)
        throws IOException {
        String source = readSource(root.resolve(SOURCE_DIR).resolve(fileName));
        for (Pattern pattern : required) {
            if (pattern.matcher(source).find()) {
                pass(fileName + " retains " + pattern.pattern());
            } else {
                fail(fileName + " lost migration step " + pattern.pattern());
            }
        }
    }

    private void pass(String message) {
        assertions++;
        LOGGER.log(System.Logger.Level.INFO, "  ok   {0}", message);
    }

    private void fail(String message) {
        assertions++;
        failures++;
        LOGGER.log(System.Logger.Level.ERROR, "  FAIL {0}", message);
    }

    private static Path findRepoRoot() {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        while (dir != null) {
            if (Files.isRegularFile(dir.resolve("settings.gradle"))
                && Files.isRegularFile(dir.resolve("project-mgmt/build.gradle"))) {
                return dir;
            }
            dir = dir.getParent();
        }
        throw new AssertionError("repository root not found from " + System.getProperty("user.dir"));
    }

    /**
     * Reads a source file and removes comments so that prose such as "delete cangjie-build-support.tgz"
     * is not mistaken for a deletion call. Line breaks are preserved for accurate line numbers.
     *
     * @param file Java source file to read
     * @return source text without comments, preserving line breaks
     * @throws IOException if the file cannot be read
     */
    private static String readSource(Path file) throws IOException {
        String source = Files.readString(file, StandardCharsets.UTF_8);
        Matcher block = BLOCK_COMMENT.matcher(source);
        StringBuilder withoutBlocks = new StringBuilder();
        while (block.find()) {
            String newlines = "\n".repeat((int) block.group().chars().filter(c -> c == '\n').count());
            block.appendReplacement(withoutBlocks, Matcher.quoteReplacement(newlines));
        }
        block.appendTail(withoutBlocks);
        StringBuilder result = new StringBuilder();
        for (String line : withoutBlocks.toString().split("\n", -1)) {
            int comment = line.indexOf("//");
            result.append(comment >= 0 ? line.substring(0, comment) : line).append('\n');
        }
        return result.toString();
    }

    private static int lineOf(String source, int offset) {
        return (int) source.substring(0, offset).chars().filter(c -> c == '\n').count() + 1;
    }
}
