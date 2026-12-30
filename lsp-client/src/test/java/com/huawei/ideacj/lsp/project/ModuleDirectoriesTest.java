/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.ideacj.lsp.project;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Tests module keys and dependency resolution for directory aliases and missing modules.
 *
 * @since 2026/12/29
 */
public class ModuleDirectoriesTest {
    /**
     * Creates an isolated directory tree for each test and removes it afterwards.
     */
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    private final ModuleDirectories directories = new ModuleDirectories();

    @Test
    public void aliasesReuseOriginalModulePath() throws IOException {
        Path root = temporary.newFolder("entry").toPath();
        String first = directories.resolve(root.toString());
        assertEquals(root.toString(), first);
        assertEquals(first, directories.resolve(link(root.resolveSibling("one"), root).toString()));
        assertEquals(first, directories.resolve(link(root.resolveSibling("two"), root).toString()));
    }

    @Test
    public void preservesFirstAliasWhenRealPathAppearsLater() throws IOException {
        Path root = temporary.newFolder("entry").toPath();
        Path alias = link(root.resolveSibling("alias"), root);
        assertEquals(alias.toString(), directories.resolve(alias.toString()));
        assertEquals(alias.toString(), directories.resolve(root.toString()));
        assertEquals(root.toString(), new ModuleDirectories().resolve(root.toString()));
    }

    @Test
    public void resolvesSiblingFromPhysicalModuleWhenReachedThroughNestedAlias() throws IOException {
        Path first = temporary.newFolder("first").toPath();
        Path second = temporary.newFolder("second").toPath();
        Path alias = link(first.resolve("alias"), second);
        String root = directories.resolve(first.toString());
        String child = directories.resolve(alias.toString());
        Path parent = ModuleDirectories.dependencyBase(child).resolve("../first").normalize();
        assertEquals(root, directories.resolve(parent.toString()));
    }

    @Test
    public void referencesMatchModuleKeysRegardlessOfTrailingSeparatorOrder() throws IOException {
        Path module = temporary.newFolder("module").toPath();
        String path = module.toString();
        String withSlash = path + "/";
        assertEquals(path, directories.resolve(withSlash));
        assertEquals(path, directories.resolve(path));
        ModuleDirectories other = new ModuleDirectories();
        assertEquals(path, other.resolve(path));
        assertEquals(path, other.resolve(withSlash));
    }

    @Test
    public void keepsDistinctSiblingModules() throws IOException {
        Path first = temporary.newFolder("first").toPath();
        Path second = temporary.newFolder("second").toPath();
        assertNotEquals(directories.resolve(first.toString()), directories.resolve(second.toString()));
        assertEquals(second.toString(), directories.resolve(first.resolve("../second").toString()));
    }

    @Test
    public void fallsBackToNormalizedIdentityForMissingModule() {
        Path missing = temporary.getRoot().toPath().resolve("missing");
        assertEquals(directories.resolve(missing.toString()),
                directories.resolve(missing.resolveSibling("other/../missing").toString()));
    }

    private Path link(Path alias, Path target) throws IOException {
        try {
            return Files.createSymbolicLink(alias, target);
        } catch (FileSystemException | UnsupportedOperationException e) {
            Assume.assumeNoException("Symbolic links unavailable", e);
            throw e;
        }
    }
}
