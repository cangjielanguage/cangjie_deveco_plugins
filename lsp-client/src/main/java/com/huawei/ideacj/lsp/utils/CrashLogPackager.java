/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.ideacj.lsp.utils;

import static com.huawei.ideacj.lsp.utils.PathConstants.CANGJIE_CACHE_DIR;
import static com.huawei.ideacj.lsp.utils.PathConstants.DOT_DEVECO_DIR;
import static com.huawei.ideacj.lsp.utils.PathConstants.DOT_IDEA_DIR;
import static com.huawei.ideacj.lsp.utils.PathConstants.LOG_DIR;

import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Package the lsp log of the project whose language server crashed into the IDE log directory.
 * <p>
 * The source is the project-private lsp log of the triggering project and the target is a directory
 * below the IDE log directory that belongs to that project only. Both are derived from the project
 * on every call, so no state is shared between projects. The IDE global log is never read and
 * symbolic links are never followed: a crash in one project can neither collect nor overwrite the
 * diagnostics of another project, and nothing is ever written into a shared project directory.
 *
 * @since 2025-03-06
 */
public class CrashLogPackager {
    private static final Logger LOG = Logger.getInstance(CrashLogPackager.class);

    private static final String LSP_LOG = "log.txt";

    private static final String CRASH_LOG_ZIP = "crash_log.zip";

    /**
     * Directory below the IDE log directory that holds the crash archives of all projects,
     * one sub directory per project.
     */
    private static final String CRASH_LOG_DIR = "cangjie-crash";

    /**
     * Length of the digest of the project path that keeps the archive directory of a project unique.
     */
    private static final int PROJECT_DIGEST_LENGTH = 16;

    /**
     * Upper bound of the project name kept in the archive directory name.
     */
    private static final int PROJECT_NAME_LIMIT = 64;

    /**
     * Info message of a packaged crash log; it is a constant so that it never leaks a path.
     */
    private static final String PACKAGED_INFO = "Cangjie language server crashed, the lsp log of the project "
            + "is packaged into the IDE log directory";

    /**
     * Project-private lsp log directory: {@code <project>/.idea/.deveco/cangjie/log}
     *
     * @param projectDir the project directory
     * @return the lsp log directory of the project, the source of the crash archive
     */
    @NotNull
    public static Path projectLogDir(@NotNull Path projectDir) {
        return projectDir.resolve(DOT_IDEA_DIR).resolve(DOT_DEVECO_DIR).resolve(CANGJIE_CACHE_DIR).resolve(LOG_DIR);
    }

    /**
     * Archive directory of one project below the IDE log directory:
     * {@code <ideLogDir>/cangjie-crash/<project name>-<digest of the project path>}.
     * <p>
     * The digest keeps projects that share a directory name apart, so the archives of different
     * projects never share a directory.
     *
     * @param ideLogDir the IDE log directory
     * @param projectDir the directory of the project that owns the archive
     * @return the directory that holds {@code crash_log.zip} of the project
     */
    @NotNull
    public static Path crashLogDir(@NotNull Path ideLogDir, @NotNull Path projectDir) {
        Path normalized = projectDir.toAbsolutePath().normalize();
        Path fileName = normalized.getFileName();
        String name = fileName == null ? "" : fileName.toString().replaceAll("[^A-Za-z0-9._-]", "_");
        if (name.length() > PROJECT_NAME_LIMIT) {
            name = name.substring(0, PROJECT_NAME_LIMIT);
        }
        return ideLogDir.resolve(CRASH_LOG_DIR).resolve(name + "-" + projectDigest(normalized));
    }

    /**
     * Package the lsp log of the given project into the archive directory of that project below
     * the IDE log directory.
     *
     * @param project the project whose language server crashed; nothing happens when it is {@code null}
     *                or has no base path, or when the IDE log directory is not available
     */
    public static void packageLogFiles(@Nullable Project project) {
        packageLogFiles(project, ideLogDir());
    }

    /**
     * Package the lsp log of the given project into the archive directory of that project below
     * the given IDE log directory.
     *
     * @param project the project whose language server crashed; nothing happens when it is {@code null}
     *                or has no base path
     * @param ideLogDir the IDE log directory; nothing happens when it is {@code null}, the archive is
     *                  never written into the project instead
     */
    public static void packageLogFiles(@Nullable Project project, @Nullable Path ideLogDir) {
        if (project == null || project.getBasePath() == null || ideLogDir == null) {
            return;
        }
        Path projectDir = Paths.get(project.getBasePath());
        packageLogFiles(projectLogDir(projectDir), projectDir, ideLogDir);
    }

