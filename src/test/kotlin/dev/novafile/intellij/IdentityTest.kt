package dev.novafile.intellij

import junit.framework.TestCase
import java.nio.file.Files

/** The identity and recipients files are found as `nvf` finds them. */
class IdentityTest : TestCase() {
    // A named function, not a lambda: JUnit 3 would take a lambda in a test method for a test.
    private fun refused(env: Map<String, String>): SealingException {
        try {
            readIdentity(env)
        } catch (e: SealingException) {
            return e
        }
        throw AssertionError("expected a SealingException")
    }

    fun testAnIdentityInTheEnvironmentIsUsedAsIs() {
        assertEquals("AGE-SECRET-KEY-1ABC", readIdentity(mapOf("NOVA_IDENTITY" to " AGE-SECRET-KEY-1ABC ")))
    }

    fun testARecipientIsRefusedWithoutRepeatingIt() {
        assertFalse(refused(mapOf("NOVA_IDENTITY" to "age1qqqq")).message!!.contains("age1qqqq"))
    }

    fun testAPathNamesTheIdentityFile() {
        val dir = Files.createTempDirectory("nova")
        val file = dir.resolve("id.txt").also { Files.writeString(it, "AGE-SECRET-KEY-PQ-1X\n") }
        assertEquals("AGE-SECRET-KEY-PQ-1X\n", readIdentity(mapOf("NOVA_IDENTITY" to file.toString())))
        refused(mapOf("NOVA_IDENTITY" to dir.resolve("missing").toString()))
    }

    fun testTheConfigurationDirectoryIsTheDefault() {
        val dir = Files.createTempDirectory("config")
        assertNull(readIdentity(mapOf("XDG_CONFIG_HOME" to dir.toString())))
        assertNull(readRecipients(mapOf("XDG_CONFIG_HOME" to dir.toString())))
        Files.createDirectories(dir.resolve("nova"))
        Files.writeString(dir.resolve("nova/identities"), "AGE-SECRET-KEY-1Y\n")
        Files.writeString(dir.resolve("nova/recipients"), "age1z\n")
        assertEquals("AGE-SECRET-KEY-1Y\n", readIdentity(mapOf("XDG_CONFIG_HOME" to dir.toString())))
        assertEquals("age1z\n", readRecipients(mapOf("XDG_CONFIG_HOME" to dir.toString())))
    }
}
