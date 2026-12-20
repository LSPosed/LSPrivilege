#!/usr/bin/env python3
"""Generate and verify the Kotlin Clean Architecture D0 characterization data.

The tool is intentionally the single operational entry for D0.  Inventory and
verification are host-only; capture is the only subcommand that may manage the
dedicated read-only AVD.  Production sources are never modified.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import os
from pathlib import Path
import re
import shutil
import signal
import subprocess
import sys
import tarfile
import tempfile
import time
from typing import Iterable, Sequence


ARCHITECTURE_RULES = (
    "ui-implementation-dependency",
    "data-backend-concrete-implementation",
    "core-concrete-backend-implementation",
    "backend-data-cve-reverse-dependency",
    "backend-declaration-concrete-implementation",
    "backend-composition-boundary",
    "runhost-owner-boundary",
    "backend-retired-contract",
    "backend-product-script-authority",
    "project-icon-authority",
    "runtime-reflection",
    "superseded-run-log-topology",
    "runhost-client-log-sink-owner",
    "old-aidl-transaction",
    "manual-jni-object-marshalling",
    "diagnose-native-boundary",
    "plugin-owner-boundary",
    "superseded-settings-authority",
    "core-outer-dependency",
    "retired-run-owner",
)

REFLECTION_FORBIDDEN_PREFIXES = (
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/backend/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/composition/backend/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/core/flow/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/core/run/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/core/runhost/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/log/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/backend/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/run/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/runhost/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/domain/backend/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/domain/run/",
    "androidApp/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/",
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/shizuku/",
    "androidApp/src/main/kotlin/org/lsposed/lsprivilege/shizuku/",
    "androidApp/src/main/kotlin/org/lsposed/lsprivilege/runhost/",
)
REFLECTION_FORBIDDEN_FILES = {
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/AppContainer.kt",
}


TSV_NAMES = (
    "kotlin-file-actions-v1.tsv",
    "component-api-v1.tsv",
    "ksu-ui-remove-v1.tsv",
    "ksu-exec-keep-v1.tsv",
    "ui-surface-matrix-v1.tsv",
)

KSU_TOKENS = (
    "KernelSU",
    "KSU",
    "ksuApp",
    "Natives",
    "ksud",
    "libksud",
    "/data/adb/ksu",
    "/data/adb/ksud",
    "/data/adb/modules",
    "/sys/module/ksu",
    "/sys/module/kernelsu",
    "/proc/modules",
    "late-load",
    "safe-mode",
)

KSU_IDENTIFIER_PATTERN = re.compile(r"(?<![A-Za-z0-9_])KSU(?![A-Za-z0-9_])")
KSU_SYMBOL_PATTERN = re.compile(
    r"(?<![A-Za-z0-9_])(?:ksu[A-Z_][A-Za-z0-9_]*|Kernelsu[A-Z_][A-Za-z0-9_]*)",
)


def contains_ksu_token(text: str) -> bool:
    """Return whether text contains one configured KSU token without identifier substrings."""
    return KSU_SYMBOL_PATTERN.search(text) is not None or any(
        KSU_IDENTIFIER_PATTERN.search(text) is not None
        if token == "KSU" else token in text
        for token in KSU_TOKENS
    )

DELETE_KOTLIN = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/superuser/SuperUserMaterial.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/superuser/SuperUserMiuix.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/superuser/SuperUserScreen.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/superuser/SuperUserUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/appprofile/AppProfileMaterial.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/appprofile/AppProfileMiuix.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/appprofile/AppProfileScreen.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/appprofile/AppProfileUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/appprofile/AppProfileUtils.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/sulog/SulogMaterial.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/sulog/SulogMiuix.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/sulog/SulogScreen.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/sulog/SulogUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/template/TemplateMaterial.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/template/TemplateMiuix.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/template/TemplateScreen.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/template/TemplateUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/templateeditor/TemplateEditorMaterial.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/templateeditor/TemplateEditorMiuix.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/templateeditor/TemplateEditorScreen.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/templateeditor/TemplateEditorUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/templateeditor/TemplateEditorUtils.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/executemoduleaction/ExecuteModuleActionMaterial.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/executemoduleaction/ExecuteModuleActionMiuix.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/executemoduleaction/ExecuteModuleActionScreen.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/executemoduleaction/ExecuteModuleActionUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/executemoduleaction/ExecuteModuleActionUtils.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/scriptrun/ScriptRunMaterial.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/scriptrun/ScriptRunMiuix.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/scriptrun/ScriptRunScreen.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/scriptrun/ScriptRunUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/ModuleScreen.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/ModuleUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/ShortcutType.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/BuildConfig.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/KsuApp.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/KsuService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/Natives.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/model/AppInfo.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/model/Module.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/model/ModuleUpdateInfo.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/model/TemplateInfo.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/repository/ModuleRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/repository/ModuleRepositoryImpl.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/repository/SuperUserRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/repository/SuperUserRepositoryImpl.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/repository/TemplateRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/repository/TemplateRepositoryImpl.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/script/ScriptCommand.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/script/ScriptPackage.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/script/ScriptParams.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/script/ScriptRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/data/script/ScriptRunRecord.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/theme/LSPrivilegeTheme.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/theme/ThemeSettings.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/KsuCli.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/Network.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/PinyinUtil.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/Serialization.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/ShellHighlight.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/SulogHelper.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/UidGroupUtils.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/util/module/Shortcut.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/ModuleViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/ScriptRunViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/SulogViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/SuperUserViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/TemplateViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/navigation3/IntentDispatcher.kt",
}

DELETE_AIDL = "app/src/main/aidl/org/lsposed/lsprivilege/ui/IKsuInterface.aidl"

KEEP_KOTLIN = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/PayloadScriptRenderer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/PayloadVerifier.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/PublishedArtifactIdentity.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptArtifact.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptRenderer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptResult.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptResultCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/rootscript/PreviewRootScriptPublisher.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/diagnostics/AndroidDiagnosticReportBuilder.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/payload/PayloadEditor.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/payload/PayloadDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/payload/PayloadUi.kt",
}

KEEP_TESTS = {
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/rootscript/PayloadScriptRendererTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/rootscript/PayloadVerifierTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/rootscript/PublishedArtifactAccessTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptRendererTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptResultCodecTest.kt",
}

ADD_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginLocaleSource.kt": "gl-c84.5",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginPreferences.kt": "gl-c84.5",
    "app/src/main/kotlin/org/lsposed/lsprivilege/plugin/host/HostObjectStore.kt": "gl-c84.4",
    "app/src/main/kotlin/org/lsposed/lsprivilege/plugin/host/PluginContextServicesHost.kt": "gl-c84.5",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidLogSinkFactory.kt": "R4B",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogDocumentFormatter.kt": "R4A",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogSink.kt": "R4B",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/UiPreferences.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/UiPreferencesPort.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/ObserveUiPreferencesUseCase.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/device/DeviceStatus.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/device/DeviceStatusPort.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/device/ReadDeviceStatusUseCase.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendRuntimeSpec.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendRegistrySnapshot.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendCatalogPort.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/GetBackendCatalogUseCase.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/SharedPreferencesUiPreferencesRepository.kt": "D1b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/device/AndroidDeviceStatusAdapter.kt": "D1c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/device/KernelVersionReader.kt": "D1c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/device/SELinuxStatusReader.kt": "D1c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/AppContainer.kt": "D1d",
    "app/src/main/kotlin/org/lsposed/lsprivilege/AppViewModelFactory.kt": "D1d",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/component/CapabilityGate.kt": "D2c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunCommand.kt": "D5a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunSessionState.kt": "D5a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunSessionPort.kt": "D5a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunBackendUseCase.kt": "D5a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/launcher/RunCoordinator.kt": "D5b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendCatalogAdapter.kt": "D5e",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendPresentationAdapter.kt": "D5e",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendRunSessionAdapter.kt": "D5b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/run/RunUiState.kt": "D5c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/run/RunActions.kt": "D5c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/RunViewModel.kt": "D5c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/OperationalPreferences.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/OperationalPreferencesPort.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/OperationalPreferencesUseCases.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/SharedPreferencesOperationalPreferencesAdapter.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendRegistryIdentity.kt": "D5e",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendRegistryIdentityFactory.kt": "D5e",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/lua/LuaScriptSelectionStore.kt": "D5e",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendConfig.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendExecution.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendFlowParams.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendParameterSchema.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendReadiness.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/launcher/BackendExecutionState.kt": "D5b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/launcher/BackendRunGate.kt": "D5b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/launcher/FlowLaunchParent.kt": "D5b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/AndroidBackendConfigurationAdapter.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendSelectionAdapter.kt": "D4b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStore.kt": "D4b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/SharedPreferencesBackendConfigStore.kt": "D4b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/device/AndroidDeviceNameReader.kt": "D1c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/diagnostics/AndroidDiagnosticReportBuilder.kt": "D2c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/finish/FinishEditorAdapter.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/finish/FinishSettingsAdapter.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/privilege/AndroidPrivilegeAdapter.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/update/DisabledAppUpdateAdapter.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendConfiguration.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendSelectionPort.kt": "D4b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/SelectBackendUseCase.kt": "D4b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/diagnostics/CreateDiagnosticReportUseCase.kt": "D2c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/diagnostics/DiagnosticReportPort.kt": "D2c",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/FinishEditor.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/FinishEditorPort.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/FinishSettings.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/FinishSettingsPort.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/PreviewFinishScriptUseCase.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/ReadFinishEditorUseCase.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/ReadFinishSettingsUseCase.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/SaveFinishEditorUseCase.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/SaveFinishSettingsUseCase.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/privilege/PrivilegePort.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/privilege/PrivilegeState.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/privilege/PrivilegeUseCases.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/SaveUiPreferencesUseCase.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/SetNavigationRailExpandedUseCase.kt": "D1a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/update/AppUpdateInfo.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/update/AppUpdatePort.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/update/CheckAppUpdateUseCase.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendConfigurationSpec.kt": "D7.1",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendToggleConfigCard.kt": "D7.2",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendChoiceDocumentConfigCard.kt": "D7.2",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendDocumentConfigCard.kt": "D7.2",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendConfigRenderer.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendStatusTone.kt": "D4a",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/kit/ConfigItem.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/platform/PredictiveBack.kt": "D6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/BackendPageUiState.kt": "D4b",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/backends/FinishEditorUiState.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/backends/FinishSettingsUiState.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/FinishEditorViewModel.kt": "D4f",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/FinishSettingsViewModel.kt": "D4f",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/FinishItemParcel.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHostCallback.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/ItemResultParcel.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/PayloadItemParcel.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostLogRecord.aidl": "R4C",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostRequest.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshot.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshotReply.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunInputArtifactParcel.aidl": "R3",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/StageResultParcel.aidl": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendPlugin.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/registry/BackendRegistry.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/AppRunHostClient.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/BackendProcessCarrier.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostLogCursor.kt": "R4C",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostExecutionDomainVerifier.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostParcelBudget.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostProtocol.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostRequest.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostService.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshot.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshotPoller.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshotReply.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/ShizukuRunHostClient.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/BackendFlowInput.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/BackendRunFacts.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/LogHub.kt": "R6",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunInputFreezer.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunWorkspace.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapter.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendSpec.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/FrozenRunInput.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogRecord.kt": "R4C",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunReport.kt": "R3",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendCarrierArtifact.kt": "R5-S1",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostProductPipeline.kt": "R5-S1",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/PublishedFlowArtifact.kt": "R5-S1",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptExecutionPlan.kt": "R5-S1",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/FrozenRunInputLease.kt": "R5-S1",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/RunReportComposer.kt": "R4C",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/run/AnsiRunLogText.kt": "R4C",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/screen/run/AnsiRunLogTextTest.kt": "R4C",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/PackagedBackendArtifactResolver.kt": "R5-S1",
}

AUTOMATIC_LOG_TEST_TARGETS = {
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidLogSinkFactoryTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/settings/OperationalPreferencesExportContractTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/LogHubSinkTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/domain/run/LogDocumentFormatterTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/screen/run/AnsiRunLogTextTest.kt",
}

ADD_TARGETS.update({path: "R4B" for path in AUTOMATIC_LOG_TEST_TARGETS})
ADD_TARGETS["app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/settings/OperationalPreferencesExportContractTest.kt"] = "R4A"
ADD_TARGETS["app/src/test/kotlin/org/lsposed/lsprivilege/domain/run/LogDocumentFormatterTest.kt"] = "R4A"

R6_FILE_MOVES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunCoordinator.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/LogHub.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/RunCoordinatorLogSinkTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/LogHubSinkTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/RunCoordinatorMediaStoreIntegrationTest.kt":
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/LogHubMediaStoreIntegrationTest.kt",
}

R6_FILE_DELETES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/debugprobe/BackendDebugProbe.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/debugprobe/DebugProbeFlow.kt",
}

LOG_V3_FILE_MOVES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunLogRecord.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogRecord.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunLogSink.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogSink.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunLogDocumentFormatter.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogDocumentFormatter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunLogSinkFactory.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidLogSinkFactory.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/domain/run/RunLogDocumentFormatterTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/domain/run/LogDocumentFormatterTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunLogSinkFactoryTest.kt":
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidLogSinkFactoryTest.kt",
}

R6_KOTLIN_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/BackendDiagnose.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseFlow.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/jna/DiagnoseJnaLibrary.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/jna/DiagnoseNativeBinding.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseFlowTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/LogHubSinkTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseJnaSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/LogHubMediaStoreIntegrationTest.kt",
}

ADD_TARGETS.update({path: "R6" for path in R6_KOTLIN_TARGETS})
LOG_V3_KOTLIN_TARGETS = {
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/ui/screen/run/RunPageLogStreamTest.kt",
}
ADD_TARGETS.update({target: "P-LOG-X-001/批次02" for target in LOG_V3_FILE_MOVES.values()})
ADD_TARGETS.update({target: "P-LOG-X-001/批次02" for target in LOG_V3_KOTLIN_TARGETS})

LOG_CONNECTOR_KOTLIN_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/KotlinLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/FdLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostLogConnector.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/LogConnectorTest.kt",
}
ADD_TARGETS.update({target: "P-LOG-X-001/批次03" for target in LOG_CONNECTOR_KOTLIN_TARGETS})

HND_MODIFY_TARGETS = {
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseJnaSmokeTest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/BackendDiagnose.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseFlow.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/jna/DiagnoseJnaLibrary.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/jna/DiagnoseNativeBinding.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowStep.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowStepRun.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/SequentialFlow.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/StepResult.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptArtifact.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptRenderer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseFlowTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/FlowRequestTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptRendererTest.kt",
}
HND_ADD_TARGETS = {
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapterTest.kt",
}
ADD_TARGETS.update({path: "P-RUN-HANDOFF-001/批次01" for path in HND_ADD_TARGETS})

BACKEND_CORE_BATCH = "P-BACKEND-CORE-001/批次01"

BACKEND_CORE_FILE_MOVES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendSpec.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendDescriptor.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendPlugin.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/BackendDiagnose.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/DiagnoseBackendDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/lua/BackendCustom.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/CustomBackendDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/registry/BackendRegistry.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendRegistry.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendRegistryInvariantsTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/composition/backend/BackendDefinitionTest.kt",
}

BACKEND_CORE_FILE_DELETES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendCarrierArtifact.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendParameterRequirements.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendConfiguration.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendConfigurationSpec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendConfigSchema.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/AndroidBackendConfigurationAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendPresentationAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendChoiceDocumentConfigCard.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendConfigRenderer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendDocumentConfigCard.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendToggleConfigCard.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/component/backend/DefaultBackendConfigCard.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendCatalogAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/PackagedBackendArtifactResolver.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendCatalogPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendRegistrySnapshot.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/GetBackendCatalogUseCase.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/registry/BackendRegistryTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/backend/AndroidBackendConfigurationAdapterTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/PackagedBackendArtifactResolverTest.kt",
}

BACKEND_CORE_ADD_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendRuntime.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseBackendRuntime.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/lua/CustomBackendRuntime.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendUi.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendUiCatalog.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/DiagnoseBackendUi.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/CustomBackendUi.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/backend/BackendUiCatalogTest.kt",
}

BACKEND_CORE_MODIFY_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/AppContainer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/AppViewModelFactory.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/launcher/BackendRunGate.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostExecutionDomainVerifier.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostRequest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/BackendFlowInput.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunInputFreezer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendRunSessionAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendSelectionAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStore.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/lua/AndroidLuaScriptRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendAvailability.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/BackendPage.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/BackendPageUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/HomeViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/PathViewModel.kt",
    "app/src/main/res/values/strings.xml",
    "app/src/main/res/values-zh-rCN/strings.xml",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostExecutionDomainTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/architecture/ComponentApiManifestTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStoreAuthorityTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStoreLegacySelectionTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseJnaSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/architecture/UiBaselineFixtures.kt",
}

ADD_TARGETS.update({target: BACKEND_CORE_BATCH for target in BACKEND_CORE_FILE_MOVES.values()})
ADD_TARGETS.update({target: BACKEND_CORE_BATCH for target in BACKEND_CORE_ADD_TARGETS})

SETTINGS_BATCH = "P-SETTINGS-IO-001/批次01"

SETTINGS_FILE_MOVES = {
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/payload/PayloadDocumentRepositoryTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/payload/DataStorePayloadRepositoryTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/finish/FinishDocumentRepositoryTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/finish/DataStoreFinishRepositoryTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/settings/OperationalPreferencesExportContractTest.kt":
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/settings/TypedDataStorePersistenceTest.kt",
}

SETTINGS_FILE_DELETES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/SharedPreferencesUiPreferencesRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/SharedPreferencesOperationalPreferencesAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/payload/PayloadDocumentRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/payload/PayloadDocumentCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/finish/FinishDocumentRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/finish/FinishDocumentCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/payload/PayloadDocumentV3.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/FinishDocumentV3.kt",
}

SETTINGS_ADD_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/AppSelection.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/AppSelectionPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/KotlinxDataStoreSerializer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/DataStoreCommitTracker.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/DataStoreUiPreferencesRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/DataStoreOperationalPreferencesRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/DataStoreAppSelectionRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/payload/DataStorePayloadRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/finish/DataStoreFinishRepository.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/AppContainerInitializationTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/LSPrivilegeProcessOwnerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/settings/KotlinxDataStoreSerializerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/settings/DataStoreUiPreferencesRepositoryTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/settings/DataStoreAppSelectionRepositoryTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/domain/run/PreviewRootScriptUseCaseTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/RunInputFreezerPersistenceTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/viewmodel/PayloadViewModelPersistenceTest.kt",
}

SETTINGS_MODIFY_TARGETS = {
    "app/src/main/AndroidManifest.xml",
    "app/src/main/kotlin/org/lsposed/lsprivilege/LSPrivilegeApp.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/AppContainer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/MainActivity.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/UiPreferences.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/OperationalPreferences.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/UiPreferencesPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/OperationalPreferencesPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/SaveUiPreferencesUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/SetNavigationRailExpandedUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/OperationalPreferencesUseCases.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/privilege/PrivilegeState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/privilege/PrivilegePort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/privilege/PrivilegeUseCases.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/privilege/AndroidPrivilegeAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendSelectionPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/SelectBackendUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStore.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendSelectionAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/payload/PayloadDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/payload/PayloadRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/payload/ReadPayloadEditorUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/payload/SavePayloadEditorUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/FinishDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/FinishRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/FinishSettings.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/ReadFinishSettingsUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/finish/SaveFinishSettingsUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/PreviewRootScriptUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunInputFreezer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunSessionPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunBackendUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendRunSessionAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/MainActivityViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/SettingsViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/PayloadViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/FinishSettingsViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/HomeViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/PathViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/RunViewModel.kt",
}

RUNHOST_OWNER_BATCH = "P-RUN-X-001/批次02"

RUNHOST_OWNER_FILE_MOVES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/AppRunHostClient.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AppRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/FdLogConnector.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/log/FdLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostExecutionDomainVerifier.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/host/ExecutionDomainVerifier.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostLogConnector.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostLogCursor.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLogCursor.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostParcelBudget.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostParcelBudget.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostProductPipeline.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/host/ProductRunPreparer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostProtocol.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostProtocol.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostRequest.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostRequest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostService.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/appuid/AppUidRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshot.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostSnapshot.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshotPoller.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostSnapshotPoller.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshotReply.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostClientOutcome.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/ShizukuRunHostClient.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/ShizukuRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/launcher/BackendRunGate.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunAdmissionPolicy.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendRunSessionAdapter.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunSessionAdapter.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostExecutionDomainTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/RunAdmissionPolicyTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostProductPipelineTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/ProductRunPreparerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostProtocolTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostProtocolTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostRequestValidationTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostRequestValidationTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSharedWireTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostSharedWireTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshotContractTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostSnapshotContractTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostStateMachineTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostStateMachineTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/backend/BackendRunSessionAdapterTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunSessionAdapterTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/AppRunHostSmokeTest.kt":
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/AppRunHostSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostCancellationTest.kt":
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostCancellationTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostHostDeathTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostHostDeathTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostLifecycleTest.kt":
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostLifecycleTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostTestFixtures.kt":
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostTestFixtures.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/ShizukuRunHostSmokeTest.kt":
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/ShizukuRunHostSmokeTest.kt",
}

RUNHOST_OWNER_FILE_DELETES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/log/FdLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/BackendProcessCarrier.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/BackendProcessCarrierTest.kt",
}

RUNHOST_OWNER_ADD_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostRequestWireCodec.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/ExecutionDomainVerifierTest.kt",
}

H6_LOGGING_ADD_TARGETS = {
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/logging/RunHostLoggingHostTest.kt",
}

H6_LOGGING_RPC_BATCH = "gl-sbg/logging-rpc"
H6_LOGGING_RPC_ADD_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLoggingClientOwner.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostKrpcBinderEndpoint.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/run/RunHostKrpcMessage.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/logging/rpc/AndroidKrpcTransport.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/logging/rpc/AndroidRunHostLoggingClient.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLoggingProjectionTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/AndroidKrpcTransportTest.kt",
}

H6_EXECUTION_TEST_SUPPORT_ADD_TARGETS = {
    "app/src/debug/kotlin/org/lsposed/lsprivilege/data/runhost/FixtureAcquisitionOwner.kt",
    "app/src/debug/kotlin/org/lsposed/lsprivilege/data/runhost/FixtureHostAcquisitionOrchestrator.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/HostFixtureSemanticRootTest.kt",
    "app/src/testDebug/kotlin/org/lsposed/lsprivilege/data/runhost/FixtureHostAcquisitionOrchestratorTest.kt",
}

H6_LOGGING_RPC_MODIFY_TARGETS = {
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHostCallback.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshot.aidl",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostSession.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AppRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostClientOutcome.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/ShizukuRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostSnapshotWireCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/appuid/AppUidRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
}
H6_LOGGING_RPC_DELETE_TARGETS = {
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostLogRecord.aidl",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLogCursor.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLogCursorTest.kt",
}


RUNHOST_CURRENT_DELETE_PATHS = {
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHostCallback.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostRequest.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshot.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshotReply.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/FinishItemParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/ItemResultParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/PayloadItemParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunInputArtifactParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/StageResultParcel.aidl",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostController.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostRequest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostSnapshot.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostProtocol.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostLogSource.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/OwnedRunHostRequestDescriptors.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/host/AndroidRunHostPreparationAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/host/ProductRunPreparer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/RunHostPluginLoader.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginApiParentClassLoader.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginBackendFlow.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginRunResourceOwner.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AppRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/ShizukuRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostClientOutcome.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostSnapshotPoller.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostRequestWireCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostSnapshotWireCodec.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostHostDeathTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLogConnectorTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostRequestWireCodecTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostControllerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostRequestValidationTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostSnapshotContractTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/ProductRunPreparerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/AndroidRunHostPreparationAdapterTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostSharedWireTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginBackendFlowTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/OwnedRunHostRequestDescriptorsTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/AppRunHostSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/ShizukuRunHostSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/PluginRunHostProcessLifecycleTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostTestFixtures.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapterTest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginArchiveVerifier.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginCatalogStore.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/PluginObjectSource.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/plugin/PluginCatalogState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunInputCutoff.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunInputFreezer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLease.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/host/ExecutionDomainVerifier.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostExecutionDomainVerifier.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunInputFreezer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/FrozenRunInputLease.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendCatalogProjection.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/composition/plugin/PluginCatalogCoordinator.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/BuiltinPluginSeeder.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendPresentationRegistry.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginArchiveVerifierTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginCatalogStoreTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/plugin/BuiltinPluginSeederTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunInputFreezerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLeaseTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/FrozenRunInputLeaseTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/ExecutionDomainVerifierTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLeaseDeviceTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/viewmodel/HomeViewModelTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/viewmodel/PathViewModelTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginApiParentClassLoader.kt",
    "shared/src/commonMain/kotlin/org/lsposed/lsprivilege/plugin/core/PluginPackageManifest.kt",
    "shared/src/commonMain/kotlin/org/lsposed/lsprivilege/plugin/core/BuiltinPluginIndex.kt",
    "shared/src/commonMain/kotlin/org/lsposed/lsprivilege/plugin/core/PluginCatalogSnapshot.kt",
    "shared/src/commonMain/kotlin/org/lsposed/lsprivilege/plugin/core/PluginMetadataCodec.kt",
    "shared/src/commonMain/kotlin/org/lsposed/lsprivilege/plugin/core/PluginIdentity.kt",
    "shared/src/commonTest/kotlin/org/lsposed/lsprivilege/plugin/core/PluginMetadataCodecTest.kt",
    "shared/src/commonTest/kotlin/org/lsposed/lsprivilege/plugin/core/PluginCatalogSnapshotTest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/BackendFlowInput.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/PublishedFlowArtifact.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowResult.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowStep.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowStepRun.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/Flow.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/BackendRunFacts.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/SequentialFlow.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/StepResult.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/StepTiming.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/RunReportComposer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/StepContext.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/Step.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/RetryPolicy.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/RootManagerArtifactResolver.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/BackendFlowInputResultReaderTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/SequentialFlowTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/RootManagerArtifactResolverTest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/RootScriptResultReader.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/rootscript/AndroidRootScriptResultReader.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/rootscript/AndroidRootScriptResultReaderTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/rootscript/RootScriptPhysicalIoTest.kt",
}
RUNHOST_CURRENT_DELETE_PATHS.update({
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/AppRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostParcelBudget.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostProtocol.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostRequest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshot.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshotPoller.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshotReply.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/ShizukuRunHostClient.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostProtocolTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostRequestValidationTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostSnapshotContractTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostStateMachineTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/AppRunHostSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostHostDeathTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostTestFixtures.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/transport/ShizukuRunHostSmokeTest.kt",
})
RUNHOST_CURRENT_BATCH = "B/retire-v1-host-chain"
RUNHOST_CURRENT_ADD_PATHS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostIdentity.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/ParcelSize.kt",
}
RUNHOST_CURRENT_MODIFY_PATHS = {
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostSession.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AppUidPluginRunLauncher.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLoggingClientOwner.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/appuid/AppUidRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/ProductRootScriptPlanMapper.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/ProductRootScriptPlanMapperTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpointTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/AndroidKrpcTransportTest.kt",
}
RUNHOST_OWNER_MODIFY_TARGETS = {
    "app/src/main/AndroidManifest.xml",
    "app/src/main/kotlin/org/lsposed/lsprivilege/AppContainer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/jna/DiagnoseNativeBinding.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunWorkspace.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/BackendPage.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/LogConnectorTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseJnaSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapterTest.kt",
}

RUNHOST_OWNER_FROZEN_AIDL = {
    "app/src/main/aidl/org/lsposed/lsprivilege/run/FinishItemParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHostCallback.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/ItemResultParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/PayloadItemParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostLogRecord.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostRequest.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshot.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshotReply.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunInputArtifactParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/StageResultParcel.aidl",
}

ADD_TARGETS.update({target: RUNHOST_OWNER_BATCH for target in RUNHOST_OWNER_FILE_MOVES.values()})
ADD_TARGETS.update({target: RUNHOST_OWNER_BATCH for target in RUNHOST_OWNER_ADD_TARGETS})
ADD_TARGETS.update({target: "P-BACKEND-X-002/H6/batch02" for target in H6_LOGGING_ADD_TARGETS})

RUN_CORE_BATCH = "P-RUN-CORE-001/批次02"

RUN_CORE_FILE_MOVES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/FrozenRunInputLease.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLease.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/KotlinLogConnector.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/log/KotlinLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/LogHub.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/log/LogHub.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunInputFreezer.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunInputFreezer.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/FlowRequestTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/SequentialFlowTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/rootscript/PublishedArtifactIdentityTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/rootscript/PublishedArtifactAccessTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/FrozenRunInputLeaseTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLeaseTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/LogConnectorTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/log/LogConnectorTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/LogHubSinkTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/log/LogHubSinkTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/RunInputFreezerPersistenceTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinatorTest.kt",
}

RUN_CORE_FILE_DELETES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowRequest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunSessionAdapter.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunSessionAdapterTest.kt",
}

RUN_CORE_ADD_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/RootScriptResultReader.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/LogSinkProvider.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunDispatchPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AndroidRunHostDispatchAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunInputCutoff.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinator.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/ProductRootScriptPlanMapper.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/rootscript/AndroidRootScriptResultReader.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/rootscript/PreviewRootScriptPublisher.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/rootscript/PublishedArtifactAccess.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/rootscript/RootScriptArtifactPublisher.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunPresentationAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AndroidRunHostDispatchAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunPresentationPort.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/BackendFlowInputResultReaderTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/ProductRootScriptPlanMapperTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/rootscript/AndroidRootScriptResultReaderTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/rootscript/PreviewRootScriptPublisherTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/rootscript/RootScriptArtifactPublisherTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunInputFreezerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunPresentationAdapterTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostRequestWireCodecTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/rootscript/RootScriptPhysicalIoTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLeaseDeviceTest.kt",
}

RUN_CORE_MODIFY_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/AppContainer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/BackendFlowInput.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/PublishedArtifactIdentity.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptRenderer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptResultCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostSnapshot.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidLogSinkFactory.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/RootManagerArtifactResolver.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/host/ProductRunPreparer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostRequestWireCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunBackendUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunSessionPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/appuid/AppUidRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseFlowTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptRendererTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptResultCodecTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostSnapshotContractTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/ProductRunPreparerTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseJnaSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidLogSinkFactoryTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/LogHubMediaStoreIntegrationTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/RootArtifactStagingAdapterTest.kt",
}

RUN_CORE_FROZEN_TARGETS = {
    "app/src/main/aidl/org/lsposed/lsprivilege/run/FinishItemParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHostCallback.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/ItemResultParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/PayloadItemParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostLogRecord.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostRequest.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshot.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostSnapshotReply.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunInputArtifactParcel.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/StageResultParcel.aidl",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/jna/DiagnoseJnaLibrary.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/RunReportComposer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptArtifact.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptExecutionPlan.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/rootscript/RootScriptResult.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostProtocol.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostRequest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunWorkspace.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AppRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostClientOutcome.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostLogConnector.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/RunHostSnapshotPoller.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/ShizukuRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostParcelBudget.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostSnapshotWireCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/FrozenRunInput.kt",
}

ADD_TARGETS.update({target: RUN_CORE_BATCH for target in RUN_CORE_ADD_TARGETS})

RUNHOST_DEDUP_BATCH = "P-RUN-X-001/批次03"

RUNHOST_DEDUP_ADD_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostController.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/host/AndroidRunHostPreparationAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostControllerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/AndroidRunHostPreparationAdapterTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpointTest.kt",
}

RUNHOST_DEDUP_MODIFY_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/appuid/AppUidRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
}

BXP3_B1_BATCH = "P-BACKEND-X-002/BXP3-B1"

HOST_GENERIC_DELETE_BATCH = "bfd7570/第二批A"
HOST_GENERIC_DELETE_PATHS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunDispatchPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinator.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunPresentationAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunBackendUseCase.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunPresentationPort.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunSessionPort.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/composition/backend/BackendCatalogProjectionTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinatorTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStoreAuthorityTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStoreLegacySelectionTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunPresentationAdapterTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/backend/BackendUiCatalogTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/ui/backend/BackendUiTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/plugin/BuiltinPluginBootstrapTest.kt",
}

BXP3_B1_FILE_MOVES = {
    "app/src/test/kotlin/org/lsposed/lsprivilege/composition/backend/BackendDefinitionTest.kt":
        "app/src/test/kotlin/org/lsposed/lsprivilege/composition/backend/BackendCatalogProjectionTest.kt",
}

BXP3_B1_FILE_DELETES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/CustomBackendUi.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendRegistry.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/DiagnoseBackendDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/CustomBackendDefinition.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendRuntime.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/lua/CustomBackendRuntime.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseBackendRuntime.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseFlow.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/jna/DiagnoseJnaLibrary.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/jna/DiagnoseNativeBinding.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseFlowTest.kt",
}

BXP3_B1_ADD_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/plugin/PluginCatalogState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginArchiveVerifier.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginCatalogStore.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/BuiltinPluginSeeder.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/PluginObjectSource.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/composition/plugin/PluginCatalogCoordinator.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendCatalogProjection.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendPresentationRegistry.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginApiParentClassLoader.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/RunHostPluginLoader.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginRunResourceOwner.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginBackendFlow.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginArchiveVerifierTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginCatalogStoreTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/plugin/BuiltinPluginSeederTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/viewmodel/PathViewModelTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/viewmodel/HomeViewModelTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/PluginBackendFlowTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunWorkspaceTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/PluginRunHostProcessLifecycleTest.kt",
}

BXP3_B1_MODIFY_TARGETS = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendUi.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendUiCatalog.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/DiagnoseBackendUi.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/BackendPageUiState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/PathViewModel.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/screen/module/BackendPage.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/component/material/SegmentedList.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/viewmodel/HomeViewModel.kt",
    "app/src/main/res/values/strings.xml",
    "app/src/main/res/values-zh-rCN/strings.xml",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendDescriptor.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendAvailability.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/settings/AppSelection.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/settings/DataStoreAppSelectionRepository.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStore.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/BackendSelectionAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunInputCutoff.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinator.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/AppContainer.kt",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostRequest.aidl",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostRequest.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/FrozenRunInput.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLease.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunInputFreezer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostRequestWireCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunWorkspace.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/host/AndroidRunHostPreparationAdapter.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostController.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/appuid/AppUidRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AppRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/ShizukuRunHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AndroidRunHostDispatchAdapter.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/AppContainerInitializationTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinatorTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/settings/DataStoreAppSelectionRepositoryTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/settings/KotlinxDataStoreSerializerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStoreAuthorityTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/backend/BackendSessionStoreLegacySelectionTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/ui/backend/BackendUiCatalogTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunInputFreezerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLeaseTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidFrozenRunInputLeaseDeviceTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostRequestWireCodecTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostRequestValidationTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostSharedWireTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpointTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/ProductRootScriptPlanMapperTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/ProductRunPreparerTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/host/AndroidRunHostPreparationAdapterTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/runhost/RunHostControllerTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostTestFixtures.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/AppRunHostSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/runhost/ShizukuRunHostSmokeTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostHostDeathTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/architecture/UiBaselineFixtures.kt",
}

# Batch B retires historical RunHost ledger entries after all historical batches are declared.
RUNHOST_OWNER_FILE_MOVES = {
    source: target
    for source, target in RUNHOST_OWNER_FILE_MOVES.items()
    if source not in RUNHOST_CURRENT_DELETE_PATHS and target not in RUNHOST_CURRENT_DELETE_PATHS
}
RUN_CORE_FILE_MOVES = {
    source: target
    for source, target in RUN_CORE_FILE_MOVES.items()
    if source not in RUNHOST_CURRENT_DELETE_PATHS and target not in RUNHOST_CURRENT_DELETE_PATHS
}
for retired_set in (
    RUN_CORE_ADD_TARGETS,
    RUN_CORE_MODIFY_TARGETS,
    RUN_CORE_FROZEN_TARGETS,
    RUNHOST_DEDUP_ADD_TARGETS,
    RUNHOST_DEDUP_MODIFY_TARGETS,
    RUNHOST_OWNER_ADD_TARGETS,
    RUNHOST_OWNER_MODIFY_TARGETS,
    RUNHOST_OWNER_FROZEN_AIDL,
    H6_LOGGING_RPC_MODIFY_TARGETS,
    H6_LOGGING_RPC_DELETE_TARGETS,
    BXP3_B1_ADD_TARGETS,
    BXP3_B1_MODIFY_TARGETS,
):
    retired_set.difference_update(RUNHOST_CURRENT_DELETE_PATHS)

RUN_CORE_ADD_TARGETS.update(RUNHOST_CURRENT_ADD_PATHS)

R1_FILE_DELETES = {
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/backends/diagnose/DiagnoseJnaSmokeTest.kt",
}

BXP3_B1_SUPERSEDED_PATHS = (
    set(BXP3_B1_FILE_MOVES)
    | set(BXP3_B1_FILE_MOVES.values())
    | HOST_GENERIC_DELETE_PATHS
    | BXP3_B1_FILE_DELETES
    | BXP3_B1_ADD_TARGETS
    | BXP3_B1_MODIFY_TARGETS
    | R1_FILE_DELETES
    # Logging Batch C deletes the former log processor and keeps only run-source transport.
    | {
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/log/KotlinLogConnector.kt",
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/log/LogHub.kt",
        "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/LogSinkProvider.kt",
        "app/src/main/kotlin/org/lsposed/lsprivilege/data/run/AndroidLogSinkFactory.kt",
        "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogDocumentFormatter.kt",
        "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/LogSink.kt",
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/log/LogHubSinkTest.kt",
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/log/LogConnectorTest.kt",
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/SequentialFlowTest.kt",
        "app/src/test/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinatorTest.kt",
        "app/src/test/kotlin/org/lsposed/lsprivilege/data/run/AndroidRunPresentationAdapterTest.kt",
        "app/src/test/kotlin/org/lsposed/lsprivilege/domain/run/LogDocumentFormatterTest.kt",
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/AndroidLogSinkFactoryTest.kt",
        "app/src/androidTest/kotlin/org/lsposed/lsprivilege/data/run/LogHubMediaStoreIntegrationTest.kt",
    }
)

D7_FILE_MOVES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/Backend43284ConfigCard.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendToggleConfigCard.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/Backend43499GluedProfileCard.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendChoiceDocumentConfigCard.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/component/backend/CustomLuaConfig.kt":
        "app/src/main/kotlin/org/lsposed/lsprivilege/ui/backend/BackendDocumentConfigCard.kt",
}

D7_FILE_DELETES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/finish/FinishExecution.kt",
}

R3_FILE_DELETES = {
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/backends/cve43284glued/AndroidIpSecRuntimeSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/core/Flow43284GluedHostSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/core/Flow43284TimeoutKeepaliveTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/core/Flow43499GluedHostSmokeTest.kt",
    "app/src/androidTest/kotlin/org/lsposed/lsprivilege/backend/core/Real43499GateTest.kt",
    "app/src/main/aidl/org/lsposed/lsprivilege/flow/IFlowHost.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/flow/IFlowHostCallback.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/shizuku/ILSPrivilegeCallback.aidl",
    "app/src/main/aidl/org/lsposed/lsprivilege/shizuku/IShizukuShellRunHostService.aidl",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/cve43284glued/AndroidIpSecRuntime.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/cve43284glued/BackendCve43284Glued.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/cve43284glued/Flow43284GluedEntry.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/cve43499glued/BackendCve43499Glued.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/cve43499glued/Flow43499GluedEntry.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/cve43499glued/Glued43499ExecParams.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/cve43499glued/Glued43499ProfileCodec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/lua/LuaNew.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/backends/lua/LuaReflect.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendFlowParams.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/BackendRegistryIdentityFactory.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/FlowEntryRegistryAssembly.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/declarations/UnfinishedBackend.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/diagnostics/DiagnosticFlowEntries.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/host/FlowEntryParams.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/host/FlowHostProtocol.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/host/HostRunPaths.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/launcher/BackendExecutionState.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/launcher/FlowLaunchParent.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowEntry.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowEntryRegistry.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowHostParams.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowSymbol.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/data/backend/SharedPreferencesBackendConfigStore.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendRegistryIdentity.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/backend/BackendRuntimeSpec.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/shizuku/ShizukuBackendClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/shizuku/ShizukuFlowHostClient.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/shizuku/host/ShizukuBackendHost.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/backends/BackendConfigurationCommitOrderingTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/backends/cve43284glued/IpSecCliArgumentsTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/backends/cve43499glued/Glued43499ExecParamsTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/backends/cve43499glued/Glued43499ProfileCodecMergeTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/core/FlowEntryParamsTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/declarations/FlowEntryRegistryAssemblyTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/declarations/UnfinishedBackendAnnotationTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/backend/registry/DynamicBackendsTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/FlowEntryRegistryTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/FlowEntryValidationTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/FlowHostParamsTest.kt",
    "app/src/test/kotlin/org/lsposed/lsprivilege/core/flow/FlowSymbolTest.kt",
}

R4_FILE_DELETES = {
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/SessionPhase.kt",
    "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostEvent.aidl",
    "app/src/main/kotlin/org/lsposed/lsprivilege/backend/transport/RunHostEventCursor.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/flow/FlowProgress.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/core/run/RunReportComposer.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/domain/run/RunEvent.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/log/FileSink.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/log/LogFile.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/log/LogOrigin.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/log/log.kt",
    "app/src/main/kotlin/org/lsposed/lsprivilege/log/LogExport.kt",
}

OLD_AIDL_CONTRACTS = {
    "IFlowHost": "app/src/main/aidl/org/lsposed/lsprivilege/flow/IFlowHost.aidl",
    "IFlowHostCallback": "app/src/main/aidl/org/lsposed/lsprivilege/flow/IFlowHostCallback.aidl",
    "ILSPrivilegeCallback": "app/src/main/aidl/org/lsposed/lsprivilege/shizuku/ILSPrivilegeCallback.aidl",
    "IShizukuShellRunHostService": "app/src/main/aidl/org/lsposed/lsprivilege/shizuku/IShizukuShellRunHostService.aidl",
}

D7_COMPONENT_SOURCE_PATH = (
    "app/src/main/kotlin/org/lsposed/lsprivilege/ui/component/backend/CustomLuaConfig.kt"
)
D7_COMPONENT_TARGET_PATH = (
    "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/ui/backend/BackendDocumentConfigCard.kt"
)
D7_COMPONENT_SOURCE_API_KEY = (
    "fun|org.lsposed.lsprivilege.ui.component.backend|CustomLuaConfig||0|"
    "BackendConfiguration.Document,(String) -> BackendConfigMutationResult,"
)
D7_COMPONENT_TARGET_API_KEY = (
    "fun|org.lsposed.lsprivilege.ui.backend|BackendDocumentConfigCard||0|"
    "BackendConfiguration.Document,(String) -> BackendConfigMutationResult,"
)
D7_COMPONENT_SOURCE_FILE_SHA = "8b9285776b92e126e0f28c8d4427440fd01339ca9a4342d56c383d8c2d6e0fa0"
D7_COMPONENT_SOURCE_API_SHA = "fed260444aac2910814d014f58c1ee7bbd4523af80d64337a8e54c19c3bc89b6"

INPUTIZE_COMPONENT_PARTS = (
    "/component/CapabilityGate.kt",
    "/component/bottombar/",
    "/component/markdown/GithubMarkdown.kt",
    "/component/profile/",
    "/component/rebootlistpopup/",
    "/component/material/SendLogBottomSheet.kt",
    "/component/miuix/SendLogDialog.kt",
)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def atomic_write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(prefix=path.name + ".", dir=path.parent)
    try:
        with os.fdopen(fd, "wb") as stream:
            stream.write(data)
            stream.flush()
            os.fsync(stream.fileno())
        os.replace(temp_name, path)
        directory_fd = os.open(path.parent, os.O_RDONLY)
        try:
            os.fsync(directory_fd)
        finally:
            os.close(directory_fd)
    finally:
        if os.path.exists(temp_name):
            os.unlink(temp_name)


def tsv_bytes(fieldnames: Sequence[str], rows: Iterable[dict[str, object]]) -> bytes:
    output = io.StringIO(newline="")
    writer = csv.DictWriter(output, fieldnames=fieldnames, delimiter="\t", lineterminator="\n")
    writer.writeheader()
    for row in rows:
        writer.writerow({name: row.get(name, "") for name in fieldnames})
    # Preserve an empty final TSV field explicitly without leaving trailing whitespace.
    return output.getvalue().replace("\t\n", '\t""\n').encode("utf-8")


def read_tsv(path: Path) -> list[dict[str, str]]:
    with path.open("r", encoding="utf-8", newline="") as stream:
        return list(csv.DictReader(stream, delimiter="\t"))


def relative(path: Path, repo: Path) -> str:
    return path.relative_to(repo).as_posix()


def owner_for(path: Path, text: str) -> str:
    match = re.search(r"(?m)^\s*package\s+([\w.]+)", text)
    return match.group(1) if match else path.parent.as_posix()


def strip_kotlin(text: str) -> str:
    """Replace comments and string/character contents while preserving newlines."""
    output = list(text)
    index = 0
    state = "code"
    block_depth = 0
    while index < len(text):
        if state == "code":
            if text.startswith("//", index):
                output[index] = output[index + 1] = " "
                index += 2
                state = "line"
                continue
            if text.startswith("/*", index):
                output[index] = output[index + 1] = " "
                index += 2
                state = "block"
                block_depth = 1
                continue
            if text.startswith('"""', index):
                output[index:index + 3] = "   "
                index += 3
                state = "triple"
                continue
            if text[index] == '"':
                output[index] = " "
                index += 1
                state = "string"
                continue
            if text[index] == "'":
                output[index] = " "
                index += 1
                state = "char"
                continue
            index += 1
            continue
        if state == "line":
            if text[index] == "\n":
                state = "code"
            else:
                output[index] = " "
            index += 1
            continue
        if state == "block":
            if text.startswith("/*", index):
                output[index:index + 2] = "  "
                block_depth += 1
                index += 2
            elif text.startswith("*/", index):
                output[index:index + 2] = "  "
                block_depth -= 1
                index += 2
                if block_depth == 0:
                    state = "code"
            else:
                if text[index] != "\n":
                    output[index] = " "
                index += 1
            continue
        delimiter = '"' if state == "string" else "'"
        if state == "triple":
            if text.startswith('"""', index):
                output[index:index + 3] = "   "
                index += 3
                state = "code"
            else:
                if text[index] != "\n":
                    output[index] = " "
                index += 1
            continue
        if text[index] == "\\":
            output[index] = " "
            if index + 1 < len(text):
                if text[index + 1] != "\n":
                    output[index + 1] = " "
                index += 2
            else:
                index += 1
        elif text[index] == delimiter:
            output[index] = " "
            index += 1
            state = "code"
        else:
            if text[index] != "\n":
                output[index] = " "
            index += 1
    return "".join(output)


