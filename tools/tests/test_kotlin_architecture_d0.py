import contextlib
import importlib.util
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch


SOURCE = Path(__file__).resolve().parents[1] / "kotlin_architecture_d0.py"
SPEC = importlib.util.spec_from_file_location("kotlin_architecture_d0", SOURCE)
d0 = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(d0)


class ArchitectureInputTests(unittest.TestCase):
    def setUp(self):
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.repo = Path(temporary.name)
        self.fixtures = self.repo / "missing-fixtures"

    def test_architecture_cli_needs_no_manifests_and_accepts_legacy_fixture_argument(self):
        for fixture_args in ([], ["--fixtures", str(self.fixtures)]):
            with self.subTest(fixture_args=fixture_args):
                args = d0.parser().parse_args([
                    "verify", "--repo", str(self.repo), "--section", "architecture",
                    *fixture_args,
                ])
                output = io.StringIO()
                with patch.object(d0, "architecture_violations", return_value=[]) as scan:
                    with patch.object(d0, "read_tsv", side_effect=AssertionError("unexpected TSV read")):
                        with contextlib.redirect_stdout(output):
                            args.handler(args)
                scan.assert_called_once_with(self.repo.resolve())
                self.assertIn("D0_VERIFY=PASS ARCH_VIOLATIONS=0", output.getvalue())
                for rule in d0.ARCHITECTURE_RULES:
                    self.assertIn(rule.upper().replace("-", "_") + "=0", output.getvalue())

    def test_architecture_still_rejects_real_source_violation_without_manifests(self):
        source = self.repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/core/Probe.kt"
        source.parent.mkdir(parents=True)
        source.write_text(
            "package org.lsposed.lsprivilege.core\nimport android.content.Context\n",
            encoding="utf-8",
        )
        for fixtures in (None, self.fixtures):
            with self.subTest(fixtures=fixtures):
                with self.assertRaisesRegex(ValueError, "architecture violations") as error:
                    d0.verify_inventory(self.repo, fixtures, "architecture")
                self.assertIn(
                    "core-outer-dependency|app/src/main/kotlin/org/lsposed/lsprivilege/core/Probe.kt:2|",
                    str(error.exception),
                )

    def test_manifest_sections_still_require_fixture_argument(self):
        for section in ("all", "inventory", "component", "ksu", "surface"):
            with self.subTest(section=section):
                args = d0.parser().parse_args([
                    "verify", "--repo", str(self.repo), "--section", section,
                ])
                with self.assertRaisesRegex(ValueError, "--fixtures is required"):
                    args.handler(args)

    def test_log_channel_capacity_checks_semantics_not_argument_spelling(self):
        source = self.repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/core/log/KotlinLogConnector.kt"
        source.parent.mkdir(parents=True)
        cases = [
            ("Channel<String>(Channel.UNLIMITED)", False),
            ("Channel<String>(capacity = Channel.UNLIMITED)", False),
            ("Channel<String>(\n    capacity =\n        Channel.UNLIMITED,\n)", False),
            ("Channel<String>(16)", True),
            ("Channel<String>(capacity = 16)", True),
            ("Channel<String>(capacity = Channel.BUFFERED)", True),
        ]
        for expression, bounded in cases:
            with self.subTest(expression=expression):
                source.write_text(
                    "package org.lsposed.lsprivilege.core.log\n"
                    "import kotlinx.coroutines.channels.Channel\n"
                    f"private val input = {expression}\n",
                    encoding="utf-8",
                )
                violations = [
                    violation for violation in d0.architecture_violations(self.repo)
                    if "|bounded-log-channel-" in violation
                ]
                self.assertEqual(1 if bounded else 0, len(violations), violations)

    def test_execution_owner_boundary_rejects_hub_job_or_missing_transport_close(self):
        hub = self.repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/core/log/LogHub.kt"
        coordinator = self.repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/core/run/RunSessionCoordinator.kt"
        adapter = self.repo / "androidApp/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AndroidRunHostDispatchAdapter.kt"
        for path in (hub, coordinator, adapter):
            path.parent.mkdir(parents=True, exist_ok=True)
        hub.write_text("class LogHub { private var activeJob: Job? = null }", encoding="utf-8")
        coordinator.write_text(
            "activeExecution executionReserved closeLease() logHub.append() logHub.finish()",
            encoding="utf-8",
        )
        adapter.write_text(
            "connector.collect(emit)\nfinally { connector.close() }\nLogConnectorEnd.Incomplete",
            encoding="utf-8",
        )
        violations = d0.architecture_violations(self.repo)
        self.assertTrue(any("run-execution-owner|" in item and "log-hub-activeJob" in item for item in violations))

        hub.write_text("class LogHub {}", encoding="utf-8")
        adapter.write_text("connector.collect(emit)\nLogConnectorEnd.Incomplete", encoding="utf-8")
        violations = d0.architecture_violations(self.repo)
        self.assertTrue(any("transport-missing-source-close" in item for item in violations))

    def test_manifest_sections_still_require_all_manifests(self):
        expected = "missing manifests: " + ",".join(d0.TSV_NAMES)
        for section in ("all", "inventory", "component", "ksu", "surface"):
            with self.subTest(section=section):
                with self.assertRaises(ValueError) as error:
                    d0.verify_inventory(self.repo, self.fixtures, section)
                self.assertEqual(expected, str(error.exception))
        with self.assertRaises(ValueError) as error:
            d0.verify_inventory(self.repo, self.fixtures)
        self.assertEqual(expected, str(error.exception))

    def test_existing_manifest_content_validation_is_preserved(self):
        self.fixtures.mkdir()
        for name in d0.TSV_NAMES:
            (self.fixtures / name).write_text("action\n", encoding="utf-8")
        with self.assertRaisesRegex(ValueError, "surface counts=0/0/0"):
            d0.verify_inventory(self.repo, self.fixtures, "surface")

    def test_backend_composition_imports_are_rejected_in_feature_owners(self):
        coordinator = self.repo / (
            "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/composition/plugin/"
            "PluginCatalogCoordinator.kt"
        )
        coordinator.parent.mkdir(parents=True)
        coordinator.write_text(
            "package org.lsposed.lsprivilege.composition.plugin\n\n"
            "import org.lsposed.lsprivilege.composition.backend.BackendCatalogProjection\n"
            "import org.lsposed.lsprivilege.composition.backend.BackendCatalogView\n",
            encoding="utf-8",
        )
        probe = self.repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/Probe.kt"
        probe.parent.mkdir(parents=True)
        probe.write_text(
            "package org.lsposed.lsprivilege.data\n\n"
            "import org.lsposed.lsprivilege.composition.backend.BackendCatalogView\n",
            encoding="utf-8",
        )

        violations = [
            item for item in d0.architecture_violations(self.repo)
            if item.startswith("backend-composition-boundary|")
        ]
        self.assertTrue(any("PluginCatalogCoordinator.kt:2" in item for item in violations), violations)
        self.assertTrue(any("PluginCatalogCoordinator.kt:4" in item for item in violations), violations)
        self.assertTrue(any("data/Probe.kt" in item for item in violations), violations)

    def test_retired_runhost_plugin_loader_is_reflection_forbidden(self):
        loader = self.repo / (
            "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/runhost/plugin/RunHostPluginLoader.kt"
        )
        loader.parent.mkdir(parents=True)
        loader.write_text(
            "package org.lsposed.lsprivilege.data.runhost.plugin\n"
            "import java.lang.reflect.Modifier\n"
            "private fun load(name: String, parent: ClassLoader) = "
            "Class.forName(name, false, parent)\n",
            encoding="utf-8",
        )
        probe = loader.parent / "ReflectionProbe.kt"
        probe.write_text(
            "package org.lsposed.lsprivilege.data.runhost.plugin\n"
            "private fun load(name: String) = Class.forName(name)\n",
            encoding="utf-8",
        )

        violations = [
            item for item in d0.architecture_violations(self.repo)
            if item.startswith("runtime-reflection|")
        ]
        self.assertTrue(any("RunHostPluginLoader.kt" in item for item in violations), violations)
        self.assertTrue(any("ReflectionProbe.kt" in item for item in violations), violations)

    def test_plugin_owner_guard_rejects_host_native_and_plugin_reverse_edges(self):
        app_build = self.repo / "androidApp/build.gradle.kts"
        app_build.parent.mkdir(parents=True)
        app_build.write_text(
            "android { externalNativeBuild { } }\n",
            encoding="utf-8",
        )
        plugin_source = self.repo / "bundled-plugins/probe/src/main/kotlin/Probe.kt"
        plugin_source.parent.mkdir(parents=True)
        plugin_source.write_text(
            "package probe\nimport org.lsposed.lsprivilege.AppContainer\n",
            encoding="utf-8",
        )
        retired = self.repo / (
            "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/composition/backend/BackendRegistry.kt"
        )
        retired.parent.mkdir(parents=True)
        retired.write_text(
            "package org.lsposed.lsprivilege.composition.backend\nobject BackendRegistry\n",
            encoding="utf-8",
        )

        violations = [
            item for item in d0.architecture_violations(self.repo)
            if item.startswith("plugin-owner-boundary|")
        ]
        self.assertTrue(any("host-native-build" in item for item in violations), violations)
        self.assertTrue(any("plugin-to-host-edge" in item for item in violations), violations)
        self.assertTrue(any("retired-host-plugin-owner" in item for item in violations), violations)

    def test_runhost_retirement_file_actions_supersede_legacy_batches(self):
        manifest = self.repo / "androidApp/src/main/AndroidManifest.xml"
        manifest.parent.mkdir(parents=True)
        manifest.write_text("<manifest />\n", encoding="utf-8")
        present = {
            "androidApp/src/main/kotlin/org/lsposed/lsprivilege/runhost/appuid/AppUidRunHostService.kt":
                "package org.lsposed.lsprivilege.runhost.appuid\nclass AppUidRunHostService\n",
            "androidApp/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt":
                "package org.lsposed.lsprivilege.data.runhost.wire\nclass RunHostBinderEndpoint\n",
            "androidApp/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl":
                "package org.lsposed.lsprivilege.run; interface IRunHost {}\n",
            "androidApp/src/test/kotlin/org/lsposed/lsprivilege/composition/backend/BackendCatalogProjectionTest.kt":
                "package org.lsposed.lsprivilege.composition.backend\nclass BackendCatalogProjectionTest\n",
        }
        for relative, content in present.items():
            path = self.repo / relative
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content, encoding="utf-8")

        rows = {row["path"]: row for row in d0.file_action_rows(self.repo)}
        archive_verifier = rows["app/src/main/kotlin/org/lsposed/lsprivilege/data/plugin/AndroidPluginArchiveVerifier.kt"]
        self.assertEqual(("delete", "ABSENT", d0.RUNHOST_CURRENT_BATCH), (
            archive_verifier["action"], archive_verifier["source_state"], archive_verifier["batch"],
        ))
        self.assertEqual(
            ("modify-in-place", d0.RUNHOST_CURRENT_BATCH),
            (
                rows["app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt"]["action"],
                rows["app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/wire/RunHostBinderEndpoint.kt"]["batch"],
            ),
        )
        for relative in (
            "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/AppRunHostClient.kt",
            "app/src/main/kotlin/org/lsposed/lsprivilege/data/runhost/client/ShizukuRunHostClient.kt",
        ):
            with self.subTest(path=relative):
                self.assertEqual("delete", rows[relative]["action"])
                self.assertEqual("ABSENT", rows[relative]["source_state"])
                self.assertEqual(d0.RUNHOST_CURRENT_BATCH, rows[relative]["batch"])
        self.assertEqual(
            ("modify-in-place", d0.RUNHOST_CURRENT_BATCH),
            (
                rows["app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl"]["action"],
                rows["app/src/main/aidl/org/lsposed/lsprivilege/run/IRunHost.aidl"]["batch"],
            ),
        )
        self.assertEqual(
            ("move-target-1to1", d0.BXP3_B1_BATCH),
            (
                rows["app/src/test/kotlin/org/lsposed/lsprivilege/composition/backend/BackendCatalogProjectionTest.kt"]["action"],
                rows["app/src/test/kotlin/org/lsposed/lsprivilege/composition/backend/BackendCatalogProjectionTest.kt"]["batch"],
            ),
        )
        self.assertEqual(
            ("delete", "ABSENT", d0.BXP3_B1_BATCH),
            (
                rows["app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendDefinition.kt"]["action"],
                rows["app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendDefinition.kt"]["source_state"],
                rows["app/src/main/kotlin/org/lsposed/lsprivilege/composition/backend/BackendDefinition.kt"]["batch"],
            ),
        )

    def test_file_actions_collect_shared_android_device_test_via_resolved_path(self):
        logical_path = "app/src/androidTest/kotlin/org/lsposed/lsprivilege/architecture/UiBaselineFixtures.kt"
        physical_path = self.repo / "shared/src/androidDeviceTest/kotlin/org/lsposed/lsprivilege/architecture/UiBaselineFixtures.kt"
        manifest = self.repo / "androidApp/src/main/AndroidManifest.xml"
        physical_path.parent.mkdir(parents=True)
        manifest.parent.mkdir(parents=True)
        manifest.write_text("<manifest />\n", encoding="utf-8")
        physical_path.write_text(
            "package org.lsposed.lsprivilege.architecture\ninternal object UiBaselineFixtures\n",
            encoding="utf-8",
        )

        rows = {row["path"]: row for row in d0.file_action_rows(self.repo)}

        self.assertIn(logical_path, rows)
        self.assertEqual("modify-in-place", rows[logical_path]["action"])

    def test_architecture_logical_path_maps_android_app_non_kotlin_sources(self):
        cases = (
            (
                "androidApp/src/main/AndroidManifest.xml",
                "app/src/main/AndroidManifest.xml",
            ),
            (
                "androidApp/src/main/aidl/org/lsposed/lsprivilege/run/RunHostRequest.aidl",
                "app/src/main/aidl/org/lsposed/lsprivilege/run/RunHostRequest.aidl",
            ),
            (
                "androidApp/src/main/res/values-zh-rCN/strings.xml",
                "app/src/main/res/values-zh-rCN/strings.xml",
            ),
            (
                "shared/src/androidMain/res/values/strings.xml",
                "app/src/main/res/values/strings.xml",
            ),
            (
                "shared/src/androidMain/res/values-zh-rCN/strings.xml",
                "app/src/main/res/values-zh-rCN/strings.xml",
            ),
            (
                "shared/src/jvmSharedMain/composeResources/values/strings.xml",
                "app/src/main/res/values/strings.xml",
            ),
            (
                "shared/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/ui/MainScreen.kt",
                "app/src/main/kotlin/org/lsposed/lsprivilege/ui/MainScreen.kt",
            ),
            (
                "shared/src/jvmTest/kotlin/org/lsposed/lsprivilege/ui/icon/IconsTest.kt",
                "app/src/test/kotlin/org/lsposed/lsprivilege/ui/icon/IconsTest.kt",
            ),
        )
        for physical, logical in cases:
            with self.subTest(physical=physical):
                self.assertEqual(
                    logical,
                    d0.architecture_logical_path(self.repo / physical, self.repo),
                )

    def test_component_inventory_deduplicates_matching_actual_but_keeps_android_api(self):
        shared = self.repo / "shared/src/jvmSharedMain/kotlin/org/lsposed/lsprivilege/ui/component/PlatformThing.kt"
        android = self.repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/ui/component/PlatformThing.android.kt"
        shared.parent.mkdir(parents=True)
        android.parent.mkdir(parents=True)
        shared.write_text(
            "package org.lsposed.lsprivilege.ui.component\nexpect fun PlatformThing(value: String)\n",
            encoding="utf-8",
        )
        android.write_text(
            "package org.lsposed.lsprivilege.ui.component\n"
            "actual fun PlatformThing(value: String) = Unit\n"
            "fun AndroidOnlyOverload(value: Int) = value\n",
            encoding="utf-8",
        )

        rows = d0.component_rows(self.repo)
        files = [row["name"] for row in rows if row["row_type"] == "file"]
        api_names = [row["name"] for row in rows if row["row_type"] == "api"]

        self.assertIn("PlatformThing.kt", files)
        self.assertIn("PlatformThing.android.kt", files)
        self.assertEqual(1, api_names.count("PlatformThing"))
        self.assertIn("AndroidOnlyOverload", api_names)

    def test_superseded_log_completion_rejects_legacy_but_allows_krpc_server(self):
        source = self.repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/data/runhost/RunHostSession.kt"
        source.parent.mkdir(parents=True)
        cases = (
            (
                "private val completion = RunLogSinkCompletion()\ncompletion.awaitCompletion()\n",
                True,
            ),
            (
                "private val server = RunLoggingKrpcServer(transport, service)\n"
                "server.awaitCompletion()\n",
                False,
            ),
            (
                "private val server = KrpcServer(config, transport)\nserver.awaitCompletion()\n",
                False,
            ),
        )
        for body, rejected in cases:
            with self.subTest(body=body):
                source.write_text(body, encoding="utf-8")
                violations = [
                    item for item in d0.architecture_violations(self.repo)
                    if "superseded-run-log-topology|" in item
                    and "|awaitCompletion" in item
                ]
                self.assertEqual(rejected, bool(violations), violations)

    def test_ksu_remove_scan_respects_shared_keep_and_still_finds_non_keep_residue(self):
        manifest = self.repo / "androidApp/src/main/AndroidManifest.xml"
        manifest.parent.mkdir(parents=True)
        manifest.write_text("<manifest />\n", encoding="utf-8")
        keep = self.repo / "shared/src/androidMain/kotlin/org/lsposed/lsprivilege/domain/payload/PayloadDefinition.kt"
        keep.parent.mkdir(parents=True)
        keep.write_text(
            "package org.lsposed.lsprivilege.domain.payload\n"
            "// KernelSU safe-mode late-load\n",
            encoding="utf-8",
        )
        residue = self.repo / "androidApp/src/main/kotlin/org/lsposed/lsprivilege/Probe.kt"
        residue.parent.mkdir(parents=True)
        residue.write_text("package org.lsposed.lsprivilege\n// KernelSU residue\n", encoding="utf-8")

        rows = d0.ksu_remove_rows(self.repo)
        actions = {(row["path"], row["action"]) for row in rows}

        self.assertFalse(any(path == str(keep.relative_to(self.repo)) for path, _ in actions))
        self.assertIn((str(residue.relative_to(self.repo)), "REMOVE_OR_RENAME"), actions)


if __name__ == "__main__":
    unittest.main()
