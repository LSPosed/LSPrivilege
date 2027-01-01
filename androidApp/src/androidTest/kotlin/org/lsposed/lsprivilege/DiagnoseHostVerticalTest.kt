package org.lsposed.lsprivilege

import android.util.Log
import org.json.JSONObject
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.nio.charset.StandardCharsets
import java.util.stream.Collectors
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
class DiagnoseHostVerticalTest {
    @get:Rule val compose = createAndroidComposeRule<org.lsposed.lsprivilege.ui.MainActivity>()

    @Test
    fun bundledDiagnoseCreatesDocumentAndRunsAgainstCommittedSnapshot() {
        val context = compose.activity
        val runtimeRoot = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val installedRoot = runtimeRoot.resolve("plugins")
        val diagnosePackage = installedRoot.resolve("org.lsposed.lsprivilege.firstparty/diagnose/1-android-arm64-31")
        val providerPackage = installedRoot.resolve("org.lsposed.lsprivilege.firstparty/diagnose-plan-provider/1-android-arm64-31")

        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodesWithTag("main.nav.run").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag("main.nav.run").performClick()
        compose.waitUntil(timeoutMillis = 60_000) {
            compose.onAllNodesWithTag("diagnose.create-plan").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "the sole eligible Attack should activate without a candidate tap",
            compose.onAllNodesWithTag("plugin.attack.candidate").fetchSemanticsNodes().isEmpty(),
        )

        assertTrue("both bundled plugin packages must be installed", Files.exists(diagnosePackage) && Files.exists(providerPackage))

        val activationPath = runtimeRoot.resolve("plugin-activations/default-app-uid.json")
        val activation = JSONObject(String(Files.readAllBytes(activationPath), StandardCharsets.UTF_8))
        assertEquals("default-app-uid", activation.getString("hostDomainId"))
        assertEquals("APP_UID", activation.getString("executionDomain"))
        val attack = activation.getJSONObject("attack")
        fun assertExactIdentity(identity: JSONObject, pluginId: String) {
            assertEquals("org.lsposed.lsprivilege.firstparty", identity.getString("groupId"))
            assertEquals(pluginId, identity.getString("pluginId"))
            assertEquals(1L, identity.getLong("versionCode"))
            val target = identity.getJSONObject("target")
            assertEquals("ANDROID", target.getString("platform"))
            assertEquals("ARM64", target.getString("architecture"))
            assertEquals(31, target.getInt("minimumPlatformVersion"))
        }
        fun assertExactRef(ref: JSONObject, moduleId: String, pointId: String, extensionId: String, pluginId: String) {
            assertEquals(moduleId, ref.getString("moduleId"))
            assertEquals(pointId, ref.getString("extensionPointId"))
            assertEquals(extensionId, ref.getString("extensionId"))
            assertExactIdentity(ref.getJSONObject("identity"), pluginId)
        }
        assertExactRef(attack, "diagnose", "lsprivilege.attack", "org.lsposed.lsprivilege.firstparty.diagnose", "diagnose")
        val operationSelections = activation.getJSONArray("operationSelections")
        assertEquals("one exact Diagnose operation binding", 1, operationSelections.length())
        val operation = operationSelections.getJSONObject(0)
        assertEquals("diagnose.run.v1", operation.getString("contractId"))
        val operationCaller = operation.getJSONObject("caller")
        assertExactRef(operationCaller, "diagnose", "lsprivilege.operationSurface", "diagnose.run.v1", "diagnose")
        assertExactRef(operation.getJSONObject("implementation"), "diagnose", "lsprivilege.operationSurface", "diagnose.run.v1", "diagnose")
        val extensionSelections = activation.getJSONArray("extensionSelections")
        assertEquals("Attack and provider are the exact activation selections", 2, extensionSelections.length())
        assertEquals(setOf("lsprivilege.attack", "diagnose.planProviders"),
            (0 until extensionSelections.length()).map { extensionSelections.getJSONObject(it).getString("extensionPointId") }.toSet())
        fun exactContribution(pointId: String): JSONObject {
            val selection = (0 until extensionSelections.length())
                .map(extensionSelections::getJSONObject)
                .single { it.getString("extensionPointId") == pointId }
            assertExactRef(selection.getJSONObject("caller"), "diagnose", "lsprivilege.operationSurface", "diagnose.run.v1", "diagnose")
            val contributions = selection.getJSONArray("contributions")
            assertEquals("one exact $pointId contribution", 1, contributions.length())
            return contributions.getJSONObject(0)
        }
        assertExactRef(exactContribution("lsprivilege.attack"), "diagnose", "lsprivilege.attack",
            "org.lsposed.lsprivilege.firstparty.diagnose", "diagnose")
        val provider = exactContribution("diagnose.planProviders")
        assertExactRef(provider, "diagnosePlanProvider", "diagnose.planProviders",
            "org.lsposed.lsprivilege.firstparty.diagnose.defaultPlan", "diagnose-plan-provider")
        val enabledInstallations = activation.getJSONArray("domainEnabledInstallations")
        assertEquals("both independent bundled installations are enabled", 2, enabledInstallations.length())
        val enabledById = (0 until enabledInstallations.length()).associate { index ->
            val identity = enabledInstallations.getJSONObject(index)
            identity.getString("pluginId") to identity
        }
        assertEquals(setOf("diagnose", "diagnose-plan-provider"), enabledById.keys)
        enabledById.forEach { (pluginId, identity) -> assertExactIdentity(identity, pluginId) }
        assertEquals("both independent bundled packages must be installed", 2,
            Files.walk(installedRoot).use { paths -> paths.filter { Files.isDirectory(it) && it.fileName.toString().matches(Regex("\\d+-android-arm64-\\d+")) }.count().toInt() })

        val resourceDirectory = runtimeRoot.resolve("plugin-state/plugin-resources")
        val before = canonicalResourceFiles(resourceDirectory)
        compose.onNodeWithTag("diagnose.create-plan").assertIsDisplayed().performClick()
        compose.waitUntil(timeoutMillis = 30_000) { canonicalResourceFiles(resourceDirectory).size == before.size + 1 }
        val created = canonicalResourceFiles(resourceDirectory) - before
        assertEquals("one provider action creates exactly one Document resource file", 1, created.size)
        val resourcePath = created.single()
        val resourceBytes = Files.readAllBytes(resourcePath)
        val resourceDigest = sha256(resourceBytes)
        val resourceName = resourcePath.fileName.toString()
        val resourceMatch = Regex("^(.+)-(\\d+)\\.resource$").matchEntire(resourceName)
        assertTrue("Document resource filename must expose its record ID and revision", resourceMatch != null)
        val resourceId = resourceMatch!!.groupValues[1]
        val revision = resourceMatch.groupValues[2]
        assertEquals("resource record ID must be a canonical UUID", resourceId, UUID.fromString(resourceId).toString())
        assertTrue("resource revision must be a canonical positive integer", revision.toLong() > 0 && revision == revision.toLong().toString())
        val typeId = resourcePath.parent.fileName.toString().chunked(2)
            .map { it.toInt(16).toChar() }.joinToString("")
        val resourcePayload = JSONObject(resourceBytes.decodeToString())
        val uniquePlanName = resourcePayload.getString("displayName")
        val uniquePlanSuffix = uniquePlanName.removePrefix("Default checks ")
        assertEquals("org.lsposed.lsprivilege.firstparty.diagnose.plan", typeId)
        assertTrue("provider Document has a unique, observable name", uniquePlanName.startsWith("Default checks "))
        assertEquals("provider name suffix is a canonical UUID", uniquePlanSuffix, UUID.fromString(uniquePlanSuffix).toString())
        assertEquals("logged SHA-256 matches canonical resource bytes", resourceDigest, sha256(Files.readAllBytes(resourcePath)))
        assertEquals("SHA-256 is 64 lowercase hexadecimal digits", true, Regex("^[0-9a-f]{64}$").matches(resourceDigest))
        Log.i("DiagnoseHostVerticalTest", "RESOURCE path=$resourcePath sha256=$resourceDigest type=$typeId id=$resourceId revision=$revision payload=${resourcePayload}")

        val label = "vertical-${System.nanoTime()}"
        compose.onNodeWithTag("diagnose.label").performTextClearance()
        compose.onNodeWithTag("diagnose.label").performTextInput(label)
        compose.onNodeWithTag("run.start").performClick()
        compose.waitUntil(timeoutMillis = 90_000) {
            compose.onAllNodesWithTag("diagnose.runtime-result").fetchSemanticsNodes().any { node ->
                node.config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                    .any { it.text.startsWith("Completed(") && it.text.contains(label) }
            }
        }
        val reportText = compose.onAllNodesWithTag("diagnose.runtime-result").fetchSemanticsNodes()
            .flatMap { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text] }
            .joinToString(" ") { it.text }
        Log.i("DiagnoseHostVerticalTest", "REPORT label=$label detail=$reportText")
        assertTrue("worker report must include the unique request label", reportText.contains(label))
        assertTrue("worker must decode the committed run Document and include its unique detail", reportText.contains(uniquePlanName))
        val planRevisionMatches = Regex("(?<![A-Za-z0-9_])planRevision=(\\d+)(?!\\d)").findAll(reportText).toList()
        assertEquals("worker report must contain one plan revision", 1, planRevisionMatches.size)
        assertEquals("worker report must carry the committed resource revision", revision.toLong(), planRevisionMatches.single().groupValues[1].toLong())
        assertTrue("report must be a completed result", reportText.contains("Completed"))
        val checkMatches = Regex("DiagnoseCheckResult\\(id=([^,]+), passed=(true|false), detail=([^)]*)\\)")
            .findAll(reportText).toList()
        val checkIds = checkMatches.map { it.groupValues[1] }
        assertEquals("worker report must contain exactly three checks", 3, checkMatches.size)
        assertEquals("worker report check IDs must be unique", 3, checkIds.toSet().size)
        val checks = checkMatches.associate { match ->
                match.groupValues[1] to (match.groupValues[2].toBoolean() to match.groupValues[3])
            }
        assertEquals(setOf("app-uid", "request", "plan"), checks.keys)
        assertEquals("app-uid check must pass", true, checks.getValue("app-uid").first)
        assertEquals("request check must pass", true, checks.getValue("request").first)
        assertEquals("plan check must pass", true, checks.getValue("plan").first)
        assertEquals("plan check detail must be the submitted unique Document value", uniquePlanName, checks.getValue("plan").second)
    }

    private fun canonicalResourceFiles(root: Path): Set<Path> = if (!Files.isDirectory(root)) emptySet() else
        Files.walk(root).use { paths -> paths.filter { Files.isRegularFile(it) && CANONICAL_RESOURCE_NAME.matches(it.fileName.toString()) }.collect(Collectors.toSet()) }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    private companion object {
        val CANONICAL_RESOURCE_NAME = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}-[1-9][0-9]*\\.resource$")
    }
}