DECLARATION_RE = re.compile(
    r"(?m)^[ \t]*(?P<mods>(?:(?:public|internal|private|protected|data|sealed|enum|annotation|value|open|abstract|final|override|operator|infix|tailrec|suspend|inline|const|lateinit|external|expect|actual)\s+)*)"
    r"(?P<kind>class|interface|object|typealias|fun|val|var)\s+"
    r"(?P<head>[^\n{};]+)",
)


def matching_brace(text: str, opening: int) -> int | None:
    depth = 0
    for index in range(opening, len(text)):
        if text[index] == "{":
            depth += 1
        elif text[index] == "}":
            depth -= 1
            if depth == 0:
                return index
    return None


def declaration_terminator(clean: str, start: int) -> tuple[int, str]:
    paren = bracket = angle = 0
    index = start
    while index < len(clean):
        char = clean[index]
        if char == "(":
            paren += 1
        elif char == ")":
            paren = max(0, paren - 1)
        elif char == "[":
            bracket += 1
        elif char == "]":
            bracket = max(0, bracket - 1)
        elif char == "<":
            angle += 1
        elif char == ">":
            angle = max(0, angle - 1)
        elif paren == 0 and bracket == 0 and angle == 0 and char in "{=;":
            return index, char
        elif paren == 0 and bracket == 0 and angle == 0 and char == "\n":
            candidate = clean[start:index]
            if "(" not in candidate or candidate.rstrip().endswith(")"):
                return index, char
        index += 1
    return index, ""


