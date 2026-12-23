package ai.opencode.app.sync

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PcSyncTests {
    @get:Rule val temp = TemporaryFolder()

    private fun value(type: String, secret: String? = null): JsonObject = buildJsonObject {
        put("type", type)
        if (secret != null) put("key", secret)
    }

    private fun credential(
        value: JsonObject,
        active: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("id", "cred-1")
        put("integrationID", "anthropic")
        put("value", value)
        if (active) put("active", true)
    }

    private fun plan(
        type: String = "key",
        value: JsonObject = value("key", "new"),
        active: Boolean = false,
        existing: JsonObject? = null,
        localActive: Set<String> = emptySet(),
    ): CredentialPlan = planCredential(
        integrationID = "anthropic",
        type = type,
        value = value,
        active = active,
        existing = existing,
        localActive = localActive,
    )

    // safeTarget

    @Test
    fun safeTargetResolvesNestedRelativePathUnderRoot() {
        val root = temp.newFolder("config")
        val target = PcSync.safeTarget(root, "agents/reviewer/agent.md")
        assertEquals(File(root, "agents/reviewer/agent.md"), target)
    }

    @Test
    fun safeTargetRejectsEmptyBlankAndDot() {
        val root = temp.newFolder("config")
        assertNull(PcSync.safeTarget(root, ""))
        assertNull(PcSync.safeTarget(root, "   "))
        assertNull(PcSync.safeTarget(root, "."))
        assertNull(PcSync.safeTarget(root, "./"))
        assertNull(PcSync.safeTarget(root, "/"))
        assertNull(PcSync.safeTarget(root, "///"))
    }

    @Test
    fun safeTargetRejectsTraversal() {
        val root = temp.newFolder("config")
        assertNull(PcSync.safeTarget(root, "../evil"))
        assertNull(PcSync.safeTarget(root, "a/../../b"))
        assertNull(PcSync.safeTarget(root, "a/../b"))
        assertNull(PcSync.safeTarget(root, ".."))
        assertNull(PcSync.safeTarget(root, "a/.."))
    }

    @Test
    fun safeTargetHandlesLeadingAndTrailingSlashesSafely() {
        val root = temp.newFolder("config")
        assertEquals(File(root, "a/b.md"), PcSync.safeTarget(root, "/a/b.md"))
        assertEquals(File(root, "a/b.md"), PcSync.safeTarget(root, "a/b.md/"))
        assertEquals(File(root, "a/b.md"), PcSync.safeTarget(root, "///a//b.md//"))
        assertEquals(File(root, "a/b.md"), PcSync.safeTarget(root, "/./a/./b.md/"))
    }

    @Test
    fun safeTargetRejectsSymlinkPointingOutsideRoot() {
        val root = temp.newFolder("config")
        val outside = temp.newFolder("outside")
        File(outside, "secret.txt").writeText("secret")
        val link = File(root, "escape")
        java.nio.file.Files.createSymbolicLink(link.toPath(), outside.toPath())
        assertNull(PcSync.safeTarget(root, "escape/secret.txt"))
    }

    @Test
    fun safeTargetAllowsSymlinkStayingInsideRoot() {
        val root = temp.newFolder("config")
        val inside = File(root, "real").apply { mkdirs() }
        File(inside, "file.md").writeText("ok")
        val link = File(root, "alias")
        java.nio.file.Files.createSymbolicLink(link.toPath(), inside.toPath())
        val target = PcSync.safeTarget(root, "alias/file.md")
        assertNotNull(target)
        assertEquals(File(inside, "file.md").canonicalPath, target!!.canonicalPath)
    }

    // Denied paths and files

    @Test
    fun deniedConfigDirsAndFilesAreRejected() {
        assertTrue(PcSync.isDeniedConfigPath("secrets/token.json"))
        assertTrue(PcSync.isDeniedConfigPath("secrets"))
        assertTrue(PcSync.isDeniedConfigPath("node_modules/pkg/index.js"))
        assertTrue(PcSync.isDeniedConfigPath(".git/config"))
        assertTrue(PcSync.isDeniedConfigPath("foo.png"))
        assertTrue(PcSync.isDeniedConfigPath("assets/foo.so"))
        assertTrue(PcSync.isDeniedConfigPath("opencode.db"))
        assertTrue(PcSync.isDeniedConfigPath("opencode.db-wal"))
        assertTrue(PcSync.isDeniedConfigPath("cli.json"))
        assertTrue(PcSync.isDeniedConfigPath("skills/demo/visuals/logo.txt"))
    }

    @Test
    fun normalConfigPathsAreAllowed() {
        assertFalse(PcSync.isDeniedConfigPath("opencode.json"))
        assertFalse(PcSync.isDeniedConfigPath("AGENTS.md"))
        assertFalse(PcSync.isDeniedConfigPath("agents/reviewer.md"))
        assertFalse(PcSync.isDeniedConfigPath("skills/demo/SKILL.md"))
        assertFalse(PcSync.isDeniedFile("skills/demo/SKILL.md"))
        assertFalse(PcSync.isDeniedFile("notes.txt"))
    }

    @Test
    fun deniedFilesAreRejectedByExtensionAndName() {
        assertTrue(PcSync.isDeniedFile("foo.png"))
        assertTrue(PcSync.isDeniedFile("nested/dir/foo.so"))
        assertTrue(PcSync.isDeniedFile("opencode.db"))
        assertTrue(PcSync.isDeniedFile(".DS_Store"))
        assertTrue(PcSync.isDeniedFile("dir/.ds_store"))
        assertTrue(PcSync.isDeniedFile("archive.tar.zst"))
        assertTrue(PcSync.isDeniedFile("UPPER.PNG"))
        assertFalse(PcSync.isDeniedFile("foo.sql"))
        assertFalse(PcSync.isDeniedFile("README"))
    }

    // Skill directory sanitization

    @Test
    fun safeSkillDirSanitizesUnsafeCharacters() {
        assertEquals("my_skill", PcSync.safeSkillDir("my/skill"))
        assertEquals("a_b_c", PcSync.safeSkillDir("a b:c"))
        assertEquals("My_Skill_.._x", PcSync.safeSkillDir("My Skill/../x"))
        assertEquals("skill_name-1.0", PcSync.safeSkillDir("skill_name-1.0"))
        assertFalse(PcSync.safeSkillDir("../../etc/passwd").contains('/'))
    }

    @Test
    fun safeSkillDirHandlesEmptyAndLongIds() {
        assertEquals("skill", PcSync.safeSkillDir(""))
        assertEquals("___", PcSync.safeSkillDir("///"))
        val long = PcSync.safeSkillDir("a".repeat(200))
        assertEquals(80, long.length)
        assertEquals("a".repeat(80), long)
    }

    // Credential planning

    @Test
    fun externalCredentialIsSkipped() {
        val result = plan(type = "external", value = value("external"))
        assertEquals(CredentialAction.SkipExternal, result.action)
        assertFalse(result.activate)
    }

    @Test
    fun identicalExistingValueIsUnchanged() {
        val v = value("key", "same")
        val result = plan(value = v, existing = credential(v, active = true))
        assertEquals(CredentialAction.Unchanged, result.action)
        assertFalse(result.activate)
    }

    @Test
    fun identicalExistingOAuthValueIsUnchanged() {
        val v = value("oauth")
        val result = plan(type = "oauth", value = v, existing = credential(v))
        assertEquals(CredentialAction.Unchanged, result.action)
    }

    @Test
    fun changedKeyWithExternalActiveAndNoLocalActiveUpdatesAndActivates() {
        val result = plan(
            value = value("key", "new"),
            active = true,
            existing = credential(value("key", "old"), active = false),
            localActive = emptySet(),
        )
        assertEquals(CredentialAction.Update, result.action)
        assertTrue(result.activate)
    }

    @Test
    fun changedKeyThatWasLocalActiveStaysActive() {
        val result = plan(
            value = value("key", "new"),
            active = false,
            existing = credential(value("key", "old"), active = true),
            localActive = setOf("anthropic"),
        )
        assertEquals(CredentialAction.Update, result.action)
        assertTrue(result.activate)
    }

    @Test
    fun changedKeyFromInactivePcAndInactiveLocalIsNotActivated() {
        val result = plan(
            value = value("key", "new"),
            active = false,
            existing = credential(value("key", "old"), active = false),
            localActive = emptySet(),
        )
        assertEquals(CredentialAction.Update, result.action)
        assertFalse(result.activate)
    }

    @Test
    fun changedKeyFromActivePcDoesNotActivateWhenIntegrationAlreadyLocalActive() {
        val result = plan(
            value = value("key", "new"),
            active = true,
            existing = credential(value("key", "old"), active = false),
            localActive = setOf("anthropic"),
        )
        assertEquals(CredentialAction.Update, result.action)
        assertFalse(result.activate)
    }

    @Test
    fun changedOAuthCredentialLeavesExistingUnchanged() {
        val result = plan(
            type = "oauth",
            value = value("oauth", "new"),
            active = true,
            existing = credential(value("oauth", "old"), active = false),
            localActive = emptySet(),
        )
        assertEquals(CredentialAction.Unchanged, result.action)
        assertFalse(result.activate)
    }

    @Test
    fun changedNonKeyNonOAuthCredentialLeavesExistingUnchanged() {
        val result = plan(
            type = "wellknown",
            value = value("wellknown", "new"),
            active = true,
            existing = credential(value("wellknown", "old"), active = true),
            localActive = emptySet(),
        )
        assertEquals(CredentialAction.Unchanged, result.action)
    }

    @Test
    fun newCredentialIsCreatedAndActivatedWhenPcActiveAndNotLocalActive() {
        val result = plan(
            value = value("key", "new"),
            active = true,
            existing = null,
            localActive = emptySet(),
        )
        assertEquals(CredentialAction.Create, result.action)
        assertTrue(result.activate)
    }

    @Test
    fun newCredentialIsNotActivatedWhenPcInactive() {
        val result = plan(
            value = value("key", "new"),
            active = false,
            existing = null,
            localActive = emptySet(),
        )
        assertEquals(CredentialAction.Create, result.action)
        assertFalse(result.activate)
    }

    @Test
    fun newCredentialIsNotActivatedWhenIntegrationAlreadyLocalActive() {
        val result = plan(
            value = value("key", "new"),
            active = true,
            existing = null,
            localActive = setOf("anthropic"),
        )
        assertEquals(CredentialAction.Create, result.action)
        assertFalse(result.activate)
    }

    @Test
    fun newOAuthCredentialIsCreatedLikeAnyOtherType() {
        val result = plan(
            type = "oauth",
            value = value("oauth"),
            active = true,
            existing = null,
            localActive = emptySet(),
        )
        assertEquals(CredentialAction.Create, result.action)
        assertTrue(result.activate)
    }
}
