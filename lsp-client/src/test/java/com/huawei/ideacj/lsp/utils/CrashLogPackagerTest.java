/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.ideacj.lsp.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.intellij.openapi.project.Project;

import org.junit.After;
import org.junit.Assume;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Regression test for DE-SEC-09: the crash log packager must only package the lsp log of the project
 * whose language server crashed, into an archive directory of that same project below the IDE log
 * directory; nothing is written into a project or into the IDE global log.
 * <p>
 * Two projects are simulated with distinct markers in their lsp logs and in a global log; the packaging
 * flow is driven for both projects in turn and the archive location and manifest are checked.
 *
 * @since 2026
 */
public class CrashLogPackagerTest {
    private static final int LINK_TIMEOUT_SECONDS = 10;

    private static final String LSP_LOG = "log.txt";

    private static final String CRASH_LOG_ZIP = "crash_log.zip";

    private static final String MARKER_A = "LSP-LOG-PROJECT-A";

    private static final String MARKER_B = "LSP-LOG-PROJECT-B";

    private static final String MARKER_A_AGAIN = "LSP-LOG-PROJECT-A-SECOND-CRASH";

    private static final String MARKER_GLOBAL = "IDE-GLOBAL-LOG";

    private static final String MARKER_VICTIM = "VICTIM-CONTENT";

    private Path root;

    private Path projectA;

    private Path projectB;

    private Path ideLogDir;

    private Path globalLogDir;

    /** Directory links created by a test, removed first so that the clean up never walks through them. */
    private final List<Path> directoryLinks = new ArrayList<>();