def declaration_header(clean: str, start: int) -> str:
    end, _ = declaration_terminator(clean, start)
    return " ".join(clean[start:end].split())


def function_body_ranges(clean: str) -> list[tuple[int, int]]:
    ranges: list[tuple[int, int]] = []
    for match in DECLARATION_RE.finditer(clean):
        if match.group("kind") != "fun":
            continue
        terminal, character = declaration_terminator(clean, match.start())
        if character == "{":
            closing = matching_brace(clean, terminal)
            if closing is not None:
                ranges.append((terminal, closing))
    return ranges


def class_ranges(clean: str, package: str) -> list[tuple[int, int, str, bool]]:
    raw: list[tuple[int, int, str, bool]] = []
    for match in DECLARATION_RE.finditer(clean):
        if match.group("kind") not in {"class", "interface", "object"}:
            continue
        hidden = any(mod in match.group("mods").split() for mod in ("private", "protected"))
        name_match = re.match(r"([A-Za-z_]\w*)", match.group("head").strip())
        if not name_match:
            continue
        terminal, character = declaration_terminator(clean, match.start())
        if character == "{":
            closing = matching_brace(clean, terminal)
        else:
            closing = terminal
        if closing is not None:
            raw.append((match.start(), closing, name_match.group(1), hidden))
    result: list[tuple[int, int, str, bool]] = []
    for opening, closing, name, hidden in raw:
        parents = [item for item in raw if item[0] < opening < item[1] and item != (opening, closing, name, hidden)]
        parents.sort(key=lambda item: item[0])
        inherited_hidden = hidden or any(item[3] for item in parents)
        result.append((opening, closing, package + "." + ".".join([item[2] for item in parents] + [name]), inherited_hidden))
    return result


def split_parameters(parameter_text: str) -> list[str]:
    if not parameter_text.strip():
        return []
    parts: list[str] = []
    start = 0
    depths = [0, 0, 0]
    for index, char in enumerate(parameter_text):
        if char == "(": depths[0] += 1
        elif char == ")": depths[0] -= 1
        elif char == "<": depths[1] += 1
        elif char == ">": depths[1] -= 1
        elif char == "[": depths[2] += 1
        elif char == "]": depths[2] -= 1
        elif char == "," and depths == [0, 0, 0]:
            parts.append(parameter_text[start:index].strip())
            start = index + 1
    parts.append(parameter_text[start:].strip())
    return [part for part in parts if part]


def normalized_parameter_types(header: str) -> str:
    opening = header.find("(")
    if opening < 0:
        return ""
    depth = 0
    closing = -1
    for index in range(opening, len(header)):
        if header[index] == "(": depth += 1
        elif header[index] == ")":
            depth -= 1
            if depth == 0:
                closing = index
                break
    if closing < 0:
        return ""
    result = []
    for parameter in split_parameters(header[opening + 1:closing]):
        parameter = re.sub(r"^\s*(?:crossinline|noinline|vararg)\s+", "", parameter)
        parameter = parameter.split("=", 1)[0].strip()
        if ":" in parameter:
            parameter = parameter.split(":", 1)[1].strip()
        result.append(" ".join(parameter.split()))
    return ",".join(result)


def component_rows(repo: Path) -> list[dict[str, object]]:
    roots = (
        repo / "shared/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/ui/component",
        repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/ui/component",
        repo / "androidApp/src/main/kotlin/org/lsposed/lsprivilege/ui/component",
    )
    files = [path for root in roots for path in root.rglob("*.kt")]
    d7_target = repo / D7_COMPONENT_TARGET_PATH
    if d7_target.is_file():
        files.append(d7_target)
    files = sorted(
        set(files),
        key=lambda path: (path.name.endswith(".android.kt"), path.as_posix()),
    )
    rows: list[dict[str, object]] = []
    api_keys: set[str] = set()
    for path in files:
        rel = architecture_logical_path(path, repo)
        text = path.read_text(encoding="utf-8")
        package_match = re.search(r"(?m)^\s*package\s+([\w.]+)", text)
        package = package_match.group(1) if package_match else ""
        d7_component_target = rel == D7_COMPONENT_TARGET_PATH
        file_action = "rename-target-1to1" if d7_component_target else "preserve-path"
        rows.append({
            "row_type": "file",
            "path": rel,
            "kind": "file",
            "owner_fqn": package,
            "name": path.name,
            "receiver_type": "",
            "type_parameter_arity": 0,
            "normalized_parameter_types": "",
            "api_key": "file|" + rel,
            "old_signature_sha": sha256_file(path),
            "action": file_action,
            "target_api_key": "file|" + rel,
            "target_signature": rel,
            "parameter_mapping": "identity",
            "default_mapping": "identity",
            "caller_manifest": "compile-reference-fixture",
            "batch": "D7.2" if d7_component_target else (
                "D2" if any(part in "/" + rel for part in INPUTIZE_COMPONENT_PARTS) else "FROZEN"
            ),
            "evidence": (
                "rename-target-from:" + D7_COMPONENT_SOURCE_PATH
                if d7_component_target else "baseline-component-file"
            ),
            "source_line": 1,
            "declared_type": "",
            "mutability": "",
        })
        clean = strip_kotlin(text)
        function_ranges = function_body_ranges(clean)
        owners = class_ranges(clean, package)
        for match in DECLARATION_RE.finditer(clean):
            if any(start < match.start() < end for start, end in function_ranges):
                continue
            modifiers = set(match.group("mods").split())
            if "private" in modifiers or "protected" in modifiers:
                continue
            kind = match.group("kind")
            head = match.group("head").strip()
            header = declaration_header(clean, match.start())
            if not header:
                continue
            owner_candidates = [item for item in owners if item[0] < match.start() < item[1]]
            owner_candidates.sort(key=lambda item: item[0])
            if any(item[3] for item in owner_candidates):
                continue
            leading = re.match(r"[ \t]*", match.group(0)).group(0)
            indentation = sum(4 if character == "\t" else 1 for character in leading)
            if indentation > 4 * len(owner_candidates):
                continue
            owner = owner_candidates[-1][2] if owner_candidates else package
            receiver = ""
            name = ""
            if kind == "fun":
                before_paren = head.split("(", 1)[0].strip()
                before_paren = re.sub(r"^<[^>]+>\s*", "", before_paren)
                if "." in before_paren:
                    receiver, name = before_paren.rsplit(".", 1)
                else:
                    name = before_paren
            else:
                name_match = re.match(r"([A-Za-z_]\w*)", head)
                if name_match:
                    name = name_match.group(1)
            if not name:
                continue
            parameter_types = normalized_parameter_types(header) if kind in {"fun", "class"} else ""
            type_parameters = re.search(r"<([^>]*)>", header.split("(", 1)[0])
            arity = len(split_parameters(type_parameters.group(1))) if type_parameters else 0
            api_key = "|".join((kind, owner, name, receiver, str(arity), parameter_types))
            if api_key in api_keys:
                continue
            api_keys.add(api_key)
            normalized = " ".join(header.split())
            line = text.count("\n", 0, match.start()) + 1
            inputize = any(part in "/" + rel for part in INPUTIZE_COMPONENT_PARTS)
            action = (
                "rename-target-1to1" if d7_component_target else
                ("inputize-signature-1to1" if inputize else "preserve-exact")
            )
            rows.append({
                "row_type": "api",
                "path": rel,
                "kind": kind,
                "owner_fqn": owner,
                "name": name,
                "receiver_type": receiver,
                "type_parameter_arity": arity,
                "normalized_parameter_types": parameter_types,
                "api_key": api_key,
                "old_signature_sha": sha256_bytes(normalized.encode()),
                "action": action,
                "target_api_key": api_key,
                "target_signature": normalized if not inputize else "G1_INPUTIZE:" + normalized,
                "parameter_mapping": "identity" if not inputize else "existing-parameters+explicit-capability",
                "default_mapping": "identity",
                "caller_manifest": "compile-reference-fixture",
                "batch": "D7.2" if d7_component_target else ("D2" if inputize else "FROZEN"),
                "evidence": (
                    "rename-target-from:" + D7_COMPONENT_SOURCE_API_KEY
                    if d7_component_target else "source-declaration"
                ),
                "source_line": line,
                "declared_type": "" if kind not in {"val", "var", "typealias"} else normalized,
                "mutability": kind if kind in {"val", "var"} else "",
            })
            if kind == "class" and "(" in header:
                constructor_key = "|".join(("constructor", owner + "." + name, "<init>", "", str(arity), parameter_types))
                if constructor_key in api_keys:
                    continue
                api_keys.add(constructor_key)
                rows.append({
                    "row_type": "api",
                    "path": rel,
                    "kind": "constructor",
                    "owner_fqn": owner + "." + name,
                    "name": "<init>",
                    "receiver_type": "",
                    "type_parameter_arity": arity,
                    "normalized_parameter_types": parameter_types,
                    "api_key": constructor_key,
                    "old_signature_sha": sha256_bytes(normalized.encode()),
                    "action": action,
                    "target_api_key": constructor_key,
                    "target_signature": normalized if not inputize else "G1_INPUTIZE:" + normalized,
                    "parameter_mapping": "identity" if not inputize else "existing-parameters+explicit-capability",
                    "default_mapping": "identity",
                    "caller_manifest": "compile-reference-fixture",
                    "batch": "D7.2" if d7_component_target else ("D2" if inputize else "FROZEN"),
                    "evidence": "primary-constructor",
                    "source_line": line,
                    "declared_type": "",
                    "mutability": "",
                })
    target_api = next(
        (row for row in rows if row.get("api_key") == D7_COMPONENT_TARGET_API_KEY),
        None,
    )
    if target_api is None:
        return rows
    rows.extend([
        {
            "row_type": "file",
            "path": D7_COMPONENT_SOURCE_PATH,
            "kind": "file",
            "owner_fqn": "org.lsposed.lsprivilege.ui.component.backend",
            "name": "CustomLuaConfig.kt",
            "receiver_type": "",
            "type_parameter_arity": 0,
            "normalized_parameter_types": "",
            "api_key": "file|" + D7_COMPONENT_SOURCE_PATH,
            "old_signature_sha": D7_COMPONENT_SOURCE_FILE_SHA,
            "action": "rename-source-1to1",
            "target_api_key": "file|" + D7_COMPONENT_TARGET_PATH,
            "target_signature": D7_COMPONENT_TARGET_PATH,
            "parameter_mapping": "identity",
            "default_mapping": "identity",
            "caller_manifest": "compile-reference-fixture",
            "batch": "D7.2",
            "evidence": "retired-component-source",
            "source_line": 1,
            "declared_type": "",
            "mutability": "",
        },
        {
            "row_type": "api",
            "path": D7_COMPONENT_SOURCE_PATH,
            "kind": "fun",
            "owner_fqn": "org.lsposed.lsprivilege.ui.component.backend",
            "name": "CustomLuaConfig",
            "receiver_type": "",
            "type_parameter_arity": 0,
            "normalized_parameter_types": (
                "BackendConfiguration.Document,(String) -> BackendConfigMutationResult"
                ","
            ),
            "api_key": D7_COMPONENT_SOURCE_API_KEY,
            "old_signature_sha": D7_COMPONENT_SOURCE_API_SHA,
            "action": "rename-source-1to1",
            "target_api_key": D7_COMPONENT_TARGET_API_KEY,
            "target_signature": target_api["target_signature"],
            "parameter_mapping": "identity",
            "default_mapping": "identity",
            "caller_manifest": "compile-reference-fixture",
            "batch": "D7.2",
            "evidence": "retired-component-api",
            "source_line": 28,
            "declared_type": "",
            "mutability": "",
        },
    ])
    return rows


def kotlin_source_paths(repo: Path) -> list[Path]:
    roots = (
        repo / "shared/src/jvmSharedMain/kotlin",
        repo / "shared/src/androidMain/kotlin",
        repo / "androidApp/src/main/kotlin",
    )
    return sorted(path for root in roots for path in root.rglob("*.kt"))


def architecture_logical_path(path: Path, repo: Path) -> str:
    """Map physical Android sources into the stable logical namespace used by boundary rules."""
    rel = relative(path, repo)
    if rel == "androidApp/src/main/AndroidManifest.xml":
        return "app/src/main/AndroidManifest.xml"
    for physical_root, logical_root in (
        ("shared/src/jvmSharedMain/composeResources/", "app/src/main/res/"),
        ("shared/src/androidMain/res/", "app/src/main/res/"),
        ("androidApp/src/main/aidl/", "app/src/main/aidl/"),
        ("androidApp/src/main/res/", "app/src/main/res/"),
        ("shared/src/jvmSharedMain/kotlin/", "app/src/main/kotlin/"),
        ("shared/src/androidMain/kotlin/", "app/src/main/kotlin/"),
        ("androidApp/src/main/kotlin/", "app/src/main/kotlin/"),
        ("androidApp/src/debug/kotlin/", "app/src/debug/kotlin/"),
        ("androidApp/src/testDebug/kotlin/", "app/src/testDebug/kotlin/"),
        ("shared/src/jvmTest/kotlin/", "app/src/test/kotlin/"),
        ("shared/src/androidHostTest/kotlin/", "app/src/test/kotlin/"),
        ("androidApp/src/test/", "app/src/test/"),
        ("shared/src/androidDeviceTest/kotlin/", "app/src/androidTest/kotlin/"),
        ("androidApp/src/androidTest/", "app/src/androidTest/"),
    ):
        if rel.startswith(physical_root):
            return logical_root + rel.removeprefix(physical_root)
    return rel


def android_source_path(repo: Path, logical_path: str) -> Path:
    """Resolve one stable Android ledger path to its current physical owner."""
    for logical_root, physical_roots in (
        (
            "app/src/main/kotlin/",
            (
                "shared/src/jvmSharedMain/kotlin",
                "shared/src/androidMain/kotlin",
                "androidApp/src/main/kotlin",
            ),
        ),
        ("app/src/debug/kotlin/", ("androidApp/src/debug/kotlin",)),
        ("app/src/testDebug/kotlin/", ("androidApp/src/testDebug/kotlin",)),
        (
            "app/src/main/res/",
            (
                "shared/src/jvmSharedMain/composeResources",
                "shared/src/androidMain/res",
                "androidApp/src/main/res",
            ),
        ),
        ("app/src/main/aidl/", ("androidApp/src/main/aidl",)),
    ):
        if logical_path.startswith(logical_root):
            suffix = logical_path.removeprefix(logical_root)
            for root in physical_roots:
                candidate = repo / root / suffix
                if candidate.is_file():
                    return candidate
    if logical_path == "app/src/main/AndroidManifest.xml":
        candidate = repo / "androidApp/src/main/AndroidManifest.xml"
        if candidate.is_file():
            return candidate
    for old_root, current_roots in (
        (
            "app/src/test/",
            ("shared/src/jvmTest", "shared/src/androidHostTest", "androidApp/src/test"),
        ),
        ("app/src/androidTest/", ("shared/src/androidDeviceTest", "androidApp/src/androidTest")),
        ("app/src/test/resources/", ("androidApp/src/test/resources",)),
    ):
        if logical_path.startswith(old_root):
            for current_root in current_roots if isinstance(current_roots, tuple) else (current_roots,):
                candidate = repo / current_root / logical_path.removeprefix(old_root)
                if candidate.is_file():
                    return candidate
    return repo / logical_path


def is_reflection_forbidden_scope(relative_path: str) -> bool:
    """Return whether one source belongs to the typed backend execution spine."""
    return relative_path in REFLECTION_FORBIDDEN_FILES or relative_path.startswith(
        REFLECTION_FORBIDDEN_PREFIXES
    )


