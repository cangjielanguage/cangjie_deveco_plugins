/*
 * Copyright (c) Huawei Technologies Co., Ltd. 2026-2026. All rights reserved.
 * This source file is part of the Cangjie project, licensed under Apache-2.0
 * with Runtime Library Exception.
 *
 * See https://cangjie-lang.cn/pages/LICENSE for license information.
 */

package com.huawei.ideacj.notification;

import static com.huawei.ideacj.lsp.utils.CommonUtils.renameLspBuildPath;
import static com.huawei.ideacj.lsp.utils.LspConfigUtils.removeEditorListeners;
import static org.wso2.lsp4intellij.utils.FileUtils.getAllOpenedEditors;

import com.huawei.cangjie.projectmgmt.utils.FileUtils;
import com.huawei.deveco.projectmodel.ohos.model.ProjectModel;
import com.huawei.deveco.projectmodel.ohos.model.ProjectModelManager;
import com.huawei.ideacj.lsp.extend.ExtendRequestManager;
import com.huawei.ideacj.lsp.launcher.CangjieCommandsServerDefinition;
import com.huawei.ideacj.lsp.launcher.CangjieCompileBuildListener;
import com.huawei.ideacj.lsp.utils.CangjieCommandExecutor;
import com.huawei.ideacj.lsp.utils.CommonUtils;
import com.huawei.ideacj.lsp.utils.LSPThreadPoolManager;
import com.huawei.ideacj.lsp.utils.PathConstants;
import com.huawei.ideacj.sync.CangjieModulePreSyncImpl;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.TextEditor;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.EditorNotificationPanel;
import com.intellij.ui.EditorNotificationProvider;
import com.intellij.ui.EditorNotifications;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.wso2.lsp4intellij.IntellijLanguageClient;
import org.wso2.lsp4intellij.client.languageserver.ServerStatus;
import org.wso2.lsp4intellij.client.languageserver.wrapper.LanguageServerWrapper;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import javax.swing.JComponent;

/**
 * Cangjie Editor Notification Provider
 * notify user restart lsp when cjpm.toml was edited
 *
 * @since 2023-12-28
 */
public class CangjieEditorNotificationProvider implements EditorNotificationProvider, DumbAware {
    /**
     * cjpm.toml that still awaits a sync; stored per project so concurrently changed projects never share it
     */
    private static final Key<VirtualFile> CHANGED_FILE = Key.create("cangjie.changed.cjpm.toml");

    /**
     * Records the changed cjpm.toml of one project.
     *
     * @param project project that owns the file
     * @param file changed cjpm.toml, {@code null} clears the record of the project
     */
    public static void setChangedFile(Project project, VirtualFile file) {
        project.putUserData(CHANGED_FILE, file);
    }

    /**
     * Gets the changed cjpm.toml recorded for a project.
     *
     * @param project project that owns the file
     * @return the changed file, {@code null} when nothing awaits a sync
     */
    @Nullable
    public static VirtualFile getChangedFile(Project project) {
        return project.getUserData(CHANGED_FILE);
    }

    @Override
    @Nullable
    public Function<? super @NotNull FileEditor, ? extends @Nullable JComponent> collectNotificationData(
            @NotNull Project project, @NotNull VirtualFile file) {
        return fileEditor -> {
            if (!(fileEditor instanceof TextEditor)) {
                return null;
            }
            if (!PathConstants.CJPM_FILE.equals(file.getName()) || !file.equals(getChangedFile(project))) {
                return null;
            }
            return new MyNotificationPanel(project, file);
        };
    }

    private class MyNotificationPanel extends EditorNotificationPanel {
        private final Project project;

        private final VirtualFile file;

        /**
         * MyNotificationPanel
         * create notificationPanel info for one file of one project
         *
         * @param project project that owns the changed file
         * @param file changed cjpm.toml
         */
        public MyNotificationPanel(Project project, VirtualFile file) {
            this.project = project;
            this.file = file;
            setText("The cjpm.toml file has been modified, "
                    + "a project sync may be necessary for the IDE to work properly.");
            createActionLabel("Sync Now", this::syncNow);
        }

        private void syncNow() {
            if (!file.equals(getChangedFile(project))) {
                return;
            }
            Document document = FileDocumentManager.getInstance().getDocument(file);
            if (document == null) {
                return;
            }
            FileDocumentManager.getInstance().saveDocument(document);
            file.refresh(false, false);
            setChangedFile(project, null);
            EditorNotifications.getInstance(project).updateAllNotifications();
            ProjectModel projectModel = ProjectModelManager.getInstance().getTargetProjectModel(project);
            if (projectModel != null) {
                FileUtils.removeStdxAttribute(projectModel);
            }
            CangjieCommandExecutor.executeCommand(project, CangjieModulePreSyncImpl.MANUAL_UPDATE_COMMAND,
                true, "cjpm update", result -> {
                    Set<LanguageServerWrapper> lspWrappers = IntellijLanguageClient.getProjectToLanguageWrappers()
                        .get(org.wso2.lsp4intellij.utils.FileUtils.projectToUri(project));
                    if (lspWrappers == null) {
                        return;
                    }
                    checkLspStatus(lspWrappers);
                });
        }

        private void checkLspStatus(Set<LanguageServerWrapper> lspWrappers) {
            boolean isStopLsp = false;
            ExtendRequestManager requestManager = null;
            for (LanguageServerWrapper lspWrapper : lspWrappers) {
                if (!(lspWrapper.serverDefinition instanceof CangjieCommandsServerDefinition)) {
                    continue;
                }
                if (!ServerStatus.INITIALIZED.equals(lspWrapper.getStatus())) {
                    continue;
                }
                if (lspWrapper.getRequestManager() instanceof ExtendRequestManager) {
                    requestManager = ((ExtendRequestManager) lspWrapper.getRequestManager());
                    requestManager.setRestarting(true);
                }
                removeEditorListeners(lspWrapper);
                lspWrapper.stop(true);
                List<Editor> allOpenedEditors = getAllOpenedEditors(project);
                allOpenedEditors.forEach(IntellijLanguageClient::editorClosed);
                isStopLsp = true;
                break;
            }
            if (isStopLsp) {
                Path lspBuildTempPath = renameLspBuildPath(project);
                CangjieCompileBuildListener.preStartLsp(project);
                ExtendRequestManager finalRequestManager = requestManager;
                LSPThreadPoolManager.pool(() -> {
                    IntellijLanguageClient.initProjectConnections(project);
                    if (finalRequestManager != null) {
                        finalRequestManager.setRestarting(false);
                    }
                });
                CommonUtils.tryDeleteDirectory(lspBuildTempPath);
            }
        }
    }
}