    @After
    public void tearDown() throws IOException {
        for (Path link : directoryLinks) {
            Files.deleteIfExists(link);
        }
        if (root == null) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    // best effort: the temp directory is cleaned by the operating system as well
                }
            });
        }
    }

    private void createTwoProjects() throws IOException {
        root = Files.createTempDirectory("cj-crash-log-");
        projectA = Files.createDirectories(root.resolve("projectA"));
        projectB = Files.createDirectories(root.resolve("projectB"));
        ideLogDir = Files.createDirectories(root.resolve("ide-log"));
        globalLogDir = Files.createDirectories(root.resolve("ide-global-log"));
        writeLog(projectA, MARKER_A);
        writeLog(projectB, MARKER_B);
        Files.write(globalLogDir.resolve("idea.log"), MARKER_GLOBAL.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Drives the packaging flow for one project directory.
     *
     * @param project project directory whose log should be packaged
     */
    private void packageOf(Path project) {
        CrashLogPackager.packageLogFiles(CrashLogPackager.projectLogDir(project), project, ideLogDir);
    }

    private static void writeLog(Path project, String marker) throws IOException {
        Files.createDirectories(CrashLogPackager.projectLogDir(project));
        Files.write(CrashLogPackager.projectLogDir(project).resolve(LSP_LOG), marker.getBytes(StandardCharsets.UTF_8));
    }

    private Path archiveOf(Path project) {
        return CrashLogPackager.crashLogDir(ideLogDir, project).resolve(CRASH_LOG_ZIP);
    }

    private static List<String> entriesOf(Path zip) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipFile file = new ZipFile(zip.toFile())) {
            file.stream().map(ZipEntry::getName).sorted().forEach(names::add);
        }
        return names;
    }

    private static String contentOf(Path zip, String entry) throws IOException {
        try (ZipFile file = new ZipFile(zip.toFile())) {
            ZipEntry zipEntry = file.getEntry(entry);
            assertNotNull("entry " + entry + " in " + zip, zipEntry);
            try (InputStream is = file.getInputStream(zipEntry)) {
                return new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
        }
    }

    private static List<Path> crashArchivesUnder(Path dir) throws IOException {
        List<Path> archives = new ArrayList<>();
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.filter(p -> p.getFileName() != null && CRASH_LOG_ZIP.equals(p.getFileName().toString()))
                    .forEach(archives::add);
        }
        return archives;
    }

    private static List<Path> sorted(List<Path> paths) {
        List<Path> copy = new ArrayList<>(paths);
        copy.sort(Comparator.naturalOrder());
        return copy;
    }

    private static Project projectWithBasePath(Path basePath) {
        Object instance = Proxy.newProxyInstance(Project.class.getClassLoader(), new Class<?>[] {Project.class},
                (proxy, method, args) -> {
                    if ("getBasePath".equals(method.getName())) {
                        return basePath.toAbsolutePath().toString();
                    }
                    if ("toString".equals(method.getName())) {
                        return "Project(" + basePath + ")";
                    }
                    if ("hashCode".equals(method.getName())) {
                        return System.identityHashCode(proxy);
                    }
                    if ("equals".equals(method.getName())) {
                        return proxy == args[0];
                    }
                    Class<?> returnType = method.getReturnType();
                    if (returnType == boolean.class) {
                        return false;
                    }
                    return null;
                });
        if (instance instanceof Project project) {
            return project;
        }
        throw new AssertionError("Expected a Project proxy");
    }

    @Test
    public void testArchiveDirectoryIsPrivateToTheIdeAndToOneProject() throws IOException {
        createTwoProjects();
        Path dirA = CrashLogPackager.crashLogDir(ideLogDir, projectA);
        Path dirB = CrashLogPackager.crashLogDir(ideLogDir, projectB);

        assertTrue(dirA.startsWith(ideLogDir.resolve("cangjie-crash")));
        assertTrue(dirA.getFileName().toString().startsWith("projectA-"));
        assertNotEquals("projects never share an archive directory", dirA, dirB);
        assertNotEquals("projects with the same name never share an archive directory",
                CrashLogPackager.crashLogDir(ideLogDir, root.resolve("x").resolve("same")),
                CrashLogPackager.crashLogDir(ideLogDir, root.resolve("y").resolve("same")));
        assertEquals("the archive directory is stable for a project", dirA,
                CrashLogPackager.crashLogDir(ideLogDir, projectA));
        assertFalse("the project directory is never the archive location", dirA.startsWith(projectA));
    }

    @Test
    public void testPackagesOnlyTheLogOfTheTriggeringProject() throws IOException {
        createTwoProjects();
        Path logDirA = CrashLogPackager.projectLogDir(projectA);
        Path logDirB = CrashLogPackager.projectLogDir(projectB);

        // project A crashes, then project B, then project A again: every archive must stay with its owner
        CrashLogPackager.packageLogFiles(logDirA, projectA, ideLogDir);
        CrashLogPackager.packageLogFiles(logDirB, projectB, ideLogDir);
        CrashLogPackager.packageLogFiles(logDirA, projectA, ideLogDir);

        Path zipA = archiveOf(projectA);
        Path zipB = archiveOf(projectB);
        assertTrue("archive of project A", Files.isRegularFile(zipA));
        assertTrue("archive of project B", Files.isRegularFile(zipB));
        assertEquals("archive of A holds only the lsp log of A", List.of(LSP_LOG), entriesOf(zipA));
        assertEquals(MARKER_A, contentOf(zipA, LSP_LOG));
        assertEquals("archive of B holds only the lsp log of B", List.of(LSP_LOG), entriesOf(zipB));
        assertEquals(MARKER_B, contentOf(zipB, LSP_LOG));

        // the global log is not packaged, no archive is left in a project and none is written anywhere else
        assertFalse(Files.exists(globalLogDir.resolve(CRASH_LOG_ZIP)));
        assertTrue("project A holds no archive", crashArchivesUnder(projectA).isEmpty());
        assertTrue("project B holds no archive", crashArchivesUnder(projectB).isEmpty());
        assertEquals(sorted(List.of(zipA, zipB)), sorted(crashArchivesUnder(ideLogDir)));
        assertEquals(sorted(List.of(zipA, zipB)), sorted(crashArchivesUnder(root)));
    }

    @Test
    public void testProjectApiKeepsTwoProjectsIsolated() throws IOException {
        createTwoProjects();
        Project a = projectWithBasePath(projectA);
        Project b = projectWithBasePath(projectB);

        CrashLogPackager.packageLogFiles(b, ideLogDir);
        CrashLogPackager.packageLogFiles(a, ideLogDir);

        Path zipA = archiveOf(projectA);
        Path zipB = archiveOf(projectB);
        assertEquals(MARKER_A, contentOf(zipA, LSP_LOG));
        assertEquals(MARKER_B, contentOf(zipB, LSP_LOG));
        assertFalse("B never receives the log of A", contentOf(zipB, LSP_LOG).contains(MARKER_A));
        assertFalse("A never receives the log of B", contentOf(zipA, LSP_LOG).contains(MARKER_B));
        assertEquals(2, crashArchivesUnder(ideLogDir).size());
        assertTrue("no archive is written into a project", crashArchivesUnder(projectA).isEmpty()
                && crashArchivesUnder(projectB).isEmpty());
    }

    @Test
    public void testIgnoresMissingProjectOrLogDirectory() throws IOException {
        createTwoProjects();
        Path logDirA = CrashLogPackager.projectLogDir(projectA);

        CrashLogPackager.packageLogFiles(null);
        CrashLogPackager.packageLogFiles(projectWithBasePath(projectA), null);
        CrashLogPackager.packageLogFiles(null, projectA, ideLogDir);
        CrashLogPackager.packageLogFiles(logDirA, null, ideLogDir);
        CrashLogPackager.packageLogFiles(logDirA, projectA, null);
        CrashLogPackager.packageLogFiles(projectB.resolve("missing-log-dir"), projectB, ideLogDir);
        CrashLogPackager.packageLogFiles(projectWithBasePath(root.resolve("missing-project")), ideLogDir);

        assertTrue("nothing is packaged without a project log or without the IDE log directory",
                crashArchivesUnder(root).isEmpty());
        assertFalse("without the IDE log directory the archive does not fall back to the project",
                Files.exists(logDirA.resolve(CRASH_LOG_ZIP)));
    }

    @Test
    public void testDoesNotFallBackToTheProjectWithoutIdeLogDirectory() throws IOException {
        createTwoProjects();
        Path missingIdeLogDir = root.resolve("missing-ide-log");

        CrashLogPackager.packageLogFiles(projectWithBasePath(projectA), missingIdeLogDir);

        assertFalse("the IDE log directory is not created by the plugin", Files.exists(missingIdeLogDir));
        assertTrue("no archive is written anywhere", crashArchivesUnder(root).isEmpty());
        assertFalse("the archive does not fall back to the project",
                Files.exists(CrashLogPackager.projectLogDir(projectA).resolve(CRASH_LOG_ZIP)));
    }

    @Test
    public void testRepackagesTheSameProjectIntoTheSameArchive() throws IOException {
        createTwoProjects();
        Path zipA = archiveOf(projectA);
        Files.createDirectories(zipA.getParent());
        Files.write(zipA, "stale".getBytes(StandardCharsets.UTF_8));

        packageOf(projectA);
        assertEquals(List.of(LSP_LOG), entriesOf(zipA));
        assertEquals(MARKER_A, contentOf(zipA, LSP_LOG));

        // a second crash of the same project refreshes the archive in place
        writeLog(projectA, MARKER_A_AGAIN);
        packageOf(projectA);
        assertEquals(List.of(LSP_LOG), entriesOf(zipA));
        assertEquals(MARKER_A_AGAIN, contentOf(zipA, LSP_LOG));
        assertEquals("still exactly one archive for the project", List.of(zipA), crashArchivesUnder(ideLogDir));
    }

    @Test
    public void testRefusesLogFileLinkedFromAnotherProject() throws IOException {
        createTwoProjects();
        Path logDirA = CrashLogPackager.projectLogDir(projectA);
        Path logA = logDirA.resolve(LSP_LOG);
        Files.delete(logA);
        assumeSymbolicLink(logA, CrashLogPackager.projectLogDir(projectB).resolve(LSP_LOG));

        packageOf(projectA);
        packageOf(projectB);

        assertFalse("no archive is created from a linked log", Files.exists(archiveOf(projectA)));
        assertEquals("the linked project still gets its own archive", MARKER_B,
                contentOf(archiveOf(projectB), LSP_LOG));
    }

    @Test
    public void testDoesNotWriteThroughLinkedArchive() throws IOException {
        createTwoProjects();
        Path zipA = archiveOf(projectA);
        Files.createDirectories(zipA.getParent());
        Path victim = Files.write(root.resolve("victim.txt"), MARKER_VICTIM.getBytes(StandardCharsets.UTF_8));
        assumeSymbolicLink(zipA, victim);

        packageOf(projectA);

        assertEquals("the link target is left untouched", MARKER_VICTIM,
                Files.readString(victim, StandardCharsets.UTF_8));
        assertFalse("the archive is a regular file after packaging", Files.isSymbolicLink(zipA));
        assertEquals(MARKER_A, contentOf(zipA, LSP_LOG));
    }

    @Test
    public void testRefusesLogDirectoryLinkedIntoAnotherProject() throws IOException {
        createTwoProjects();
        Path logDirA = CrashLogPackager.projectLogDir(projectA);
        Path logDirB = CrashLogPackager.projectLogDir(projectB);
        Files.delete(logDirB.resolve(LSP_LOG));
        Files.delete(logDirB);
        assumeDirectoryLink(logDirB, logDirA);

        packageOf(projectB);

        assertFalse("a crash in B must not create the archive of A", Files.exists(archiveOf(projectA)));
        assertTrue(crashArchivesUnder(ideLogDir).isEmpty());

        packageOf(projectA);
        assertEquals(MARKER_A, contentOf(archiveOf(projectA), LSP_LOG));
    }

    @Test
    public void testRefusesArchiveDirectoryLinkedToAnotherProject() throws IOException {
        createTwoProjects();
        packageOf(projectB);
        Path zipB = archiveOf(projectB);
        Path dirA = CrashLogPackager.crashLogDir(ideLogDir, projectA);
        Files.createDirectories(dirA.getParent());
        assumeDirectoryLink(dirA, CrashLogPackager.crashLogDir(ideLogDir, projectB));

        packageOf(projectA);

        // remove the link itself before looking for archives, so that the archive of B is not listed twice
        Files.deleteIfExists(dirA);
        assertEquals("a crash in A must not overwrite the archive of B", MARKER_B, contentOf(zipB, LSP_LOG));
        assertEquals(List.of(LSP_LOG), entriesOf(zipB));
        assertEquals("only the archive of B exists", List.of(zipB), sorted(crashArchivesUnder(root)));
    }

    private static void assumeSymbolicLink(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            Assume.assumeNoException("symbolic links are not available on this machine", e);
        }
        assertTrue(Files.isSymbolicLink(link));
    }

    /**
     * Links a directory to another directory: by a symbolic link, or on Windows without the privilege to
     * create one by a junction, which {@code Files.isSymbolicLink} does not report either.
     *
     * @param link path of the directory link to create
     * @param target existing directory the link must resolve to
     * @throws IOException if the junction process cannot start or the link cannot be verified
     */
    private void assumeDirectoryLink(Path link, Path target) throws IOException {
        try {
            Files.createSymbolicLink(link, target);
        } catch (UnsupportedOperationException | IOException | SecurityException e) {
            if (!System.getProperty("os.name").toLowerCase(Locale.ROOT).startsWith("windows")) {
                Assume.assumeNoException("symbolic links are not available on this machine", e);
            }
            Process junction = new ProcessBuilder("cmd", "/c", "mklink", "/J", link.toString(), target.toString())
                    .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            try {
                junction.onExit().orTimeout(LINK_TIMEOUT_SECONDS, TimeUnit.SECONDS).join();
                Assume.assumeTrue("directory links are not available on this machine", Files.exists(link));
            } finally {
                if (junction.isAlive()) {
                    junction.destroyForcibly();
                }
            }
        }
        directoryLinks.add(link);
        assertTrue("the link resolves to the linked directory", Files.isSameFile(link, target));
    }
}