def architecture_violations(repo: Path) -> list[str]:
    """Return forbidden Kotlin, AIDL, and native edges with stable source locations."""
    source_prefix = "app/src/main/kotlin/org/lsposed/lsprivilege/"
    icon_authority = source_prefix + "ui/icon/Icons.kt"
    composition_prefix = "org.lsposed.lsprivilege.composition.backend."
    import_pattern = re.compile(r"(?m)^\s*import\s+([A-Za-z_][A-Za-z0-9_.]*)")
    violations: list[str] = []
    log_hub_declarations: list[str] = []
    log_connector_declarations: list[str] = []

    for path in kotlin_source_paths(repo):
        rel = architecture_logical_path(path, repo)
        physical_rel = relative(path, repo)
        if not rel.startswith(source_prefix):
            continue
        layer = rel.removeprefix(source_prefix).split("/", 1)[0]
        raw_text = path.read_text(encoding="utf-8")
        stripped = strip_kotlin(raw_text)
        reflection_forbidden = is_reflection_forbidden_scope(physical_rel) or physical_rel == (
            "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/ui/icon/Icons.kt"
        )

        if rel.startswith((
            source_prefix + "backend/transport/",
            source_prefix + "backend/launcher/",
        )):
            violations.append(
                f"runhost-owner-boundary|{rel}:1|retired-owner-path"
            )

        retired_settings_patterns = (
            re.compile(r"\bandroid\.content\.SharedPreferences\b"),
            re.compile(r"\bgetSharedPreferences\s*\("),
            re.compile(r"\bSharedPreferences(?:UiPreferencesRepository|OperationalPreferencesAdapter)\b"),
            re.compile(r"\b(?:Payload|Finish)Document(?:V3|Repository|Codec)\b"),
            re.compile(r"\b(?:payload|finish)-v3\.json\b"),
        )
        for pattern in retired_settings_patterns:
            for match in pattern.finditer(stripped):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"superseded-settings-authority|{rel}:{line}|{match.group(0)}"
                )
        if rel in {
            source_prefix + "runhost/appuid/AppUidRunHostService.kt",
            source_prefix + "runhost/shizukushell/ShizukuShellRunHostService.kt",
        }:
            for match in re.finditer(
                r"\b(?:DataStoreFactory|dataStoreFile|getSharedPreferences)\b|androidx\.datastore\.",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"superseded-settings-authority|{rel}:{line}|secondary-process-store"
                )

        for match in re.finditer(
            r"\b(?:SharedPreferencesUiPreferencesRepository|"
            r"SharedPreferencesOperationalPreferencesAdapter|PayloadDocumentRepository|"
            r"PayloadDocumentCodec|PayloadDocumentV3|FinishDocumentRepository|"
            r"FinishDocumentCodec|FinishDocumentV3|getSharedPreferences)\b|"
            r"(?:payload|finish)-v3\.json",
            stripped,
        ):
            line = stripped.count("\n", 0, match.start()) + 1
            violations.append(
                f"superseded-settings-authority|{rel}:{line}|{match.group(0)}"
            )

        if rel in {
            source_prefix + "runhost/appuid/AppUidRunHostService.kt",
            source_prefix + "runhost/shizukushell/ShizukuShellRunHostService.kt",
        }:
            for match in re.finditer(
                r"\b(?:DataStore|DataStoreFactory|dataStoreFile|getSharedPreferences)\b|"
                r"androidx\.datastore\.",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"superseded-settings-authority|{rel}:{line}|secondary-process-store"
                )

        for match in re.finditer(
            r"\b(?:BackendSpec|BackendPlugin|BackendCarrierArtifact|BackendParameterRequirements|"
            r"BackendConfigurationSpec|BackendConfigSchema|BackendConfiguration|"
            r"BackendPresentationFact|BackendRegistrySnapshot|BackendCatalogPort|"
            r"GetBackendCatalogUseCase|BackendConfigRenderer|PackagedBackendArtifactResolver)\b",
            stripped,
        ):
            line = stripped.count("\n", 0, match.start()) + 1
            violations.append(
                f"backend-retired-contract|{rel}:{line}|{match.group(0)}"
            )

        for match in re.finditer(r"\b(?:AndroidRunSessionAdapter|FlowRequest)\b", stripped):
            line = stripped.count("\n", 0, match.start()) + 1
            violations.append(
                f"retired-run-owner|{rel}:{line}|{match.group(0)}"
            )

        for match in re.finditer(r"\bclass\s+LogHub\b", stripped):
            line = stripped.count("\n", 0, match.start()) + 1
            log_hub_declarations.append(f"{rel}:{line}")

        for match in re.finditer(r"\binterface\s+LogConnector\b", stripped):
            line = stripped.count("\n", 0, match.start()) + 1
            log_connector_declarations.append(f"{rel}:{line}")

        for match in re.finditer(r"\b(?:RunCoordinator|DebugProbe)\b|DEBUG-PROBE", raw_text):
            line = raw_text.count("\n", 0, match.start()) + 1
            violations.append(
                f"diagnose-native-boundary|{rel}:{line}|retired-{match.group(0)}"
            )

        if rel == source_prefix + "core/flow/Flow.kt":
            for match in re.finditer(r"\bfun\s+initialize\s*\(", stripped):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"diagnose-native-boundary|{rel}:{line}|public-flow-initialize"
                )

        if (
            rel == source_prefix + "backend/registry/BackendRegistry.kt"
            or rel.startswith(source_prefix + "backend/backends/diagnose/")
        ):
            for match in re.finditer(r"\bBuildConfig\b", stripped):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"diagnose-native-boundary|{rel}:{line}|diagnose-build-type-gate"
                )

        for match in re.finditer(r"\bNative\s*\.\s*load\s*\(", stripped):
            line = stripped.count("\n", 0, match.start()) + 1
            if rel != source_prefix + "backend/backends/diagnose/jna/DiagnoseNativeBinding.kt":
                violations.append(
                    f"diagnose-native-boundary|{rel}:{line}|arbitrary-jna-loader"
                )

        for match in import_pattern.finditer(stripped):
            imported = match.group(1)
            line = stripped.count("\n", 0, match.start()) + 1
            import_line_start = stripped.rfind("\n", 0, match.start()) + 1
            import_line_end = stripped.find("\n", match.end())
            import_line = stripped[
                import_line_start:len(stripped) if import_line_end < 0 else import_line_end
            ].strip()
            rule = ""
            if imported.startswith((
                "org.lsposed.lsprivilege.backend.transport.",
                "org.lsposed.lsprivilege.backend.launcher.",
            )):
                rule = "runhost-owner-boundary"
            elif layer == "core" and imported.startswith((
                "android.",
                "androidx.",
                "org.lsposed.lsprivilege.data.",
                "org.lsposed.lsprivilege.run.",
                "java.io.File",
            )):
                rule = "core-outer-dependency"
            elif rel.startswith(source_prefix + "core/runhost/") and imported.startswith((
                "android.",
                "androidx.",
                "org.lsposed.lsprivilege.data.",
                "org.lsposed.lsprivilege.run.",
                "org.lsposed.lsprivilege.composition.",
            )):
                rule = "runhost-owner-boundary"
            elif rel.startswith(source_prefix + "data/run/") and imported.startswith(
                "org.lsposed.lsprivilege.backend."
            ):
                rule = "runhost-owner-boundary"
            elif rel.startswith(source_prefix + "backend/backends/") and imported.startswith(
                "org.lsposed.lsprivilege.run."
            ):
                rule = "runhost-owner-boundary"
            elif reflection_forbidden and imported.startswith(("java.lang.reflect.", "kotlin.reflect.")):
                rule = "runtime-reflection"
            elif imported.startswith(composition_prefix):
                rule = "backend-composition-boundary"
            elif rel != icon_authority and (
                imported == "androidx.compose.material.icons.Icons"
                or imported.startswith("androidx.compose.material.icons.")
                or imported == "top.yukonga.miuix.kmp.icon.MiuixIcons"
                or imported.startswith("top.yukonga.miuix.kmp.icon.basic.")
                or imported.startswith("top.yukonga.miuix.kmp.icon.extended.")
            ):
                rule = "project-icon-authority"
            elif (
                rel.startswith(source_prefix + "domain/backend/")
                or rel.startswith(source_prefix + "backend/declarations/")
            ) and imported.startswith("org.lsposed.lsprivilege.backend.backends."):
                rule = "backend-declaration-concrete-implementation"
            elif rel.startswith(source_prefix + "backend/backends/") and imported.startswith(
                (
                    "org.lsposed.lsprivilege.core.rootscript.",
                    "org.lsposed.lsprivilege.domain.finish.",
                    "org.lsposed.lsprivilege.domain.payload.",
                )
            ):
                rule = "backend-product-script-authority"
            elif layer == "domain" and (
                imported.startswith("android.")
                or imported.startswith("androidx.compose.")
                or imported.startswith(
                    (
                        "org.lsposed.lsprivilege.ui.",
                        "org.lsposed.lsprivilege.data.",
                        "org.lsposed.lsprivilege.backend.",
                        "org.lsposed.lsprivilege.core.",
                    ),
                )
            ):
                rule = "domain-outer-dependency"
            elif (
                rel.startswith(source_prefix + "data/backend/")
                and imported.startswith("org.lsposed.lsprivilege.backend.backends.")
            ):
                rule = "data-backend-concrete-implementation"
            elif (
                layer == "core"
                and imported.startswith("org.lsposed.lsprivilege.backend.backends.")
            ):
                rule = "core-concrete-backend-implementation"
            elif (
                rel.startswith(source_prefix + "backend/backends/")
                and imported.startswith("org.lsposed.lsprivilege.data.cve")
            ):
                rule = "backend-data-cve-reverse-dependency"
            elif layer in {"data", "backend"} and imported.startswith("org.lsposed.lsprivilege.ui."):
                rule = f"{layer}-ui-reverse-dependency"
            elif layer in {"data", "backend", "core"} and imported.startswith("androidx.compose."):
                rule = "non-ui-compose-dependency"
            elif layer == "ui" and imported.startswith(
                (
                    "org.lsposed.lsprivilege.data.",
                    "org.lsposed.lsprivilege.backend.",
                    "org.lsposed.lsprivilege.core.",
                ),
            ):
                rule = "ui-implementation-dependency"
            elif layer == "ui" and (
                imported == "android.content.SharedPreferences"
                or imported.startswith("rikka.shizuku.")
            ):
                rule = "ui-direct-platform-authority"
            if rule:
                violations.append(f"{rule}|{rel}:{line}|{imported}")

        body_without_imports = re.sub(r"(?m)^\s*import\s+[^\n]+$", "", stripped)
        if layer == "core":
            for match in re.finditer(
                r"\b(?:androidx?\.|com\.lsprivilege\.app\.(?:data|run)\.|"
                r"java\.io\.File\b|ParcelFileDescriptor\b)",
                body_without_imports,
            ):
                line = body_without_imports.count("\n", 0, match.start()) + 1
                violations.append(
                    f"core-outer-dependency|{rel}:{line}|{match.group(0)}"
                )
        if (
            not rel.startswith(source_prefix + "composition/backend/")
            and composition_prefix in body_without_imports
        ):
            line = body_without_imports.count("\n", 0, body_without_imports.index(composition_prefix)) + 1
            violations.append(
                f"backend-composition-boundary|{rel}:{line}|fully-qualified-composition-reference"
            )
        for match in re.finditer(r"\b(?:BackendRegistry|BackendDefinition|BackendRuntime)\b", stripped):
            line = stripped.count("\n", 0, match.start()) + 1
            violations.append(
                f"backend-composition-boundary|{rel}:{line}|retired-static-{match.group(0)}"
            )

        if layer == "ui":
            for token, pattern in (
                ("getSharedPreferences", re.compile(r"\bgetSharedPreferences\s*\(")),
                ("Shizuku", re.compile(r"\bShizuku\.")),
            ):
                for match in pattern.finditer(stripped):
                    line = stripped.count("\n", 0, match.start()) + 1
                    violations.append(f"ui-direct-platform-authority|{rel}:{line}|{token}")

        if reflection_forbidden:
            for token, pattern in (
                ("Class.forName", re.compile(r"\bClass\s*\.\s*forName\s*\(")),
                ("getDeclaredMethod", re.compile(r"\.\s*getDeclaredMethod\s*\(")),
                ("getDeclaredField", re.compile(r"\.\s*getDeclaredField\s*\(")),
                ("getMethod", re.compile(r"\.\s*getMethod\s*\(")),
                ("getField", re.compile(r"\.\s*getField\s*\(")),
            ):
                for match in pattern.finditer(stripped):
                    line = stripped.count("\n", 0, match.start()) + 1
                    violations.append(f"runtime-reflection|{rel}:{line}|{token}")

        if rel != icon_authority:
            for match in re.finditer(
                r"\b(?:androidx\.compose\.material\.icons|"
                r"top\.yukonga\.miuix\.kmp\.icon)"
                r"(?:\.[A-Za-z_][A-Za-z0-9_]*)+",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"project-icon-authority|{rel}:{line}|{match.group(0)}"
                )

        for match in re.finditer(
            r"\b(?:RunLogExportOpening|RunLogExportOpenResult|RunLogExportPort|"
            r"RunLogExportSession|RunLogExportCompletion|awaitWithin|awaitClosed|"
            r"RunLogSinkCompletion|completionMonitor|completionMonitorJob|"
            r"completion_monitor|"
            r"FormatWork|documentSequence|formatDrainActive|lastDequeuedSequence|"
            r"OPEN_WAIT_MS|TERMINAL_DRAIN_MS)\b",
            stripped,
        ):
            line = stripped.count("\n", 0, match.start()) + 1
            violations.append(
                f"superseded-run-log-topology|{rel}:{line}|{match.group(0)}"
            )

        krpc_server_variable = re.search(
            r"\b(?:private\s+)?val\s+server\s*=\s*(?:RunLoggingKrpcServer|RunHostKrpcServer|KrpcServer)\s*\(",
            stripped,
        )
        for match in re.finditer(r"\bawaitCompletion\b", stripped):
            receiver = re.search(r"\b([A-Za-z_][A-Za-z0-9_]*)\s*\.\s*$", stripped[:match.start()])
            if krpc_server_variable and receiver and receiver.group(1) == "server":
                continue
            line = stripped.count("\n", 0, match.start()) + 1
            violations.append(
                f"superseded-run-log-topology|{rel}:{line}|awaitCompletion"
            )

        if rel in {
            source_prefix + "core/log/LogHub.kt",
            source_prefix + "data/run/AndroidLogSinkFactory.kt",
            source_prefix + "domain/run/LogDocumentFormatter.kt",
        }:
            for match in re.finditer(r"\b(?:COMMAND_CAPACITY|MAX_QUEUED_LOGS|renderCanonicalDocument|GLLOG1|ByteArrayOutputStream)\b", stripped):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(f"superseded-run-log-topology|{rel}:{line}|{match.group(0)}")

        if rel == source_prefix + "core/log/LogHub.kt":
            for match in re.finditer(
                r"\b(?:FdLogConnector|RunHostLogConnector|KotlinLogConnector|"
                r"ParcelFileDescriptor|IRunHost|IRunHostCallback|DiagnoseJnaLibrary)\b",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"superseded-run-log-topology|{rel}:{line}|source-specific-hub-{match.group(0)}"
                )

        if rel in {
            source_prefix + "core/log/LogHub.kt",
            source_prefix + "data/runhost/client/AppRunHostClient.kt",
            source_prefix + "data/runhost/client/ShizukuRunHostClient.kt",
        }:
            for match in re.finditer(
                r"\(\s*LogRecord\s*\)\s*->\s*Unit|\btoDomainOrNull\b",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"superseded-run-log-topology|{rel}:{line}|direct-log-callback-{match.group(0)}"
                )

        if rel in {
            source_prefix + "core/log/LogHub.kt",
            source_prefix + "core/log/KotlinLogConnector.kt",
            source_prefix + "data/runhost/client/RunHostLogConnector.kt",
            source_prefix + "data/run/AndroidLogSinkFactory.kt",
        }:
            for match in re.finditer(
                r"\bChannel(?:\s*<[^>\n]+>)?\s*\(\s*"
                r"(?:capacity\s*=\s*)?([^,\)\n]+)",
                stripped,
            ):
                capacity = re.sub(r"\s+", "", match.group(1))
                if capacity != "Channel.UNLIMITED":
                    line = stripped.count("\n", 0, match.start()) + 1
                    violations.append(
                        f"superseded-run-log-topology|{rel}:{line}|bounded-log-channel-{capacity}"
                    )

        for match in re.finditer(
            r"(?m)^.*(?:\b(?:sort|sorted)\w*\b.*\b(?:sourceElapsedMs|elapsedRealtimeMs)\b|"
            r"\b(?:sourceElapsedMs|elapsedRealtimeMs)\b.*\b(?:sort|sorted)\w*\b).*$",
            stripped,
        ):
            line = stripped.count("\n", 0, match.start()) + 1
            violations.append(
                f"superseded-run-log-topology|{rel}:{line}|source-clock-ordering"
            )

        if rel in {
            source_prefix + "data/runhost/client/AppRunHostClient.kt",
            source_prefix + "data/runhost/client/ShizukuRunHostClient.kt",
        }:
            for match in re.finditer(
                r"\b(?:LogSink|LogSinkFactory|AndroidLogSinkFactory|RunLogSink|RunLogSinkFactory)\b",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"runhost-client-log-sink-owner|{rel}:{line}|{match.group(0)}"
                )

        if rel == source_prefix + "core/log/LogHub.kt":
            for match in re.finditer(
                r"\b(?:activeJob|abortRequested|requestAbort|RunDispatchLease|"
                r"RunExecutionResult|LogConnector|LogConnectorEnd)\b",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(f"run-execution-owner|{rel}:{line}|log-hub-{match.group(0)}")

        if rel == source_prefix + "core/run/RunSessionCoordinator.kt":
            required = {
                "execution job": r"\bactiveExecution\b",
                "slot reservation": r"\bexecutionReserved\b",
                "terminal claim": r"\bterminalClaim\b",
                "lease finalizer": r"\bcloseLease\s*\(",
                "run logging session": r"logSessionFactory\.openRun\s*\(",
                "typed finish projection": r"logProjection\.projectExecution\s*\(",
            }
            for label, pattern in required.items():
                if re.search(pattern, stripped) is None:
                    violations.append(
                        f"run-execution-owner|{rel}:1|coordinator-missing-{label.replace(' ', '-') }"
                    )

        if rel == source_prefix + "data/runhost/client/AndroidRunHostDispatchAdapter.kt":
            if re.search(r"connector\.collect\s*\(\s*emit\s*\)", stripped) is None:
                violations.append(f"run-execution-owner|{rel}:1|transport-missing-source-collect")
            if re.search(r"finally\s*\{\s*connector\.close\s*\(\)", stripped) is None:
                violations.append(f"run-execution-owner|{rel}:1|transport-missing-source-close")
            if "LogConnectorEnd.Incomplete" not in stripped:
                violations.append(f"run-execution-owner|{rel}:1|transport-missing-incomplete-result")

        if rel.startswith(source_prefix + "backend/backends/"):
            for match in re.finditer(
                r"\b(?:RootScriptRenderer|PayloadScriptRenderer|RootScriptResultCodec|"
                r"PayloadDefinition|FinishDefinition|ProcessBuilder)\b",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"backend-product-script-authority|{rel}:{line}|{match.group(0)}"
                )

        if rel in {
            source_prefix + "domain/backend/BackendSpec.kt",
            source_prefix + "backend/declarations/BackendPlugin.kt",
        }:
            for match in re.finditer(
                r"\b(?:BackendCve\w*|Cve[0-9]\w*|A301\w*|DebugProbe\w*|Glued\w*|CustomLua\w*)\b",
                stripped,
            ):
                line = stripped.count("\n", 0, match.start()) + 1
                violations.append(
                    f"backend-declaration-concrete-implementation|{rel}:{line}|{match.group(0)}"
                )

    if log_hub_declarations:
        violations.append(
            "superseded-run-log-topology|app/src/main/kotlin:1|log-hub-declarations="
            + ",".join(log_hub_declarations)
        )

    if len(log_connector_declarations) != 1 or not log_connector_declarations[0].startswith(
        source_prefix + "domain/run/LogConnector.kt:"
    ):
        violations.append(
            "superseded-run-log-topology|app/src/main/kotlin:1|log-connector-declarations="
            + ",".join(log_connector_declarations)
        )

    binding_path = repo / (
        source_prefix + "backend/backends/diagnose/jna/DiagnoseNativeBinding.kt"
    )
    if binding_path.is_file():
        binding_text = binding_path.read_text(encoding="utf-8")
        exact_loads = re.findall(
            r'Native\s*\.\s*load\s*\(\s*"lsprivilege_diagnose"\s*,\s*'
            r'DiagnoseJnaLibrary::class\.java\s*\)',
            binding_text,
        )
        if len(exact_loads) != 1:
            violations.append(
                "diagnose-native-boundary|"
                + relative(binding_path, repo)
                + ":1|constant-name-load-count="
                + str(len(exact_loads))
            )

    # BXP3-B1 keeps the legacy Diagnose implementation/package payload isolated; the current SDK
    # Host may also provide its shared JNA runtime dependency and v2 native search-path setup.
    retired_host_paths = (
        source_prefix + "composition/backend/BackendDefinition.kt",
        source_prefix + "composition/backend/BackendRegistry.kt",
        source_prefix + "composition/backend/DiagnoseBackendDefinition.kt",
        source_prefix + "composition/backend/CustomBackendDefinition.kt",
        source_prefix + "backend/declarations/BackendRuntime.kt",
        source_prefix + "backend/backends/diagnose/DiagnoseBackendRuntime.kt",
        source_prefix + "backend/backends/diagnose/DiagnoseFlow.kt",
        source_prefix + "backend/backends/diagnose/jna/DiagnoseJnaLibrary.kt",
        source_prefix + "backend/backends/diagnose/jna/DiagnoseNativeBinding.kt",
    )
    for rel in retired_host_paths:
        if android_source_path(repo, rel).exists():
            violations.append(f"plugin-owner-boundary|{rel}:1|retired-host-plugin-owner")

    for rel in ("androidApp/src/main/cpp",):
        if (repo / rel).exists():
            violations.append(f"plugin-owner-boundary|{rel}:1|host-native-build-owner")

    app_build = repo / "androidApp/build.gradle.kts"
    if app_build.is_file():
        app_build_text = app_build.read_text(encoding="utf-8")
        for token, pattern in (
            ("host-native-build", r"\bexternalNativeBuild\s*\{"),
            (
                "diagnose-implementation-dependency",
                r"(?:api|implementation|runtimeOnly)\s*\(\s*project\s*\(\s*"
                r"[\"']:\s*bundled-plugins:diagnose[\"']",
            ),
        ):
            match = re.search(pattern, app_build_text)
            if match:
                line = app_build_text.count("\n", 0, match.start()) + 1
                violations.append(f"plugin-owner-boundary|androidApp/build.gradle.kts:{line}|{token}")

    plugin_source_roots = (repo / "plugin-devel", repo / "bundled-plugins")
    for plugin_source_root in plugin_source_roots:
        if not plugin_source_root.is_dir():
            continue
        for path in sorted(plugin_source_root.rglob("*")):
            if not path.is_file() or "build" in path.parts or ".cxx" in path.parts:
                continue
            if path.suffix not in {".kt", ".java", ".c", ".cc", ".cpp", ".h", ".hpp"}:
                continue
            text = path.read_text(encoding="utf-8", errors="replace")
            match = re.search(r"(?m)^\s*import\s+org\.lsposed\.lsprivilege\.(?:AppContainer(?:\.|$)|(?:core|composition|data|domain|ui|runhost|logging|backend|run)\.)", strip_kotlin(text))
            if match:
                rel = relative(path, repo)
                line = text.count("\n", 0, match.start()) + 1
                violations.append(f"plugin-owner-boundary|{rel}:{line}|plugin-to-host-edge")

    required_plugin_owners = {
        source_prefix + "data/plugin/AndroidPluginHostBootstrap.kt": r"\bclass\s+AndroidPluginHostBootstrap\b",
    }
    for rel, pattern in required_plugin_owners.items():
        path = android_source_path(repo, rel)
        count = 0 if not path.is_file() else len(
            re.findall(pattern, strip_kotlin(path.read_text(encoding="utf-8")))
        )
        if count != 1:
            violations.append(f"plugin-owner-boundary|{rel}:1|required-owner-declaration-count={count}")

    runhost_paths = {
        "session": "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostSession.kt",
        "endpoint": "androidApp/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt",
        "app_entry": "androidApp/src/main/kotlin/org/lsposed/lsprivilege/runhost/appuid/AppUidRunHostService.kt",
        "shizuku_entry": "androidApp/src/main/kotlin/org/lsposed/lsprivilege/runhost/shizukushell/ShizukuShellRunHostService.kt",
        "aidl": "androidApp/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl",
    }
    runhost_texts: dict[str, str] = {}
    for owner, rel in runhost_paths.items():
        path = repo / rel
        if not path.is_file():
            violations.append(f"runhost-owner-boundary|{rel}:1|missing-{owner}")
            continue
        content = path.read_text(encoding="utf-8")
        runhost_texts[owner] = strip_kotlin(content) if path.suffix in {".kt", ".aidl"} else content

    aidl_text = runhost_texts.get("aidl", "")
    transaction_pairs = re.findall(r"\b(?:int|void|IRunHostKrpcEndpoint)\s+(\w+)\s*\([^;]*?\)\s*=\s*(\d+)\s*;", aidl_text, re.S)
    expected_transactions = {
        "requestClose": "6",
        "openKrpcEndpoint": "7",
        "prepareExecution": "8",
        "destroy": "16777114",
    }
    if dict(transaction_pairs) != expected_transactions:
        violations.append(f"runhost-owner-boundary|{runhost_paths['aidl']}:1|unexpected-transaction-map={dict(transaction_pairs)}")

    endpoint_text = runhost_texts.get("endpoint", "")
    for fact, pattern in (
        ("parcel-size-check", r"request\.parcelDataSize\s*\(\s*\)"),
        ("read-only-regular-file-check", r"requireReadOnlyRegularFileFacts\s*\("),
        ("logging-rpc-bootstrap", r"session\.openLogging\s*\(\s*identity\s*,\s*endpoint\s*\)"),
        ("physical-execution-prepare", r"session\.prepareExecution\s*\("),
    ):
        if re.search(pattern, endpoint_text) is None:
            violations.append(f"runhost-owner-boundary|{runhost_paths['endpoint']}:1|missing-{fact}")

    forbidden_runhost = re.compile(
        r"\b(?:setCallback|RunHostController|RunHostStateMachine|RunHostLogSource|"
        r"RunHostRequestModel|RunHostSnapshotModel|RunHostSnapshotReply|IRunHostCallback|"
        r"RunHostPluginLoader|PluginBackendFlow|AndroidRunHostPreparationAdapter|"
        r"AppRunHostClient|ShizukuRunHostClient|RunHostSnapshotPoller|"
        r"AndroidPluginArchiveVerifier|AndroidPluginCatalogStore|PluginObjectSource|"
        r"PluginCatalogState|AndroidRunInputFreezer|AndroidFrozenRunInputLease|"
        r"RunInputCutoff|ExecutionDomainVerifier|BackendFlowInput|PublishedFlowArtifact|"
        r"RootManagerArtifactResolver|RunReportComposer|SequentialFlow|RootScriptResultReader|"
        r"AndroidRootScriptResultReader|RootScriptDecodeOutcome)\b|"
        r"org\.lsposed\.lsprivilege\.plugin\.api\.v1"
    )
    for path in kotlin_source_paths(repo):
        if path.suffix != ".kt":
            continue
        text = strip_kotlin(path.read_text(encoding="utf-8", errors="replace"))
        match = forbidden_runhost.search(text)
        if match:
            rel = relative(path, repo)
            line = text.count("\n", 0, match.start()) + 1
            violations.append(f"runhost-owner-boundary|{rel}:{line}|forbidden-retired-runhost-symbol={match.group(0)}")

    for owner in ("session", "endpoint", "app_entry", "shizuku_entry"):
        text = runhost_texts.get(owner, "")
        if re.search(r"\b(?:override\s+)?fun\s+(?:setCallback|prepare|start|getSnapshot|cancel)\s*\(", text):
            violations.append(f"runhost-owner-boundary|{runhost_paths[owner]}:1|legacy-business-method")
    for owner in ("app_entry", "shizuku_entry"):
        text = runhost_texts.get(owner, "")
        for method in ("requestClose", "openKrpcEndpoint", "prepareExecution"):
            if method == "requestClose":
                pattern = r"endpoint\s*\.\s*requestClose\s*\("
            else:
                pattern = rf"override\s+fun\s+{method}\s*\("
            if re.search(pattern, text) is None:
                violations.append(f"runhost-owner-boundary|{runhost_paths[owner]}:1|missing-{method}")
        if re.search(r"session\.frameworkDestroyAuthorized\s*\(\s*\)", text) is None:
            violations.append(f"runhost-owner-boundary|{runhost_paths[owner]}:1|missing-destroy-gate")

    old_aidl_pattern = re.compile(
        r"\b(?:" + "|".join(re.escape(name) for name in OLD_AIDL_CONTRACTS) + r")\b"
    )
    kotlin_jni_patterns = (
        ("external-fun", re.compile(r"\bexternal\s+fun\b")),
        ("System.load", re.compile(r"\bSystem\s*\.\s*load(?:Library)?\s*\(")),
    )
    contract_paths = sorted((repo / "shared/src").rglob("*.kt"))
    contract_paths += sorted((repo / "androidApp/src").rglob("*.kt"))
    contract_paths += sorted((repo / "androidApp/src/main/aidl").rglob("*.aidl"))
    contract_paths += [
        repo / "androidApp/src/main/AndroidManifest.xml",
        repo / "androidApp/proguard-rules.pro",
        repo / "androidApp/build.gradle.kts",
    ]
    for path in contract_paths:
        if not path.is_file():
            continue
        rel = relative(path, repo)
        text = path.read_text(encoding="utf-8", errors="replace")
        for match in old_aidl_pattern.finditer(text):
            line = text.count("\n", 0, match.start()) + 1
            violations.append(
                f"old-aidl-transaction|{rel}:{line}|{match.group(0)}"
            )
        if path.suffix == ".kt":
            stripped = strip_kotlin(text)
            for token, pattern in kotlin_jni_patterns:
                for match in pattern.finditer(stripped):
                    line = stripped.count("\n", 0, match.start()) + 1
                    violations.append(
                        f"manual-jni-object-marshalling|{rel}:{line}|{token}"
                    )
    for name, rel in OLD_AIDL_CONTRACTS.items():
        if (repo / rel).exists():
            violations.append(f"old-aidl-transaction|{rel}:1|{name}")

    manual_jni_pattern = re.compile(
        r"\b(?:JNIEnv|JavaVM|jobject|jclass|jstring|jarray|NewGlobalRef|"
        r"DeleteGlobalRef|GetObjectClass|Call[A-Za-z]+Method|RegisterNatives|FindClass|"
        r"Java_[A-Za-z0-9_]+)\b"
    )
    return sorted(set(violations))


def file_action_rows(repo: Path) -> list[dict[str, object]]:
    paths = kotlin_source_paths(repo)
    paths += sorted((repo / "androidApp/src/test/kotlin").rglob("*.kt"))
    paths += sorted((repo / "androidApp/src/androidTest/kotlin").rglob("*.kt"))
    paths += sorted((repo / "shared/src/jvmTest/kotlin").rglob("*.kt"))
    paths += sorted((repo / "shared/src/androidHostTest/kotlin").rglob("*.kt"))
    paths += sorted((repo / "shared/src/androidDeviceTest/kotlin").rglob("*.kt"))
    paths += sorted((repo / "androidApp/src/test/resources/architecture").glob("*"))
    paths += [
        android_source_path(repo, rel)
        for rel in sorted(
            set(BXP3_B1_FILE_MOVES.values())
            | BXP3_B1_ADD_TARGETS
            | BXP3_B1_MODIFY_TARGETS
            | H6_LOGGING_ADD_TARGETS
            | H6_LOGGING_RPC_ADD_TARGETS
            | H6_EXECUTION_TEST_SUPPORT_ADD_TARGETS
            | H6_LOGGING_RPC_MODIFY_TARGETS
            | RUNHOST_CURRENT_ADD_PATHS
            | RUNHOST_CURRENT_MODIFY_PATHS
        )
        if rel.startswith("app/") and android_source_path(repo, rel).is_file()
    ]
    paths += [
        android_source_path(repo, rel)
        for rel in sorted(
            SETTINGS_ADD_TARGETS
            | SETTINGS_MODIFY_TARGETS
            | set(SETTINGS_FILE_MOVES.values())
        )
        if android_source_path(repo, rel).is_file()
    ]
    paths += [android_source_path(repo, rel) for rel in sorted(AUTOMATIC_LOG_TEST_TARGETS) if android_source_path(repo, rel).is_file()]
    paths += [android_source_path(repo, rel) for rel in sorted(R6_KOTLIN_TARGETS) if android_source_path(repo, rel).is_file()]
    paths += [android_source_path(repo, rel) for rel in sorted(LOG_V3_KOTLIN_TARGETS) if android_source_path(repo, rel).is_file()]
    paths += [android_source_path(repo, rel) for rel in sorted(HND_MODIFY_TARGETS | HND_ADD_TARGETS) if android_source_path(repo, rel).is_file()]
    paths += [
        android_source_path(repo, rel)
        for rel in sorted(
            RUNHOST_DEDUP_ADD_TARGETS | RUNHOST_DEDUP_MODIFY_TARGETS
        )
        if android_source_path(repo, rel).is_file()
    ]
    paths += [
        android_source_path(repo, rel)
        for rel in sorted(
            set(RUN_CORE_FILE_MOVES.values())
            | RUN_CORE_ADD_TARGETS
            | RUN_CORE_MODIFY_TARGETS
            | RUN_CORE_FROZEN_TARGETS
        )
        if android_source_path(repo, rel).is_file()
    ]
    paths += [
        android_source_path(repo, rel)
        for rel in sorted(
            set(RUNHOST_OWNER_FILE_MOVES.values())
            | RUNHOST_OWNER_ADD_TARGETS
            | RUNHOST_OWNER_MODIFY_TARGETS
        )
        if android_source_path(repo, rel).is_file()
    ]
    paths += [
        android_source_path(repo, rel)
        for rel in sorted(
            set(BACKEND_CORE_FILE_MOVES.values())
            | BACKEND_CORE_ADD_TARGETS
            | BACKEND_CORE_MODIFY_TARGETS
        )
        if android_source_path(repo, rel).is_file()
    ]
    paths += sorted((repo / "androidApp/src/main/aidl").rglob("*.aidl"))
    paths += sorted((repo / "androidApp/src/main/res").rglob("*.xml"))
    paths += sorted((repo / "shared/src/jvmSharedMain/composeResources").rglob("*.xml"))
    paths += sorted((repo / "shared/src/androidMain/res").rglob("*.xml"))
    paths += [repo / "androidApp/src/main/AndroidManifest.xml"]
    rows: list[dict[str, object]] = []
    component_roots = (
        "shared/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/ui/component/",
        "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/ui/component/",
        "androidApp/src/main/kotlin/org/lsposed/lsprivilege/ui/component/",
    )
    d7_move_targets = set(D7_FILE_MOVES.values())
    r6_move_targets = set(R6_FILE_MOVES.values())
    log_v3_move_targets = set(LOG_V3_FILE_MOVES.values())
    backend_core_move_targets = set(BACKEND_CORE_FILE_MOVES.values())
    settings_move_targets = set(SETTINGS_FILE_MOVES.values())
    runhost_owner_move_targets = set(RUNHOST_OWNER_FILE_MOVES.values())
    run_core_move_targets = set(RUN_CORE_FILE_MOVES.values())
    bxp3_b1_move_targets = set(BXP3_B1_FILE_MOVES.values())
    for path in sorted(set(paths)):
        physical_rel = relative(path, repo)
        rel = architecture_logical_path(path, repo)
        text = path.read_text(encoding="utf-8", errors="replace")
        action = "freeze"
        target = rel
        batch = "FROZEN"
        evidence = "existing-unlisted-path"
        if rel in RUNHOST_CURRENT_MODIFY_PATHS:
            action = "modify-in-place"
            batch = RUNHOST_CURRENT_BATCH
            evidence = "current-runhost-seam"
        elif rel in RUNHOST_CURRENT_ADD_PATHS:
            action = "added-approved"
            batch = RUNHOST_CURRENT_BATCH
            evidence = "current-runhost-seam"
        elif rel in H6_LOGGING_RPC_MODIFY_TARGETS:
            action = "modify-in-place"
            batch = H6_LOGGING_RPC_BATCH
            evidence = "approved-kotlinx-rpc-logging-boundary"
        elif rel in H6_EXECUTION_TEST_SUPPORT_ADD_TARGETS:
            action = "added-approved"
            batch = "P-BACKEND-X-002/H6/3B-3"
            evidence = "host-fixture-test-support-only"
        elif rel in H6_LOGGING_RPC_ADD_TARGETS:
            action = "added-approved"
            batch = H6_LOGGING_RPC_BATCH
            evidence = "kotlinx-rpc-logging-target"
        elif rel in BXP3_B1_FILE_MOVES:
            action = "move-source-1to1"
            target = BXP3_B1_FILE_MOVES[rel]
            batch = BXP3_B1_BATCH
            evidence = "retired-builtin-backend-owner"
        elif rel in BXP3_B1_FILE_DELETES:
            action = "delete"
            target = "ABSENT"
            batch = BXP3_B1_BATCH
            evidence = "removed-static-backend-owner"
        elif rel in BXP3_B1_MODIFY_TARGETS:
            action = "modify-in-place"
            batch = BXP3_B1_BATCH
            evidence = "builtin-plugin-integration-boundary"
        elif rel in BXP3_B1_ADD_TARGETS or rel in bxp3_b1_move_targets:
            action = "move-target-1to1" if rel in bxp3_b1_move_targets else "added-approved"
            batch = BXP3_B1_BATCH
            evidence = "builtin-plugin-target"
        elif rel in RUNHOST_DEDUP_MODIFY_TARGETS:
            action = "modify-in-place"
            batch = RUNHOST_DEDUP_BATCH
            evidence = "approved-runhost-dedup-boundary"
        elif rel in RUNHOST_DEDUP_ADD_TARGETS:
            action = "added-approved"
            batch = RUNHOST_DEDUP_BATCH
            evidence = "runhost-dedup-target"
        elif rel in RUN_CORE_FILE_MOVES:
            action = "move-source-1to1"
            target = RUN_CORE_FILE_MOVES[rel]
            batch = RUN_CORE_BATCH
            evidence = "retired-run-core-source"
        elif rel in RUNHOST_CURRENT_DELETE_PATHS:
            action = "delete"
            target = "ABSENT"
            batch = RUNHOST_CURRENT_BATCH
            evidence = "retired-v1-runhost-path"
        elif rel in RUN_CORE_FILE_DELETES:
            action = "delete"
            target = "ABSENT"
            batch = RUN_CORE_BATCH
            evidence = "removed-run-core-owner"
        elif rel in RUN_CORE_MODIFY_TARGETS:
            action = "modify-in-place"
            batch = RUN_CORE_BATCH
            evidence = "approved-run-core-boundary"
        elif rel in RUN_CORE_ADD_TARGETS or rel in run_core_move_targets:
            action = "move-target-1to1" if rel in run_core_move_targets else "added-approved"
            batch = RUN_CORE_BATCH
            evidence = "run-core-target"
        elif rel in RUN_CORE_FROZEN_TARGETS:
            action = "freeze"
            batch = RUN_CORE_BATCH
            evidence = "unchanged-run-core-contract"
        elif rel in RUNHOST_OWNER_FILE_MOVES:
            action = "move-source-1to1"
            target = RUNHOST_OWNER_FILE_MOVES[rel]
            batch = RUNHOST_OWNER_BATCH
            evidence = "stale-runhost-owner-source"
        elif rel in RUNHOST_OWNER_FILE_DELETES:
            action = "delete"
            target = "ABSENT"
            batch = RUNHOST_OWNER_BATCH
            evidence = "caller-zero-runhost-owner-source"
        elif rel in RUNHOST_OWNER_MODIFY_TARGETS:
            action = "modify-in-place"
            batch = RUNHOST_OWNER_BATCH
            evidence = "runhost-owner-caller-closure"
        elif rel in RUNHOST_OWNER_ADD_TARGETS or rel in runhost_owner_move_targets:
            action = "move-target-1to1" if rel in runhost_owner_move_targets else "added-approved"
            batch = RUNHOST_OWNER_BATCH
            evidence = "runhost-owner-target"
        elif rel in H6_LOGGING_ADD_TARGETS:
            action = "added-approved"
            batch = "P-BACKEND-X-002/H6/batch02"
            evidence = "h6-log-transport-contract-test"
        elif rel in RUNHOST_OWNER_FROZEN_AIDL:
            action = "freeze"
            batch = RUNHOST_OWNER_BATCH
            evidence = "unchanged-runhost-wire-contract"
        elif rel in SETTINGS_FILE_MOVES:
            action = "move-source-1to1"
            target = SETTINGS_FILE_MOVES[rel]
            batch = SETTINGS_BATCH
            evidence = "stale-settings-source"
        elif rel in SETTINGS_FILE_DELETES:
            action = "delete"
            target = "ABSENT"
            batch = SETTINGS_BATCH
            evidence = "stale-settings-authority"
        elif rel in SETTINGS_MODIFY_TARGETS:
            action = "modify-in-place"
            batch = SETTINGS_BATCH
            evidence = "typed-datastore-integration"
        elif rel in SETTINGS_ADD_TARGETS or rel in settings_move_targets:
            action = "move-target-1to1" if rel in settings_move_targets else "added-approved"
            batch = SETTINGS_BATCH
            evidence = "typed-datastore-target"
        elif rel in BACKEND_CORE_FILE_MOVES:
            action = "move-source-1to1"
            target = BACKEND_CORE_FILE_MOVES[rel]
            batch = BACKEND_CORE_BATCH
            evidence = "stale-backend-core-source"
        elif rel in BACKEND_CORE_FILE_DELETES:
            action = "delete"
            target = "ABSENT"
            batch = BACKEND_CORE_BATCH
            evidence = "stale-backend-core-deleted-source"
        elif rel in BACKEND_CORE_MODIFY_TARGETS:
            action = "modify-in-place"
            batch = BACKEND_CORE_BATCH
            evidence = "approved-backend-core-boundary"
        elif rel in R6_FILE_MOVES:
            action = "move-source-1to1"
            target = R6_FILE_MOVES[rel]
            batch = "R6"
            evidence = "stale-r6-source"
        elif rel in R6_FILE_DELETES:
            action = "delete"
            target = "ABSENT"
            batch = "R6"
            evidence = "stale-r6-deleted-source"
        elif rel in D7_FILE_MOVES:
            action = "move-source-1to1"
            target = D7_FILE_MOVES[rel]
            batch = ADD_TARGETS[target]
            evidence = "stale-d7-source"
        elif rel in D7_FILE_DELETES:
            action = "delete"
            target = "ABSENT"
            batch = "D7.4"
            evidence = "stale-d7-deleted-source"
        elif rel in HND_MODIFY_TARGETS:
            action = "modify-in-place"
            batch = "P-RUN-HANDOFF-001/批次01"
            evidence = "approved-common-handoff-chain"
        elif rel in ADD_TARGETS:
            action = "move-target-1to1" if rel in d7_move_targets | r6_move_targets | log_v3_move_targets | backend_core_move_targets else "added-approved"
            batch = ADD_TARGETS[rel]
            evidence = "one-to-one-target" if rel in d7_move_targets | r6_move_targets | log_v3_move_targets | backend_core_move_targets else "delivered-target"
        elif rel in DELETE_KOTLIN or rel == DELETE_AIDL:
            action = "delete"
            target = "ABSENT"
            batch = "D3a" if rel.endswith("IntentDispatcher.kt") else ("D1e" if rel.endswith("ui/BuildConfig.kt") else "D3b")
            evidence = "ksu-manager-delete-closure"
        elif rel.startswith(component_roots):
            action = "preserve-path"
            batch = "D2" if any(part in "/" + rel for part in INPUTIZE_COMPONENT_PARTS) else "FROZEN"
            evidence = "component-71-file-preservation"
        elif contains_ksu_token(text):
            action = "modify-in-place"
            batch = "D3"
            evidence = "ksu-symbol-ledger"
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": owner_for(path, text),
            "action": action,
            "target": (
                relative(android_source_path(repo, target), repo)
                if target != "ABSENT" and android_source_path(repo, target).is_file()
                else target
            ),
            "batch": batch,
            "evidence": evidence,
            "source_state": "PRESENT",
        })
    current_paths = {str(row["path"]) for row in rows}
    current_paths |= {architecture_logical_path(path, repo) for path in paths}
    for rel, target in sorted(BXP3_B1_FILE_MOVES.items()):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "move-source-1to1",
            "target": target,
            "batch": BXP3_B1_BATCH,
            "evidence": "retired-builtin-backend-owner",
            "source_state": "ABSENT",
        })
    for rel in sorted(BXP3_B1_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": BXP3_B1_BATCH,
            "evidence": "removed-static-backend-owner",
            "source_state": "ABSENT",
        })
    for rel in sorted(R1_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": "R1",
            "evidence": "removed-diagnose-legacy-jna-smoke",
            "source_state": "ABSENT",
        })
    for rel, target in sorted(RUN_CORE_FILE_MOVES.items()):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "move-source-1to1",
            "target": target,
            "batch": RUN_CORE_BATCH,
            "evidence": "retired-run-core-source",
            "source_state": "ABSENT",
        })
    for rel in sorted(RUN_CORE_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": RUN_CORE_BATCH,
            "evidence": "removed-run-core-owner",
            "source_state": "ABSENT",
        })
    for rel in sorted(HOST_GENERIC_DELETE_PATHS):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": HOST_GENERIC_DELETE_BATCH,
            "evidence": "host-generic-removal",
            "source_state": "ABSENT",
        })
    for rel in sorted(RUNHOST_CURRENT_DELETE_PATHS):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": RUNHOST_CURRENT_BATCH,
            "evidence": "retired-v1-runhost-path",
            "source_state": "ABSENT",
        })
    for rel, target in sorted(RUNHOST_OWNER_FILE_MOVES.items()):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "move-source-1to1",
            "target": target,
            "batch": RUNHOST_OWNER_BATCH,
            "evidence": "retired-runhost-owner-source",
            "source_state": "ABSENT",
        })
    for rel in sorted(RUNHOST_OWNER_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": RUNHOST_OWNER_BATCH,
            "evidence": "removed-caller-zero-runhost-source",
            "source_state": "ABSENT",
        })
    for rel in sorted(H6_LOGGING_RPC_DELETE_TARGETS):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": H6_LOGGING_RPC_BATCH,
            "evidence": "removed-sequence-cursor-log-transport",
            "source_state": "ABSENT",
        })
    for rel, target in sorted(SETTINGS_FILE_MOVES.items()):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "move-source-1to1",
            "target": target,
            "batch": SETTINGS_BATCH,
            "evidence": "retired-settings-source",
            "source_state": "ABSENT",
        })
    for rel in sorted(SETTINGS_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": SETTINGS_BATCH,
            "evidence": "retired-settings-authority",
            "source_state": "ABSENT",
        })
    for rel in sorted(DELETE_KOTLIN | {DELETE_AIDL}):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": "D3a" if rel.endswith("IntentDispatcher.kt") else (
                "D1e" if rel.endswith("ui/BuildConfig.kt") else "D3b"
            ),
            "evidence": "deleted-manager-closure",
            "source_state": "ABSENT",
        })
    for rel, target in sorted(D7_FILE_MOVES.items()):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "move-source-1to1",
            "target": target,
            "batch": ADD_TARGETS[target],
            "evidence": "retired-d7-source",
            "source_state": "ABSENT",
        })
    for rel, target in sorted(R6_FILE_MOVES.items()):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "move-source-1to1",
            "target": target,
            "batch": "R6",
            "evidence": "retired-r6-source",
            "source_state": "ABSENT",
        })
    for rel, target in sorted(LOG_V3_FILE_MOVES.items()):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "move-source-1to1",
            "target": target,
            "batch": "P-LOG-X-001/批次02",
            "evidence": "retired-log-v3-source",
            "source_state": "ABSENT",
        })
    for rel, target in sorted(BACKEND_CORE_FILE_MOVES.items()):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "move-source-1to1",
            "target": target,
            "batch": BACKEND_CORE_BATCH,
            "evidence": "retired-backend-core-source",
            "source_state": "ABSENT",
        })
    for rel in sorted(BACKEND_CORE_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": BACKEND_CORE_BATCH,
            "evidence": "retired-backend-core-contract",
            "source_state": "ABSENT",
        })
    for rel in sorted(R6_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": "R6",
            "evidence": "retired-r6-diagnostic-fixture",
            "source_state": "ABSENT",
        })
    for rel in sorted(D7_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": "D7.4",
            "evidence": "retired-dead-compatibility-layer",
            "source_state": "ABSENT",
        })
    for rel in sorted(R3_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": "R3",
            "evidence": "retired-r3-execution-spine",
            "source_state": "ABSENT",
        })
    for rel in sorted(R4_FILE_DELETES):
        if rel in current_paths:
            continue
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": "ABSENT",
            "action": "delete",
            "target": "ABSENT",
            "batch": "R4",
            "evidence": "retired-r4-caller-zero-residue",
            "source_state": "ABSENT",
        })
    return sorted(rows, key=lambda row: str(row["path"]))


