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
 */
public final class ModuleDirectories {
    private final Map<Path, String> firstPaths = new HashMap<>();

    /**
     * Use physical identity for lookup but retain the first path exposed to the language server.
     */
    public String resolve(String directory) {
        // Module keys use Path.toString(), which removes redundant trailing separators.
        return firstPaths.computeIfAbsent(dependencyBase(directory), ignored -> Path.of(directory).toString());
    }

    /**
     * Resolve the module before applying relative dependencies such as ../sibling.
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
