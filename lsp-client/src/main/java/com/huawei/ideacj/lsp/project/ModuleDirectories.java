/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.ideacj.lsp.project;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * Keeps dependency references and module keys consistent within one traversal.
 *
 * @since 2026/12/29
 */
public final class ModuleDirectories {
    private final Map<Path, String> firstPaths = new HashMap<>();

    /**
     * Reuses the first module key for all paths that identify the same directory.
     *
     * @param directory module directory as encountered during traversal
     * @return the first path for this directory formatted as a module key without redundant trailing separators
     */
    public String resolve(String directory) {
        // Module keys use Path.toString(), which removes redundant trailing separators.
        return firstPaths.computeIfAbsent(dependencyBase(directory), ignored -> Path.of(directory).toString());
    }

    /**
     * Resolves the base directory for relative dependencies such as {@code ../sibling}.
     *
     * @param directory module directory that declares the dependencies
     * @return the real path, or the normalized absolute path if the real path cannot be resolved
     */
    public static Path dependencyBase(String directory) {
        Path path = Path.of(directory);
        try {
            return path.toRealPath();
        } catch (IOException | SecurityException e) {
            // Missing dependencies can still be represented in the module graph.
            return path.toAbsolutePath().normalize();
        }
    }
}