def textual_hits(path: Path) -> list[tuple[int, str, str]]:
    text = path.read_text(encoding="utf-8", errors="replace")
    hits: list[tuple[int, str, str]] = []
    for line_number, line in enumerate(text.splitlines(), start=1):
        if KSU_SYMBOL_PATTERN.search(line) is not None:
            hits.append((line_number, "ksu-symbol", line.strip()))
        for token in KSU_TOKENS:
            matched = KSU_IDENTIFIER_PATTERN.search(line) if token == "KSU" else None
            if matched is not None or (token != "KSU" and token in line):
                hits.append((line_number, token, line.strip()))
    return hits


def ksu_remove_rows(repo: Path) -> list[dict[str, object]]:
    rows: list[dict[str, object]] = []
    for rel in sorted(DELETE_KOTLIN | {DELETE_AIDL}):
        path = repo / rel
        exists = path.is_file()
        rows.append({
            "path": rel,
            "symbol_resource": "file",
            "current_owner": (
                owner_for(path, path.read_text(encoding="utf-8", errors="replace"))
                if exists else "ABSENT"
            ),
            "action": "DELETE",
            "target": "ABSENT",
            "batch": "D3a" if rel.endswith("IntentDispatcher.kt") else ("D1e" if rel.endswith("ui/BuildConfig.kt") else "D3b"),
            "evidence": "manager-delete-closure" if exists else "deleted-manager-closure",
            "identity_state": "PRESENT" if exists else "ABSENT",
        })
    keep_paths = KEEP_KOTLIN
    main_roots = (repo / "shared/src/androidMain", repo / "androidApp/src/main")
    for path in sorted(path for root in main_roots for path in root.rglob("*")):
        if not path.is_file():
            continue
        if path.suffix not in {".kt", ".aidl", ".xml"}:
            continue
        rel = relative(path, repo)
        logical_rel = architecture_logical_path(path, repo)
        if logical_rel in DELETE_KOTLIN or logical_rel == DELETE_AIDL or logical_rel in keep_paths:
            continue
        try:
            hits = textual_hits(path)
        except (UnicodeDecodeError, OSError):
            continue
        for line, token, literal in hits:
            action = "HISTORY_REWRITE" if rel.endswith("BackendStatusCard.kt") and token == "KernelSU" else "REMOVE_OR_RENAME"
            rows.append({
                "path": rel,
                "symbol_resource": f"line:{line}:{token}",
                "current_owner": owner_for(path, path.read_text(encoding="utf-8", errors="replace")),
                "action": action,
                "target": rel,
                "batch": "D2" if "/component/" in rel else "D3",
                "evidence": literal,
                "identity_state": "PRESENT",
            })
    manifest = repo / "androidApp/src/main/AndroidManifest.xml"
    manifest_text = manifest.read_text(encoding="utf-8")
    for line_number, line in enumerate(manifest_text.splitlines(), start=1):
        if "Theme.KernelSU" in line or "KernelSU 管理器" in line:
            literal = line.strip()
            rows.append({
                "path": relative(manifest, repo),
                "symbol_resource": f"line:{line_number}:branding",
                "current_owner": "AndroidManifest",
                "action": "RENAME",
                "target": relative(manifest, repo),
                "batch": "D3e",
                "evidence": literal,
                "identity_state": "PRESENT",
            })
    return rows