    /**
     * Package the lsp log found in {@code lspLogDir} into {@code crashLogDir(ideLogDir, projectDir)}.
     * <p>
     * The archive is written only when the log directory really lives inside {@code projectDir} (a link
     * to another location is refused), the log is a regular file rather than a link and the archive
     * directory really lives inside {@code ideLogDir}. The archive itself is never written through a
     * symbolic link.
     *
     * @param lspLogDir the project-private lsp log directory, the source of the archive
     * @param projectDir the directory of the project that owns {@code lspLogDir}
     * @param ideLogDir the IDE log directory, the root of the archive location
     */
    public static void packageLogFiles(@Nullable Path lspLogDir, @Nullable Path projectDir,
        @Nullable Path ideLogDir) {
        if (lspLogDir == null || projectDir == null || ideLogDir == null) {
            return;
        }
        try {
            packageLog(lspLogDir, projectDir, ideLogDir);
        } catch (IOException e) {
            LOG.error(e);
        }
    }

    @Nullable
    private static Path ideLogDir() {
        try {
            String logPath = PathManager.getLogPath();
            if (logPath == null || logPath.isBlank()) {
                LOG.warn("Cangjie crash log is not packaged: the IDE log directory is unknown");
                return null;
            }
            return Paths.get(logPath);
        } catch (IllegalStateException | InvalidPathException | SecurityException e) {
            LOG.warn("Cangjie crash log is not packaged: the IDE log directory is not available", e);
            return null;
        }
    }

    private static void packageLog(Path lspLogDir, Path projectDir, Path ideLogDir) throws IOException {
        if (!Files.isDirectory(lspLogDir)) {
            return;
        }
        Path logDir = lspLogDir.toRealPath();
        if (!logDir.startsWith(projectDir.toRealPath())) {
            LOG.warn("Cangjie lsp log directory is outside of the project, crash log is not packaged: " + logDir);
            return;
        }

        Path logFile = logDir.resolve(LSP_LOG);
        if (!Files.isRegularFile(logFile, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }

        Path archiveDir = archiveDir(ideLogDir, projectDir);
        if (archiveDir == null) {
            return;
        }
        Path storeFile = archiveDir.resolve(CRASH_LOG_ZIP);
        if (Files.isSymbolicLink(storeFile)) {
            Files.deleteIfExists(storeFile);
        }
        storeFile.toFile().deleteOnExit();
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(storeFile,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE))) {
            writeLog(logFile, zos);
        }
        LOG.info(PACKAGED_INFO);
    }

    /**
     * Create and return the archive directory of the project below the IDE log directory, or
     * {@code null} when the IDE log directory is missing or the archive directory is or leads to
     * anything but a plain child of the shared crash log root, for example the archive directory
     * of another project.
     *
     * @param ideLogDir the IDE log directory, the root of the archive location
     * @param projectDir the directory of the project that owns the archive
     * @return the archive directory of the project, or {@code null} when it is not a plain child of the
     *         crash log root below the IDE log directory
     * @throws IOException when the crash log root or the archive directory cannot be created or resolved
     */
    @Nullable
    private static Path archiveDir(Path ideLogDir, Path projectDir) throws IOException {
        if (!Files.isDirectory(ideLogDir)) {
            LOG.warn("Cangjie crash log is not packaged: the IDE log directory does not exist: " + ideLogDir);
            return null;
        }
        Path realIdeLogDir = ideLogDir.toRealPath();
        Path crashLogRoot = ideLogDir.resolve(CRASH_LOG_DIR);
        Path archiveDir = crashLogDir(ideLogDir, projectDir);
        if (Files.isSymbolicLink(crashLogRoot) || Files.isSymbolicLink(archiveDir)) {
            LOG.warn("Cangjie crash log directory is a symbolic link, crash log is not packaged: " + archiveDir);
            return null;
        }
        Files.createDirectories(crashLogRoot);
        Path realCrashLogRoot = crashLogRoot.toRealPath();
        if (!realCrashLogRoot.startsWith(realIdeLogDir)) {
            LOG.warn("Cangjie crash log root is outside of the IDE log directory, crash log is not packaged: "
                    + crashLogRoot);
            return null;
        }
        Files.createDirectories(archiveDir);
        if (!archiveDir.toRealPath().equals(realCrashLogRoot.resolve(archiveDir.getFileName()))) {
            LOG.warn("Cangjie crash log directory leads to another location, crash log is not packaged: "
                    + archiveDir);
            return null;
        }
        return archiveDir;
    }

    @NotNull
    private static String projectDigest(Path projectDir) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(projectDir.toString().getBytes(
                StandardCharsets.UTF_8));
            StringBuilder builder = new StringBuilder();
            for (int i = 0; i < digest.length && builder.length() < PROJECT_DIGEST_LENGTH; i++) {
                builder.append(Character.forDigit((digest[i] >>> 4) & 0xF, 16));
                builder.append(Character.forDigit(digest[i] & 0xF, 16));
            }
            return builder.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
    }

    private static void writeLog(Path file, ZipOutputStream zos) throws IOException {
        try (InputStream fis = Files.newInputStream(file)) {
            ZipEntry zipEntry = new ZipEntry(file.getFileName().toString());
            zos.putNextEntry(zipEntry);

            byte[] buffer = new byte[1024];
            int length;
            while ((length = fis.read(buffer)) >= 0) {
                zos.write(buffer, 0, length);
            }
            zos.closeEntry();
        }
    }
}