def ksu_keep_rows(repo: Path) -> list[dict[str, object]]:
    rows: list[dict[str, object]] = []
    for rel in sorted(KEEP_KOTLIN):
        path = android_source_path(repo, rel)
        hits = textual_hits(path)
        if not hits:
            hits = [(1, "execution-contract", "file")]
        for line, token, literal in hits:
            rows.append({
                "path": relative(path, repo),
                "symbol_resource": f"line:{line}:{token}",
                "current_owner": owner_for(path, path.read_text(encoding="utf-8", errors="replace")),
                "action": "KEEP_LITERAL",
                "target": relative(path, repo),
                "batch": ADD_TARGETS.get(rel, "FROZEN-D1-D6"),
                "evidence": literal,
                "identity_state": "PRESENT",
            })
    manifest = repo / "androidApp/src/main/AndroidManifest.xml"
    for package_name in ("me.weishu.kernelsu.pr", "me.weishu.kernelsu"):
        literal = f'<package android:name="{package_name}" />'
        rows.append({
            "path": relative(manifest, repo),
            "symbol_resource": "queries/package:" + package_name,
            "current_owner": "AndroidManifest",
            "action": "KEEP_LITERAL",
            "target": relative(manifest, repo),
            "batch": "FROZEN-D1-D6",
            "evidence": literal,
            "identity_state": "PRESENT",
        })
    for rel in sorted(KEEP_TESTS):
        path = android_source_path(repo, rel)
        rows.append({
            "path": relative(path, repo),
            "symbol_resource": "file",
            "current_owner": "test",
            "action": "KEEP_TEST",
            "target": relative(path, repo),
            "batch": "FROZEN-TEST",
            "evidence": "guard-preflight-handoff-characterization",
            "identity_state": "PRESENT",
        })
    return rows


def surface_rows() -> list[dict[str, object]]:
    rows: list[dict[str, object]] = []

    def add(group: str, surface: str, state: str, mode: str, theme: str, layout: str, action: str) -> None:
        member_id = "_".join((group.lower(), surface, state, mode, theme, layout)).replace("-", "_")
        records = 3 if group in {"M1", "M2"} else 1
        rows.append({
            "member_id": member_id,
            "group": group,
            "surface": surface,
            "state": state,
            "mode": mode,
            "theme": theme,
            "layout": layout,
            "action": action,
            "screenshot": f"{group.lower()}/{member_id}.png" if action == "capture" else "",
            "semantics": f"{group.lower()}/{member_id}.json" if action == "capture" else "",
            "screenshot_sha256": "",
            "semantics_sha256": "",
            "semantics_records": records if action == "capture" else 1,
            "panel_count": 3 if group == "M5c" else 0,
            "mask": "",
            "evidence": "production-composable",
        })

    for surface in ("home", "backend", "run_idle", "settings"):
        for mode in ("material", "miuix"):
            for theme in ("light", "dark"):
                add("M1", surface, "normal", mode, theme, "narrow", "capture")
    for surface in ("about", "color_palette", "finish", "finish_settings"):
        for mode in ("material", "miuix"):
            for theme in ("light", "dark"):
                add("M2", surface, "normal", mode, theme, "narrow", "capture")
    for surface in ("home", "backend", "run_idle", "settings"):
        for mode in ("material", "miuix"):
            for theme in ("light", "dark"):
                add("M3", surface, "normal", mode, theme, "wide", "capture")
    for surface in ("config_43499", "config_43284", "config_debug"):
        for mode in ("material", "miuix"):
            for theme in ("light", "dark"):
                add("M4", surface, "normal", mode, theme, "narrow", "capture")
    for state in ("running", "blocked", "handoff", "done", "long_log"):
        for mode in ("material", "miuix"):
            for theme in ("light", "dark"):
                add("M5a", "run", state, mode, theme, "narrow", "deferred-D5")
    for mode in ("material", "miuix"):
        for theme in ("light", "dark"):
            add("M5b", "confirm_dialog", "normal", mode, theme, "narrow", "capture")
            add("M5c", "component_gallery", "disabled_empty_oversize", mode, theme, "narrow", "capture")
    return rows


FILE_ACTION_FIELDS = (
    "path", "symbol_resource", "current_owner", "action", "target", "batch", "evidence", "source_state",
)
COMPONENT_FIELDS = (
    "row_type", "path", "kind", "owner_fqn", "name", "receiver_type", "type_parameter_arity",
    "normalized_parameter_types", "api_key", "old_signature_sha", "action", "target_api_key",
    "target_signature", "parameter_mapping", "default_mapping", "caller_manifest", "batch", "evidence",
    "source_line", "declared_type", "mutability",
)
KSU_FIELDS = (
    "path", "symbol_resource", "current_owner", "action", "target", "batch", "evidence", "identity_state",
)
SURFACE_FIELDS = (
    "member_id", "group", "surface", "state", "mode", "theme", "layout", "action", "screenshot",
    "semantics", "screenshot_sha256", "semantics_sha256", "semantics_records", "panel_count", "mask", "evidence",
)


def write_inventory(repo: Path, output: Path) -> None:
    surface = surface_rows()
    existing_surface = output / "ui-surface-matrix-v1.tsv"
    if existing_surface.is_file():
        existing_hashes = {
            row["member_id"]: (row.get("screenshot_sha256", ""), row.get("semantics_sha256", ""))
            for row in read_tsv(existing_surface)
        }
        for row in surface:
            screenshot_hash, semantics_hash = existing_hashes.get(str(row["member_id"]), ("", ""))
            if re.fullmatch(r"[0-9a-f]{64}", screenshot_hash):
                row["screenshot_sha256"] = screenshot_hash
            if re.fullmatch(r"[0-9a-f]{64}", semantics_hash):
                row["semantics_sha256"] = semantics_hash
    data = {
        "kotlin-file-actions-v1.tsv": tsv_bytes(FILE_ACTION_FIELDS, file_action_rows(repo)),
        "component-api-v1.tsv": tsv_bytes(COMPONENT_FIELDS, component_rows(repo)),
        "ksu-ui-remove-v1.tsv": tsv_bytes(KSU_FIELDS, ksu_remove_rows(repo)),
        "ksu-exec-keep-v1.tsv": tsv_bytes(KSU_FIELDS, ksu_keep_rows(repo)),
        "ui-surface-matrix-v1.tsv": tsv_bytes(SURFACE_FIELDS, surface),
    }
    for name, payload in data.items():
        atomic_write(output / name, payload)


def verify_inventory(repo: Path, fixtures: Path | None = None, section: str = "all") -> dict[str, int]:
    if section != "architecture":
        if fixtures is None:
            raise ValueError("--fixtures is required for section " + section)
        missing = [name for name in TSV_NAMES if not (fixtures / name).is_file()]
        if missing:
            raise ValueError("missing manifests: " + ",".join(missing))
    result: dict[str, int] = {}
    if section in {"all", "architecture"}:
        violations = architecture_violations(repo)
        if violations:
            rule_counts = {
                rule: sum(item.startswith(rule + "|") for item in violations)
                for rule in ARCHITECTURE_RULES
            }
            summary = " ".join(
                rule.upper().replace("-", "_") + "=" + str(rule_counts[rule])
                for rule in ARCHITECTURE_RULES
            )
            raise ValueError("architecture violations " + summary + ":\n" + "\n".join(violations))
        result["ARCH_VIOLATIONS"] = 0
        for rule in ARCHITECTURE_RULES:
            result[rule.upper().replace("-", "_")] = 0
    if section in {"all", "inventory"}:
        rows = read_tsv(fixtures / "kotlin-file-actions-v1.tsv")
        keys = [row["path"] for row in rows]
        if len(keys) != len(set(keys)):
            raise ValueError("duplicate file-action path")
        current = {architecture_logical_path(path, repo) for path in kotlin_source_paths(repo)}
        covered = {row["path"] for row in rows if row["source_state"] == "PRESENT" and row["path"].endswith(".kt")}
        unclassified = current - covered
        if unclassified:
            raise ValueError("unclassified Kotlin: " + ",".join(sorted(unclassified)))
        by_path = {row["path"]: row for row in rows}

        for deleted in RUNHOST_CURRENT_DELETE_PATHS:
            deleted_row = by_path.get(deleted)
            if android_source_path(repo, deleted).exists():
                raise ValueError("stale Batch B deleted source: " + deleted)
            if (
                deleted_row is None
                or deleted_row.get("source_state") != "ABSENT"
                or deleted_row.get("action") != "delete"
                or deleted_row.get("target") != "ABSENT"
                or deleted_row.get("batch") != RUNHOST_CURRENT_BATCH
                or deleted_row.get("evidence") != "retired-v1-runhost-path"
            ):
                raise ValueError("invalid Batch B delete row: " + deleted)
        for modified in RUNHOST_CURRENT_MODIFY_PATHS:
            modified_row = by_path.get(modified)
            if (
                modified_row is None
                or modified_row.get("source_state") != "PRESENT"
                or modified_row.get("action") != "modify-in-place"
                or modified_row.get("batch") != RUNHOST_CURRENT_BATCH
            ):
                raise ValueError("invalid Batch B modified row: " + modified)
        for added in RUNHOST_CURRENT_ADD_PATHS:
            added_row = by_path.get(added)
            if (
                added_row is None
                or added_row.get("source_state") != "PRESENT"
                or added_row.get("action") != "added-approved"
                or added_row.get("batch") != RUNHOST_CURRENT_BATCH
            ):
                raise ValueError("invalid Batch B added row: " + added)
        for deleted in R1_FILE_DELETES:
            deleted_row = by_path.get(deleted)
            if android_source_path(repo, deleted).exists():
                raise ValueError("stale R1 deleted source: " + deleted)
            if (
                deleted_row is None
                or deleted_row.get("source_state") != "ABSENT"
                or deleted_row.get("action") != "delete"
                or deleted_row.get("target") != "ABSENT"
                or deleted_row.get("batch") != "R1"
            ):
                raise ValueError("invalid R1 delete row: " + deleted)
        for source, target in SETTINGS_FILE_MOVES.items():
            source_row = by_path.get(source)
            target_row = by_path.get(target)
            if (repo / source).exists():
                raise ValueError("stale settings move source: " + source)
            if (
                source_row is None
                or source_row.get("source_state") != "ABSENT"
                or source_row.get("action") != "move-source-1to1"
                or source_row.get("target") != target
                or source_row.get("batch") != SETTINGS_BATCH
            ):
                raise ValueError("invalid settings move source row: " + source)
            if target in BXP3_B1_SUPERSEDED_PATHS:
                pass
            elif target in RUN_CORE_FILE_MOVES:
                if (
                    target_row is None
                    or target_row.get("source_state") != "ABSENT"
                    or target_row.get("action") != "move-source-1to1"
                    or target_row.get("target") != RUN_CORE_FILE_MOVES[target]
                    or target_row.get("batch") != RUN_CORE_BATCH
                ):
                    raise ValueError("invalid retired settings move target row: " + target)
            elif (
                target_row is None
                or target_row.get("source_state") != "PRESENT"
                or target_row.get("action") != "move-target-1to1"
                or target_row.get("batch") != SETTINGS_BATCH
            ):
                raise ValueError("invalid settings move target row: " + target)
        for deleted in SETTINGS_FILE_DELETES - BXP3_B1_SUPERSEDED_PATHS:
            deleted_row = by_path.get(deleted)
            if (repo / deleted).exists():
                raise ValueError("stale settings authority: " + deleted)
            if (
                deleted_row is None
                or deleted_row.get("source_state") != "ABSENT"
                or deleted_row.get("action") != "delete"
                or deleted_row.get("target") != "ABSENT"
                or deleted_row.get("batch") != SETTINGS_BATCH
            ):
                raise ValueError("invalid settings delete row: " + deleted)
        for source, target in D7_FILE_MOVES.items():
            source_row = by_path.get(source)
            target_row = by_path.get(target)
            if (repo / source).exists():
                raise ValueError("stale D7 move source: " + source)
            if source_row is None or source_row.get("source_state") != "ABSENT":
                raise ValueError("missing retired D7 source row: " + source)
            if source_row.get("action") != "move-source-1to1" or source_row.get("target") != target:
                raise ValueError("invalid D7 source mapping: " + source)
            if target in BXP3_B1_SUPERSEDED_PATHS:
                pass
            elif target in BACKEND_CORE_FILE_DELETES:
                if (
                    target_row is None
                    or target_row.get("source_state") != "ABSENT"
                    or target_row.get("action") != "delete"
                    or target_row.get("batch") != BACKEND_CORE_BATCH
                ):
                    raise ValueError("invalid retired D7 target: " + target)
            else:
                if target_row is None or target_row.get("source_state") != "PRESENT":
                    raise ValueError("missing D7 move target: " + target)
                if target_row.get("action") != "move-target-1to1":
                    raise ValueError("invalid D7 target action: " + target)
        for deleted in D7_FILE_DELETES - BXP3_B1_SUPERSEDED_PATHS:
            deleted_row = by_path.get(deleted)
            if (repo / deleted).exists():
                raise ValueError("stale D7 deleted source: " + deleted)
            if (
                deleted_row is None
                or deleted_row.get("source_state") != "ABSENT"
                or deleted_row.get("action") != "delete"
                or deleted_row.get("target") != "ABSENT"
            ):
                raise ValueError("invalid D7 delete row: " + deleted)
        for source, target in R6_FILE_MOVES.items():
            source_row = by_path.get(source)
            target_row = by_path.get(target)
            if (repo / source).exists():
                raise ValueError("stale R6 move source: " + source)
            if source_row is None or source_row.get("source_state") != "ABSENT":
                raise ValueError("missing retired R6 source row: " + source)
            if source_row.get("action") != "move-source-1to1" or source_row.get("target") != target:
                raise ValueError("invalid R6 source mapping: " + source)
            if target in BXP3_B1_SUPERSEDED_PATHS:
                pass
            elif target in RUN_CORE_FILE_MOVES:
                if (
                    target_row is None
                    or target_row.get("source_state") != "ABSENT"
                    or target_row.get("action") != "move-source-1to1"
                    or target_row.get("target") != RUN_CORE_FILE_MOVES[target]
                    or target_row.get("batch") != RUN_CORE_BATCH
                ):
                    raise ValueError("invalid retired R6 move target: " + target)
            elif target in RUN_CORE_MODIFY_TARGETS:
                if (
                    target_row is None
                    or target_row.get("source_state") != "PRESENT"
                    or target_row.get("action") != "modify-in-place"
                    or target_row.get("batch") != RUN_CORE_BATCH
                ):
                    raise ValueError("invalid superseded R6 move target: " + target)
            else:
                if target_row is None or target_row.get("source_state") != "PRESENT":
                    raise ValueError("missing R6 move target: " + target)
                if target_row.get("action") != "move-target-1to1" or target_row.get("batch") != "R6":
                    raise ValueError("invalid R6 target action: " + target)
        for source, target in LOG_V3_FILE_MOVES.items():
            source_row = by_path.get(source)
            target_row = by_path.get(target)
            if (repo / source).exists():
                raise ValueError("stale log v3 move source: " + source)
            if source_row is None or source_row.get("source_state") != "ABSENT":
                raise ValueError("missing retired log v3 source row: " + source)
            if source_row.get("action") != "move-source-1to1" or source_row.get("target") != target:
                raise ValueError("invalid log v3 source mapping: " + source)
            if target in BXP3_B1_SUPERSEDED_PATHS:
                pass
            elif target in RUN_CORE_MODIFY_TARGETS:
                if (
                    target_row is None
                    or target_row.get("source_state") != "PRESENT"
                    or target_row.get("action") != "modify-in-place"
                    or target_row.get("batch") != RUN_CORE_BATCH
                ):
                    raise ValueError("invalid superseded log v3 move target: " + target)
            else:
                if target_row is None or target_row.get("source_state") != "PRESENT":
                    raise ValueError("missing log v3 move target: " + target)
                if target_row.get("action") != "move-target-1to1" or target_row.get("batch") != "P-LOG-X-001/批次02":
                    raise ValueError("invalid log v3 target action: " + target)
        for source, target in BACKEND_CORE_FILE_MOVES.items():
            source_row = by_path.get(source)
            target_row = by_path.get(target)
            if (repo / source).exists():
                raise ValueError("stale backend core move source: " + source)
            if source_row is None or source_row.get("source_state") != "ABSENT":
                raise ValueError("missing retired backend core source row: " + source)
            if (
                source_row.get("action") != "move-source-1to1"
                or source_row.get("target") != target
                or source_row.get("batch") != BACKEND_CORE_BATCH
            ):
                raise ValueError("invalid backend core source mapping: " + source)
            if target not in BXP3_B1_SUPERSEDED_PATHS:
                if target_row is None or target_row.get("source_state") != "PRESENT":
                    raise ValueError("missing backend core move target: " + target)
                if (
                    target_row.get("action") != "move-target-1to1"
                    or target_row.get("batch") != BACKEND_CORE_BATCH
                ):
                    raise ValueError("invalid backend core target action: " + target)
        for deleted in BACKEND_CORE_FILE_DELETES - BXP3_B1_SUPERSEDED_PATHS:
            deleted_row = by_path.get(deleted)
            if (repo / deleted).exists():
                raise ValueError("stale backend core deleted source: " + deleted)
            if (
                deleted_row is None
                or deleted_row.get("source_state") != "ABSENT"
                or deleted_row.get("action") != "delete"
                or deleted_row.get("target") != "ABSENT"
                or deleted_row.get("batch") != BACKEND_CORE_BATCH
            ):
                raise ValueError("invalid backend core delete row: " + deleted)
        for deleted in R6_FILE_DELETES - BXP3_B1_SUPERSEDED_PATHS:
            deleted_row = by_path.get(deleted)
            if (repo / deleted).exists():
                raise ValueError("stale R6 deleted source: " + deleted)
            if (
                deleted_row is None
                or deleted_row.get("source_state") != "ABSENT"
                or deleted_row.get("action") != "delete"
                or deleted_row.get("target") != "ABSENT"
                or deleted_row.get("batch") != "R6"
            ):
                raise ValueError("invalid R6 delete row: " + deleted)
        for deleted in R3_FILE_DELETES - BXP3_B1_SUPERSEDED_PATHS:
            deleted_row = by_path.get(deleted)
            if (repo / deleted).exists():
                raise ValueError("stale R3 execution-spine source: " + deleted)
            if (
                deleted_row is None
                or deleted_row.get("source_state") != "ABSENT"
                or deleted_row.get("action") != "delete"
                or deleted_row.get("target") != "ABSENT"
                or deleted_row.get("batch") != "R3"
            ):
                raise ValueError("invalid R3 delete row: " + deleted)
        for deleted in R4_FILE_DELETES - BXP3_B1_SUPERSEDED_PATHS:
            deleted_row = by_path.get(deleted)
            if (repo / deleted).exists():
                raise ValueError("stale R4 residue: " + deleted)
            if (
                deleted_row is None
                or deleted_row.get("source_state") != "ABSENT"
                or deleted_row.get("action") != "delete"
                or deleted_row.get("target") != "ABSENT"
                or deleted_row.get("batch") != "R4"
            ):
                raise ValueError("invalid R4 delete row: " + deleted)
        result["UNCLASSIFIED"] = 0
        result["FILE_ACTION_ROWS"] = len(rows)
    if section in {"all", "component"}:
        rows = read_tsv(fixtures / "component-api-v1.tsv")
        files = [
            row for row in rows
            if row["row_type"] == "file" and row["action"] != "rename-source-1to1"
        ]
        apis = [row for row in rows if row["row_type"] == "api"]
        generated = component_rows(repo)
        generated_files = {
            row["path"] for row in generated
            if row["row_type"] == "file" and row["action"] != "rename-source-1to1"
        }
        actual_files = {row["path"] for row in files}
        if len(files) != len(actual_files) or actual_files != generated_files:
            raise ValueError(
                "component file drift missing=" + str(len(generated_files - actual_files)) +
                " extra=" + str(len(actual_files - generated_files))
            )
        keys = [row["api_key"] for row in apis]
        if len(keys) != len(set(keys)):
            duplicates = sorted({key for key in keys if keys.count(key) > 1})
            raise ValueError("API key collisions: " + ",".join(duplicates[:10]))
        expected = {(row["api_key"], row["old_signature_sha"]) for row in generated if row["row_type"] == "api"}
        actual = {(row["api_key"], row["old_signature_sha"]) for row in apis}
        if actual != expected:
            raise ValueError(f"component API drift missing={len(expected-actual)} extra={len(actual-expected)}")
        if (repo / D7_COMPONENT_TARGET_PATH).is_file():
            source_file = next(
                (row for row in rows if row.get("api_key") == "file|" + D7_COMPONENT_SOURCE_PATH),
                None,
            )
            source_api = next(
                (row for row in rows if row.get("api_key") == D7_COMPONENT_SOURCE_API_KEY),
                None,
            )
            if (
                source_file is None
                or source_file.get("action") != "rename-source-1to1"
                or source_file.get("target_api_key") != "file|" + D7_COMPONENT_TARGET_PATH
            ):
                raise ValueError("D7 component file mapping missing")
            if (
                source_api is None
                or source_api.get("action") != "rename-source-1to1"
                or source_api.get("target_api_key") != D7_COMPONENT_TARGET_API_KEY
            ):
                raise ValueError("D7 component API mapping missing")
        result["COMPONENT_FILES"] = len(files)
        result["COMPONENT_API_ROWS"] = len(apis)
        result["COMPONENT_UNCLASSIFIED"] = 0
        result["API_KEY_COLLISIONS"] = 0
        result["API_MAPPING_INVALID"] = 0
    if section in {"all", "ksu"}:
        remove = read_tsv(fixtures / "ksu-ui-remove-v1.tsv")
        keep = read_tsv(fixtures / "ksu-exec-keep-v1.tsv")
        delete_paths = {row["path"] for row in remove if row["action"] == "DELETE"}
        expected_delete = DELETE_KOTLIN | {DELETE_AIDL}
        if delete_paths != expected_delete:
            raise ValueError(f"delete closure drift missing={expected_delete-delete_paths} extra={delete_paths-expected_delete}")
        residue = [row for row in remove if row["action"] != "DELETE"]
        if residue:
            preview = ",".join(row["path"] + ":" + row["symbol_resource"] for row in residue[:10])
            raise ValueError("KSU UI residue: " + preview)
        keep_files = {row["path"] for row in keep}
        required = {
            relative(android_source_path(repo, rel), repo)
            for rel in KEEP_KOTLIN | KEEP_TESTS
        } | {"androidApp/src/main/AndroidManifest.xml"}
        if not required.issubset(keep_files):
            raise ValueError("KEEP paths missing: " + ",".join(sorted(required - keep_files)))
        result["REMOVE_ROWS"] = len(remove)
        result["KEEP_ROWS"] = len(keep)
        result["REMOVE_RESIDUE"] = 0
        result["KEEP_DRIFT"] = 0
    if section in {"all", "surface"}:
        rows = read_tsv(fixtures / "ui-surface-matrix-v1.tsv")
        active = [row for row in rows if row["action"] == "capture"]
        deferred = [row for row in rows if row["action"] == "deferred-D5"]
        if (len(rows), len(active), len(deferred)) != (88, 68, 20):
            raise ValueError(f"surface counts={len(rows)}/{len(active)}/{len(deferred)}")
        semantics_records = sum(int(row["semantics_records"]) for row in active)
        if semantics_records != 132:
            raise ValueError(f"semantics records={semantics_records}")
        active_hash_states = {
            bool(row.get("screenshot_sha256")) and bool(row.get("semantics_sha256"))
            for row in active
        }
        if len(active_hash_states) != 1:
            raise ValueError("surface hashes are partially populated")
        for row in active:
            for field in ("screenshot_sha256", "semantics_sha256"):
                value = row.get(field, "")
                if value and re.fullmatch(r"[0-9a-f]{64}", value) is None:
                    raise ValueError(f"invalid {field} for {row['member_id']}")
        for row in deferred:
            if row.get("screenshot_sha256") or row.get("semantics_sha256"):
                raise ValueError(f"deferred surface has hashes: {row['member_id']}")
        result["SURFACES"] = len(rows)
        result["D0_CAPTURE"] = len(active)
        result["DEFERRED_D5"] = len(deferred)
        result["SEMANTICS_RECORDS"] = semantics_records
    return result


def sdk_dir(repo: Path) -> Path:
    properties = repo / "local.properties"
    for line in properties.read_text(encoding="utf-8").splitlines():
        if line.startswith("sdk.dir="):
            return Path(line.split("=", 1)[1].replace("\\:", ":").replace("\\\\", "\\"))
    raise ValueError("sdk.dir missing from local.properties")


def run(
    command: Sequence[str],
    *,
    check: bool = True,
    capture: bool = True,
    timeout: float | None = None,
) -> subprocess.CompletedProcess[str]:
    return subprocess.run(command, check=check, text=True, capture_output=capture, timeout=timeout)


def adb_path(repo: Path) -> Path:
    return sdk_dir(repo) / "platform-tools/adb"


def avd_static_identity(repo: Path, avd_name: str, snapshot: str) -> dict[str, object]:
    avd = Path.home() / ".android/avd" / f"{avd_name}.avd"
    config = avd / "config.ini"
    snapshot_dir = avd / "snapshots" / snapshot
    files = sorted(path for path in snapshot_dir.iterdir() if path.is_file())
    manifest = "".join(f"{path.name}\t{path.stat().st_size}\t{sha256_file(path)}\n" for path in files).encode()
    config_values = {}
    for line in config.read_text(encoding="utf-8").splitlines():
        if "=" in line:
            key, value = line.split("=", 1)
            config_values[key] = value
    build_prop = sdk_dir(repo) / config_values["image.sysdir.1"] / "build.prop"
    return {
        "config_sha": sha256_file(config),
        "snapshot_files": len(files),
        "snapshot_bytes": sum(path.stat().st_size for path in files),
        "snapshot_manifest_sha": sha256_bytes(manifest),
        "build_prop_sha": sha256_file(build_prop),
    }


EXPECTED_AVD_IDENTITY = {
    "config_sha": "df8ee6515740419d19827e3875887ed9251a1bb36e0b9470bbf034f8802f5d53",
    "snapshot_files": 5,
    "snapshot_bytes": 3063024640,
    "snapshot_manifest_sha": "9a474d743d26fee0a1d5c9846cb887c5980d1a27f3302131268ecdaf94e26c02",
    "build_prop_sha": "5b6526736e4db77700c5b21ff602858d4b42ac355ca0b5101f6695467a4a168a",
}


def process_field(pid: int, field: str) -> str:
    completed = run(["ps", "-p", str(pid), "-o", f"{field}="], check=False)
    return completed.stdout.strip() if completed.returncode == 0 else ""


def process_matches(state: dict[str, object]) -> bool:
    pid = int(state["pid"])
    command = process_field(pid, "command")
    start = process_field(pid, "lstart")
    expected_start = str(state.get("pid_start", ""))
    expected_exe = str(state.get("exe", ""))
    return bool(command) and expected_exe in command and start == expected_start


def wait_for_boot(adb: Path, serial: str, timeout_seconds: float = 180) -> None:
    run([str(adb), "-s", serial, "wait-for-device"], timeout=timeout_seconds)
    deadline = time.time() + timeout_seconds
    while time.time() < deadline:
        completed = run(
            [str(adb), "-s", serial, "shell", "getprop", "sys.boot_completed"],
            check=False,
            timeout=15,
        )
        if completed.returncode == 0 and completed.stdout.strip() == "1":
            return
        time.sleep(1)
    raise TimeoutError(f"boot timeout for {serial}")


def adb_text(adb: Path, serial: str, *arguments: str, check: bool = True) -> str:
    completed = run([str(adb), "-s", serial, *arguments], check=check, timeout=30)
    return completed.stdout.strip()


def wm_override(output: str, kind: str) -> str | None:
    match = re.search(rf"Override {re.escape(kind)}:\s*([^\s]+)", output)
    return match.group(1) if match else None


def read_avd_runtime(adb: Path, serial: str) -> dict[str, object]:
    size = adb_text(adb, serial, "shell", "wm", "size")
    density = adb_text(adb, serial, "shell", "wm", "density")
    return {
        "adbd_uid": adb_text(adb, serial, "shell", "id", "-u"),
        "locale": adb_text(adb, serial, "shell", "getprop", "persist.sys.locale"),
        "size_raw": size,
        "size_override": wm_override(size, "size"),
        "density_raw": density,
        "density_override": wm_override(density, "density"),
        "font_scale": adb_text(adb, serial, "shell", "settings", "get", "system", "font_scale"),
        "window_animation_scale": adb_text(adb, serial, "shell", "settings", "get", "global", "window_animation_scale"),
        "transition_animation_scale": adb_text(adb, serial, "shell", "settings", "get", "global", "transition_animation_scale"),
        "animator_duration_scale": adb_text(adb, serial, "shell", "settings", "get", "global", "animator_duration_scale"),
        "accelerometer_rotation": adb_text(adb, serial, "shell", "settings", "get", "system", "accelerometer_rotation"),
        "user_rotation": adb_text(adb, serial, "shell", "settings", "get", "system", "user_rotation"),
    }


def put_setting(adb: Path, serial: str, namespace: str, name: str, value: str) -> None:
    adb_text(adb, serial, "shell", "settings", "put", namespace, name, value)


def restore_setting(adb: Path, serial: str, namespace: str, name: str, value: object) -> None:
    text = str(value)
    if text in {"", "null", "None"}:
        adb_text(adb, serial, "shell", "settings", "delete", namespace, name)
    else:
        put_setting(adb, serial, namespace, name, text)


def restart_framework(adb: Path, serial: str) -> None:
    adb_text(adb, serial, "shell", "stop")
    adb_text(adb, serial, "shell", "start")
    wait_for_boot(adb, serial)


def assert_runtime_fields(actual: dict[str, object], expected: dict[str, object], stage: str) -> None:
    for field, expected_value in expected.items():
        if str(actual.get(field)) != str(expected_value):
            raise RuntimeError(
                f"{stage} field mismatch: {field} expected={expected_value!r} actual={actual.get(field)!r}",
            )


def update_transaction_state(path: Path, state: dict[str, object], stage: str) -> None:
    state["stage"] = stage
    atomic_write(path, json.dumps(state, indent=2, sort_keys=True).encode() + b"\n")


def apply_capture_environment(adb: Path, serial: str, size: str, density: str) -> dict[str, object]:
    adb_text(adb, serial, "shell", "wm", "size", size)
    adb_text(adb, serial, "shell", "wm", "density", density)
    put_setting(adb, serial, "system", "font_scale", "1.0")
    put_setting(adb, serial, "global", "window_animation_scale", "0")
    put_setting(adb, serial, "global", "transition_animation_scale", "0")
    put_setting(adb, serial, "global", "animator_duration_scale", "0")
    put_setting(adb, serial, "system", "accelerometer_rotation", "0")
    put_setting(adb, serial, "system", "user_rotation", "0")
    actual = read_avd_runtime(adb, serial)
    assert_runtime_fields(
        actual,
        {
            "adbd_uid": "0",
            "locale": "zh-CN",
            "size_override": size,
            "density_override": density,
            "font_scale": "1.0",
            "window_animation_scale": "0.0",
            "transition_animation_scale": "0.0",
            "animator_duration_scale": "0.0",
            "accelerometer_rotation": "0",
            "user_rotation": "0",
        },
        f"active-{size}-{density}",
    )
    return actual


def restore_avd_runtime(adb: Path, serial: str, before: dict[str, object]) -> list[str]:
    errors: list[str] = []

    def attempt(label: str, action: object) -> None:
        try:
            action()  # type: ignore[operator]
        except BaseException as error:  # noqa: BLE001 - cleanup must continue through every field.
            errors.append(f"{label}:{type(error).__name__}:{error}")

    attempt("locale", lambda: adb_text(adb, serial, "shell", "setprop", "persist.sys.locale", str(before["locale"])))
    attempt("framework", lambda: restart_framework(adb, serial))
    size_override = before.get("size_override")
    density_override = before.get("density_override")
    attempt(
        "size",
        lambda: adb_text(adb, serial, "shell", "wm", "size", str(size_override))
        if size_override else adb_text(adb, serial, "shell", "wm", "size", "reset"),
    )
    attempt(
        "density",
        lambda: adb_text(adb, serial, "shell", "wm", "density", str(density_override))
        if density_override else adb_text(adb, serial, "shell", "wm", "density", "reset"),
    )
    for namespace, name in (
        ("system", "font_scale"),
        ("global", "window_animation_scale"),
        ("global", "transition_animation_scale"),
        ("global", "animator_duration_scale"),
        ("system", "accelerometer_rotation"),
        ("system", "user_rotation"),
    ):
        attempt(name, lambda ns=namespace, key=name: restore_setting(adb, serial, ns, key, before[key]))
    if str(before.get("adbd_uid")) != "0":
        attempt("unroot", lambda: run([str(adb), "-s", serial, "unroot"], timeout=30))
        attempt("unroot-wait", lambda: wait_for_boot(adb, serial))
    try:
        restored = read_avd_runtime(adb, serial)
        for field in (
            "adbd_uid", "locale", "size_override", "density_override", "font_scale",
            "window_animation_scale", "transition_animation_scale", "animator_duration_scale",
            "accelerometer_rotation", "user_rotation",
        ):
            if str(restored.get(field)) != str(before.get(field)):
                errors.append(f"verify-{field}:expected={before.get(field)!r}:actual={restored.get(field)!r}")
    except BaseException as error:  # noqa: BLE001 - process teardown still must run.
        errors.append(f"verify-runtime:{type(error).__name__}:{error}")
    return errors


def png_dimensions(payload: bytes) -> tuple[int, int]:
    if len(payload) < 24 or payload[:8] != b"\x89PNG\r\n\x1a\n" or payload[12:16] != b"IHDR":
        raise ValueError("invalid PNG header")
    return int.from_bytes(payload[16:20], "big"), int.from_bytes(payload[20:24], "big")


def validate_capture_files(output: Path, matrix: Path) -> tuple[int, int, int, int]:
    active = [row for row in read_tsv(matrix) if row["action"] == "capture"]
    screenshot_count = 0
    semantics_count = 0
    record_count = 0
    panel_count = 0
    expected_files: set[str] = set()
    for row in active:
        expected_files.update((row["screenshot"], row["semantics"]))
        screenshot_payload = (output / row["screenshot"]).read_bytes()
        expected_size = (1600, 2560) if row["layout"] == "wide" else (1080, 2400)
        if png_dimensions(screenshot_payload) != expected_size:
            raise ValueError(f"screenshot bounds mismatch: {row['member_id']}")
        screenshot_count += 1
        document = json.loads((output / row["semantics"]).read_text(encoding="utf-8"))
        if document.get("member_id") != row["member_id"]:
            raise ValueError(f"semantics member mismatch: {row['member_id']}")
        records = document.get("records")
        if not isinstance(records, list):
            raise ValueError(f"semantics records missing: {row['member_id']}")
        expected_names = ["normal", "rotation", "back"] if row["group"] in {"M1", "M2"} else ["normal"]
        if [record.get("name") for record in records] != expected_names:
            raise ValueError(f"semantics record names mismatch: {row['member_id']}")
        if len(records) != int(row["semantics_records"]):
            raise ValueError(f"semantics record count mismatch: {row['member_id']}")
        for record in records:
            if not str(record.get("tree", "")).strip():
                raise ValueError(f"empty semantics tree: {row['member_id']}")
        if row["group"] == "M5c":
            panels = records[0].get("panels", [])
            if [panel.get("name") for panel in panels] != ["disabled", "empty", "oversize"]:
                raise ValueError(f"M5c panel mismatch: {row['member_id']}")
            if not all(panel.get("present") is True for panel in panels):
                raise ValueError(f"M5c panel assertion failed: {row['member_id']}")
            panel_count += len(panels)
        semantics_count += 1
        record_count += len(records)
    actual_files = {
        path.relative_to(output).as_posix()
        for group in ("m1", "m2", "m3", "m4", "m5b", "m5c")
        for path in (output / group).rglob("*") if path.is_file()
    }
    if actual_files != expected_files:
        raise ValueError(
            f"capture members mismatch missing={len(expected_files-actual_files)} extra={len(actual_files-expected_files)}",
        )
    return screenshot_count, semantics_count, record_count, panel_count


def capture(args: argparse.Namespace) -> None:
    repo = Path(args.repo).resolve()
    matrix = Path(args.matrix).resolve()
    fixtures = matrix.parent
    try:
        actual_identity = avd_static_identity(repo, args.avd, args.snapshot)
    except (FileNotFoundError, KeyError) as error:
        print(
            "D0_CAPTURE=FAIL IDENTITY_MATCH=0 FIELD=snapshot-static "
            f"EXPECTED=present ACTUAL={type(error).__name__}:{error}",
        )
        raise SystemExit(2) from error
    if actual_identity != EXPECTED_AVD_IDENTITY:
        for field, expected in EXPECTED_AVD_IDENTITY.items():
            if actual_identity[field] != expected:
                print(
                    f"D0_CAPTURE=FAIL IDENTITY_MATCH=0 FIELD={field} "
                    f"EXPECTED={expected} ACTUAL={actual_identity[field]}",
                )
                raise SystemExit(2)
    verify_inventory(repo, fixtures, "surface")
    process_list = run(["ps", "-axo", "command="], check=True).stdout.splitlines()
    conflicts = [
        line for line in process_list
        if f"-avd {args.avd}" in line and ("qemu-system-" in line or "/emulator " in line)
    ]
    if conflicts:
        print(f"D0_CAPTURE=FAIL FIELD=avd-exclusive ACTUAL={len(conflicts)}")
        raise SystemExit(2)

    sdk = sdk_dir(repo)
    emulator = (sdk / "emulator/emulator").resolve()
    adb = adb_path(repo).resolve()
    serial = f"emulator-{args.port}"
    output = Path(args.out).resolve()
    output.mkdir(parents=True, exist_ok=True)
    for group in ("m1", "m2", "m3", "m4", "m5b", "m5c"):
        shutil.rmtree(output / group, ignore_errors=True)
    state_path = output / "avd-before.json"
    command = [
        str(emulator), "-avd", args.avd, "-snapshot", args.snapshot,
        "-force-snapshot-load", "-no-snapshot-save", "-no-snapshot-update-time",
        "-read-only", "-no-window", "-no-audio", "-no-boot-anim",
        "-gpu", "swiftshader", "-port", str(args.port),
    ]
    emulator_log_path = output / "emulator.log"
    emulator_log = emulator_log_path.open("wb")
    process = subprocess.Popen(command, stdout=emulator_log, stderr=subprocess.STDOUT)
    state: dict[str, object] = {
        "status": "incomplete",
        "avd": args.avd,
        "snapshot": args.snapshot,
        "serial": serial,
        "ports": [args.port, args.port + 1],
        "pid": process.pid,
        "pid_start": process_field(process.pid, "lstart"),
        "exe": str(emulator),
        "argv": command,
        "stage": "spawned",
        "before": None,
        "hashes": actual_identity,
        "repo": str(repo),
        "adb": str(adb),
        "emulator_log": str(emulator_log_path),
    }
    update_transaction_state(state_path, state, "spawned")
    abort_signal: list[int] = []
    previous_handlers: dict[int, object] = {}

    def request_abort(signum: int, _frame: object) -> None:
        if not abort_signal:
            abort_signal.append(signum)

    for signum in (signal.SIGINT, signal.SIGTERM, signal.SIGHUP):
        previous_handlers[signum] = signal.getsignal(signum)
        signal.signal(signum, request_abort)

    def check_abort() -> None:
        if abort_signal:
            raise RuntimeError(f"capture aborted by signal {abort_signal[0]}")

    failure: BaseException | None = None
    restore_errors: list[str] = []
    capture_counts: tuple[int, int, int, int] | None = None
    try:
        wait_for_boot(adb, serial)
        update_transaction_state(state_path, state, "booted")
        check_abort()
        avd_output = adb_text(adb, serial, "emu", "avd", "name")
        avd_name = avd_output.splitlines()[0] if avd_output else ""
        fingerprint = adb_text(adb, serial, "shell", "getprop", "ro.build.fingerprint")
        expected_fingerprint = "google/sdk_gphone64_arm64/emu64a:13/TE1A.240213.009/12342917:userdebug/dev-keys"
        if avd_name != args.avd:
            raise RuntimeError(f"AVD name mismatch: expected={args.avd} actual={avd_name}")
        if fingerprint != expected_fingerprint:
            raise RuntimeError(f"fingerprint mismatch: expected={expected_fingerprint} actual={fingerprint}")

        before = read_avd_runtime(adb, serial)
        state["before"] = before
        update_transaction_state(state_path, state, "before-recorded")
        root_result = run([str(adb), "-s", serial, "root"], check=False, timeout=30)
        if root_result.returncode != 0:
            raise RuntimeError("adb root failed: " + root_result.stdout + root_result.stderr)
        wait_for_boot(adb, serial)
        assert_runtime_fields(read_avd_runtime(adb, serial), {"adbd_uid": "0"}, "root")
        update_transaction_state(state_path, state, "rooted")
        adb_text(adb, serial, "shell", "setprop", "persist.sys.locale", "zh-CN")
        restart_framework(adb, serial)
        update_transaction_state(state_path, state, "locale-active")

        installed = False
        expected_suite_counts = {"narrow": (52, 116), "wide": (16, 16)}
        for size, density, suite in (("1080x2400", "420", "narrow"), ("1600x2560", "320", "wide")):
            check_abort()
            active_runtime = apply_capture_environment(adb, serial, size, density)
            state[f"active_{suite}"] = active_runtime
            update_transaction_state(state_path, state, f"active-{suite}")
            if not installed:
                for apk in (args.debug_apk, args.test_apk):
                    completed = run(
                        [str(adb), "-s", serial, "install", "-r", str(Path(apk).resolve())],
                        check=False,
                        timeout=180,
                    )
                    if completed.returncode != 0 or "Success" not in completed.stdout:
                        raise RuntimeError("install failed: " + completed.stdout + completed.stderr)
                installed = True
                update_transaction_state(state_path, state, "installed")
            instrument = [
                str(adb), "-s", serial, "shell", "am", "instrument", "-w",
                "-e", "class", args.test_class,
                "-e", "suite", suite,
                "org.lsposed.lsprivilege.test/androidx.test.runner.AndroidJUnitRunner",
            ]
            completed = run(instrument, check=False, timeout=900)
            print(completed.stdout, end="")
            expected_screenshots, expected_records = expected_suite_counts[suite]
            fixture_line = (
                f"D0_CAPTURE_FIXTURE=PASS SUITE={suite} SCREENSHOTS={expected_screenshots} "
                f"SEMANTICS_FILES={expected_screenshots} SEMANTICS_RECORDS={expected_records}"
            )
            if completed.returncode != 0 or "OK (1 test)" not in completed.stdout or fixture_line not in completed.stdout:
                raise RuntimeError(f"instrumentation failed for {suite}: {completed.stdout}{completed.stderr}")
            update_transaction_state(state_path, state, f"captured-{suite}")

        active = [row for row in read_tsv(matrix) if row["action"] == "capture"]
        for row in active:
            for key in ("screenshot", "semantics"):
                remote = "files/d0-capture/" + row[key]
                destination = output / row[key]
                completed = subprocess.run(
                    [str(adb), "-s", serial, "exec-out", "run-as", "org.lsposed.lsprivilege", "cat", remote],
                    check=False,
                    capture_output=True,
                    timeout=60,
                )
                if completed.returncode != 0 or not completed.stdout:
                    raise RuntimeError(f"missing capture {remote}: {completed.stderr.decode(errors='replace')}")
                atomic_write(destination, completed.stdout)
        capture_counts = validate_capture_files(output, matrix)
        if capture_counts != (68, 68, 132, 12):
            raise RuntimeError(f"capture count mismatch: {capture_counts}")
        update_transaction_state(state_path, state, "host-validated")
    except BaseException as error:  # noqa: BLE001 - all paths must enter verified restore.
        failure = error
    finally:
        before_value = state.get("before")
        if isinstance(before_value, dict):
            restore_errors.extend(restore_avd_runtime(adb, serial, before_value))
            update_transaction_state(state_path, state, "runtime-restored")
        run([str(adb), "-s", serial, "emu", "kill"], check=False, timeout=30)
        try:
            process.wait(timeout=20)
        except subprocess.TimeoutExpired:
            if process_matches(state):
                process.terminate()
                try:
                    process.wait(timeout=10)
                except subprocess.TimeoutExpired:
                    process.kill()
                    process.wait(timeout=5)
            else:
                restore_errors.append("process-identity-mismatch")
        emulator_log.flush()
        os.fsync(emulator_log.fileno())
        emulator_log.close()
        if process.poll() is None:
            restore_errors.append("process-still-running")
        devices = ""
        disappearance_deadline = time.time() + 5
        while time.time() < disappearance_deadline:
            devices = run([str(adb), "devices"], check=False, timeout=30).stdout
            if serial not in devices:
                break
            time.sleep(0.2)
        if serial in devices:
            restore_errors.append("serial-still-present")
        try:
            restored_identity = avd_static_identity(repo, args.avd, args.snapshot)
        except (FileNotFoundError, KeyError) as error:
            restored_identity = None
            restore_errors.append(f"static-identity-missing:{type(error).__name__}")
        if restored_identity is not None and restored_identity != EXPECTED_AVD_IDENTITY:
            restore_errors.append("static-identity-drift")
        for signum, previous in previous_handlers.items():
            signal.signal(signum, previous)

    if failure is not None or restore_errors:
        state["status"] = "failed"
        state["failure"] = f"{type(failure).__name__}:{failure}" if failure else ""
        state["restore_errors"] = restore_errors
        update_transaction_state(state_path, state, "failed")
        if restore_errors:
            for error in restore_errors:
                print(f"D0_AVD_RESTORE=FAIL FIELD={error}")
        print(
            "D0_CAPTURE=FAIL IDENTITY_MATCH=1 RESTORE_MATCH="
            + ("0" if restore_errors else "1")
            + f" FIELD=runtime ACTUAL={type(failure).__name__ if failure else 'restore'}",
        )
        raise SystemExit(2)

    state["status"] = "complete"
    state["restore_errors"] = []
    update_transaction_state(state_path, state, "complete")
    assert capture_counts == (68, 68, 132, 12)
    print(
        "D0_CAPTURE=PASS SCREENSHOTS=68 SEMANTICS_FILES=68 SEMANTICS_RECORDS=132 "
        "DEFERRED_D5=20 SKIPPED=0 IDENTITY_MATCH=1 RESTORE_MATCH=1",
    )


def recover(args: argparse.Namespace) -> None:
    state_path = Path(args.state).resolve()
    state = json.loads(state_path.read_text(encoding="utf-8"))
    repo = Path(str(state["repo"])).resolve()
    adb = Path(str(state["adb"])).resolve()
    serial = str(state["serial"])
    pid = int(state["pid"])
    errors: list[str] = []
    command = process_field(pid, "command")
    if command and not process_matches(state):
        print("D0_AVD_RECOVERY=FAIL FIELD=process-identity")
        raise SystemExit(2)
    devices = run([str(adb), "devices"], check=False, timeout=30).stdout
    if serial in devices:
        try:
            avd_output = adb_text(adb, serial, "emu", "avd", "name")
            if avd_output.splitlines()[0] != state["avd"]:
                raise RuntimeError("AVD name mismatch")
            before = state.get("before")
            if isinstance(before, dict):
                errors.extend(restore_avd_runtime(adb, serial, before))
            run([str(adb), "-s", serial, "emu", "kill"], check=False, timeout=30)
        except BaseException as error:  # noqa: BLE001 - owned PID teardown still proceeds.
            errors.append(f"adb-recovery:{type(error).__name__}:{error}")
    deadline = time.time() + 10
    while command and process_field(pid, "command") and time.time() < deadline:
        time.sleep(0.2)
    if process_field(pid, "command"):
        if not process_matches(state):
            errors.append("process-identity-changed")
        else:
            os.kill(pid, signal.SIGTERM)
            deadline = time.time() + 10
            while process_field(pid, "command") and time.time() < deadline:
                time.sleep(0.2)
            if process_field(pid, "command"):
                os.kill(pid, signal.SIGKILL)
    if process_field(pid, "command"):
        errors.append("process-still-running")
    devices = run([str(adb), "devices"], check=False, timeout=30).stdout
    if serial in devices:
        errors.append("serial-still-present")
    try:
        identity = avd_static_identity(repo, str(state["avd"]), str(state["snapshot"]))
    except (FileNotFoundError, KeyError) as error:
        identity = None
        errors.append(f"static-identity-missing:{type(error).__name__}")
    if identity is not None and identity != EXPECTED_AVD_IDENTITY:
        errors.append("static-identity-drift")
    if errors:
        state["status"] = "recovery-failed"
        state["restore_errors"] = errors
        update_transaction_state(state_path, state, "recovery-failed")
        print("D0_AVD_RECOVERY=FAIL " + " ".join(errors))
        raise SystemExit(2)
    state["status"] = "recovered"
    state["restore_errors"] = []
    update_transaction_state(state_path, state, "recovered")
    print("D0_AVD_RECOVERY=PASS RESTORE_MATCH=1 PROCESS_GONE=1")


def pack_goldens(input_dir: Path, matrix: Path, output: Path) -> str:
    counts = validate_capture_files(input_dir, matrix)
    if counts != (68, 68, 132, 12):
        raise ValueError(f"capture count mismatch before pack: {counts}")
    rows = read_tsv(matrix)
    active = [row for row in rows if row["action"] == "capture"]
    expected = sorted(path for row in active for path in (row["screenshot"], row["semantics"]))
    missing = [name for name in expected if not (input_dir / name).is_file()]
    if missing:
        raise ValueError("missing capture files: " + ",".join(missing[:10]))
    for row in active:
        row["screenshot_sha256"] = sha256_file(input_dir / row["screenshot"])
        row["semantics_sha256"] = sha256_file(input_dir / row["semantics"])
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.NamedTemporaryFile(dir=output.parent, delete=False) as temporary:
        temporary_name = Path(temporary.name)
    try:
        with tarfile.open(temporary_name, "w") as archive:
            for name in expected:
                payload = (input_dir / name).read_bytes()
                info = tarfile.TarInfo(name)
                info.size = len(payload)
                info.mtime = 0
                info.uid = info.gid = 0
                info.uname = info.gname = ""
                info.mode = 0o644
                archive.addfile(info, io.BytesIO(payload))
        os.replace(temporary_name, output)
    finally:
        temporary_name.unlink(missing_ok=True)
    atomic_write(matrix, tsv_bytes(SURFACE_FIELDS, rows))
    return sha256_file(output)


D0_ALLOWED_PATHS = {
    "AGENTS.md",
    "androidApp/build.gradle.kts",
    "docs/analysis/architecture-review-log.md",
    "docs/analysis/kotlin-clean-architecture-d0.md",
    "docs/plan/43499-kotlin-package-refactor-plan.md",
    "docs/plan/kotlin-clean-architecture-ui-plan.md",
    "docs/plan/kotlin-clean-architecture-ui-plan-annex-a.md",
    "docs/plan/kotlin-clean-architecture-ui-plan-annex-b.md",
    "docs/plan/kotlin-clean-architecture-ui-plan-v0-checklist.md",
    "tools/kotlin_architecture_d0.py",
}

D0_ALLOWED_PREFIXES = (
    "androidApp/src/test/kotlin/org/lsposed/lsprivilege/architecture/",
    "androidApp/src/androidTest/kotlin/org/lsposed/lsprivilege/architecture/",
    "androidApp/src/test/resources/architecture/",
)


def is_d0_allowed_path(path: str) -> bool:
    return path in D0_ALLOWED_PATHS or path.startswith(D0_ALLOWED_PREFIXES)


def outside_scope_status(repo: Path) -> list[str]:
    completed = run(
        ["git", "status", "--short", "--untracked-files=all"],
        check=True,
    )
    result: list[str] = []
    for line in completed.stdout.splitlines():
        path = line[3:]
        candidates = [item.strip() for item in path.split(" -> ")]
        if not candidates or not all(is_d0_allowed_path(item.strip('"')) for item in candidates):
            result.append(line)
    return result


def source_baseline_path(repo: Path) -> Path:
    return repo / "build/reports/kotlin-architecture-d0/source-baseline.json"


def record_source_baseline(repo: Path) -> None:
    path = source_baseline_path(repo)
    if path.exists():
        return
    payload = {
        "branch": run(["git", "branch", "--show-current"]).stdout.strip(),
        "head": run(["git", "rev-parse", "HEAD"]).stdout.strip(),
        "outside_scope_status": outside_scope_status(repo),
    }
    atomic_write(path, json.dumps(payload, ensure_ascii=False, indent=2, sort_keys=True).encode() + b"\n")


def command_inventory(args: argparse.Namespace) -> None:
    repo = Path(args.repo).resolve()
    output = Path(args.out).resolve()
    record_source_baseline(repo)
    write_inventory(repo, output)
    result = verify_inventory(repo, output)
    print(
        "D0_INVENTORY=PASS "
        + " ".join(f"{key}={value}" for key, value in result.items())
        + " API_KEY_COLLISIONS=0 UNCLASSIFIED=0",
    )


def command_verify(args: argparse.Namespace) -> None:
    fixtures = (
        Path(args.fixtures).resolve()
        if args.section != "architecture" and args.fixtures is not None
        else None
    )
    result = verify_inventory(Path(args.repo).resolve(), fixtures, args.section)
    print("D0_VERIFY=PASS " + " ".join(f"{key}={value}" for key, value in result.items()))


def command_pack(args: argparse.Namespace) -> None:
    digest = pack_goldens(Path(args.input).resolve(), Path(args.matrix).resolve(), Path(args.output).resolve())
    print(f"D0_PACK=PASS SCREENSHOTS=68 DEFERRED_D5=20 MISSING=0 EXTRA=0 NORMALIZED_MTIME=0 SHA256={digest}")


def command_final(args: argparse.Namespace) -> None:
    repo = Path(args.repo).resolve()
    fixtures = Path(args.fixtures).resolve()
    verify_inventory(repo, fixtures)
    golden = Path(args.goldens).resolve()
    rows = read_tsv(fixtures / "ui-surface-matrix-v1.tsv")
    active = [row for row in rows if row["action"] == "capture"]
    expected = sorted(path for row in active for path in (row["screenshot"], row["semantics"]))
    with tarfile.open(golden, "r") as archive:
        members = [member for member in archive.getmembers() if member.isfile()]
        names = sorted(member.name for member in members)
        member_payloads = {
            member.name: archive.extractfile(member).read()  # type: ignore[union-attr]
            for member in members
        }
    if names != expected:
        raise ValueError(f"golden members mismatch expected={len(expected)} actual={len(names)}")
    for row in active:
        screenshot_hash = row.get("screenshot_sha256", "")
        semantics_hash = row.get("semantics_sha256", "")
        if re.fullmatch(r"[0-9a-f]{64}", screenshot_hash) is None:
            raise ValueError(f"missing screenshot hash: {row['member_id']}")
        if re.fullmatch(r"[0-9a-f]{64}", semantics_hash) is None:
            raise ValueError(f"missing semantics hash: {row['member_id']}")
        if sha256_bytes(member_payloads[row["screenshot"]]) != screenshot_hash:
            raise ValueError(f"golden screenshot hash drift: {row['member_id']}")
        if sha256_bytes(member_payloads[row["semantics"]]) != semantics_hash:
            raise ValueError(f"golden semantics hash drift: {row['member_id']}")
    baseline_path = source_baseline_path(repo)
    if not baseline_path.is_file():
        raise ValueError("D0 source baseline missing; rerun inventory")
    baseline = json.loads(baseline_path.read_text(encoding="utf-8"))
    if outside_scope_status(repo) != baseline["outside_scope_status"]:
        raise ValueError("out-of-scope git status changed since D0 inventory")
    with tempfile.TemporaryDirectory(prefix="lsprivilege-d0-final-") as temporary_directory:
        regenerated = Path(temporary_directory)
        shutil.copy2(fixtures / "ui-surface-matrix-v1.tsv", regenerated / "ui-surface-matrix-v1.tsv")
        write_inventory(repo, regenerated)
        for name in TSV_NAMES:
            if sha256_file(regenerated / name) != sha256_file(fixtures / name):
                raise ValueError(f"manifest drift: {name}")
    print("D0_FINAL=PASS MANIFEST_SHA_MATCH=5 GOLDEN_SHA_MATCH=1 OUT_OF_SCOPE=0")


def parser() -> argparse.ArgumentParser:
    root = argparse.ArgumentParser()
    sub = root.add_subparsers(dest="command", required=True)
    inventory = sub.add_parser("inventory")
    inventory.add_argument("--repo", required=True)
    inventory.add_argument("--out", required=True)
    inventory.set_defaults(handler=command_inventory)
    verify = sub.add_parser("verify")
    verify.add_argument("--repo", required=True)
    verify.add_argument("--fixtures", help="TSV directory; required except for --section architecture")
    verify.add_argument(
        "--section",
        choices=("all", "architecture", "inventory", "component", "ksu", "surface"),
        default="all",
    )
    verify.set_defaults(handler=command_verify)
    capture_parser = sub.add_parser("capture")
    capture_parser.add_argument("--repo", default=".")
    capture_parser.add_argument("--avd", required=True)
    capture_parser.add_argument("--snapshot", required=True)
    capture_parser.add_argument("--port", type=int, required=True)
    capture_parser.add_argument("--debug-apk", required=True)
    capture_parser.add_argument("--test-apk", required=True)
    capture_parser.add_argument("--matrix", required=True)
    capture_parser.add_argument("--class", dest="test_class", required=True)
    capture_parser.add_argument("--out", required=True)
    capture_parser.set_defaults(handler=capture)
    recover_parser = sub.add_parser("recover")
    recover_parser.add_argument("--state", required=True)
    recover_parser.set_defaults(handler=recover)
    pack_parser = sub.add_parser("pack")
    pack_parser.add_argument("--input", required=True)
    pack_parser.add_argument("--matrix", required=True)
    pack_parser.add_argument("--output", required=True)
    pack_parser.set_defaults(handler=command_pack)
    final_parser = sub.add_parser("final")
    final_parser.add_argument("--repo", required=True)
    final_parser.add_argument("--fixtures", required=True)
    final_parser.add_argument("--goldens", required=True)
    final_parser.set_defaults(handler=command_final)
    return root


def main() -> None:
    args = parser().parse_args()
    args.handler(args)


if __name__ == "__main__":
    main()
