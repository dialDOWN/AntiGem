package ai.antigem.data.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests: the proxy link parser and the environment / shell-profile rules. */
class ProxyConfigTest {

    @Test
    fun parsesSocks5AndHttpLinks() {
        assertEquals(
            ProxyConfig(ProxyKind.SOCKS5, "proxy.example", 1080, "alice", "secret"),
            ProxyLinkParser.parse("socks5://alice:secret@proxy.example:1080")
        )
        assertEquals(
            ProxyConfig(ProxyKind.HTTP, "10.0.0.1", 8080),
            ProxyLinkParser.parse("HTTP://10.0.0.1:8080")
        )
        assertEquals(1080, ProxyLinkParser.parse("socks://proxy.example")?.port)
        assertEquals(80, ProxyLinkParser.parse("http://proxy.example")?.port)
        assertEquals(ProxyKind.SOCKS5, ProxyLinkParser.parse("socks5h://proxy.example:1080")?.kind)
    }

    @Test
    fun decodesCredentialsAndRoundTrips() {
        val parsed = ProxyLinkParser.parse("socks5://a%40b:p%3Aword@proxy.example:1080")
        assertEquals("a@b", parsed?.user)
        assertEquals("p:word", parsed?.password)
        assertEquals("socks5://a%40b:p%3Aword@proxy.example:1080", parsed?.url())
    }

    @Test
    fun rejectsUnsupportedOrBrokenLinks() {
        for (bad in listOf("", "not a link", "ss://abcd", "vmess://eyJ2IjoxfQ", "socks5://", "http://host:0", "http://host:70000")) {
            assertNull("should reject: $bad", ProxyLinkParser.parse(bad))
        }
    }

    @Test
    fun envIsAddedAndRemovedCleanly() {
        val env = mutableMapOf("HOME" to "/home")
        val config = ProxyConfig(ProxyKind.HTTP, "proxy.example", 3128)
        ProxyEnv.apply(config, true, env)
        assertEquals("http://proxy.example:3128", env["HTTP_PROXY"])
        assertEquals("http://proxy.example:3128", env["all_proxy"])
        assertEquals(ProxyEnv.NO_PROXY_VALUE, env["NO_PROXY"])
        assertEquals("/home", env["HOME"])

        ProxyEnv.apply(config, false, env)
        assertFalse(env.containsKey("HTTP_PROXY"))
        assertFalse(env.containsKey("https_proxy"))
        assertFalse(env.containsKey("NO_PROXY"))
        assertEquals("/home", env["HOME"])
    }

    @Test
    fun incompleteConfigNeverSetsProxy() {
        val env = mutableMapOf<String, String>()
        ProxyEnv.apply(ProxyConfig(host = ""), true, env)
        assertTrue(env.isEmpty())
    }

    @Test
    fun profileBlockIsIdempotentAndLeavesOtherLinesAlone() {
        val original = "# my shell\nexport FOO=bar\n"
        val config = ProxyConfig(ProxyKind.SOCKS5, "proxy.example", 1080, "alice", "secret")
        val once = ProxyEnv.updateProfile(original, config, true)
        assertTrue(ProxyEnv.isManaged(once))
        assertTrue(once.contains("export FOO=bar"))
        assertEquals(once, ProxyEnv.updateProfile(once, config, true))

        val off = ProxyEnv.updateProfile(once, config, false)
        assertEquals(original, off)
        assertFalse(ProxyEnv.isManaged(off))
    }

    @Test
    fun credentialsStayOutOfTheEnvironmentAndGoToNetrc() {
        val config = ProxyConfig(ProxyKind.HTTP, "proxy.example", 8080, "alice", "s3cret")
        val env = mutableMapOf<String, String>()
        ProxyEnv.apply(config, true, env)
        assertTrue(env.values.none { it.contains("s3cret") || it.contains("alice") })
        assertEquals("http://proxy.example:8080", env["HTTPS_PROXY"])

        val netrc = ProxyEnv.updateNetrc("", config, true)
        assertTrue(netrc.contains("machine proxy.example"))
        assertTrue(netrc.contains("password s3cret"))
        assertFalse(ProxyEnv.updateNetrc(netrc, config, false).contains("s3cret"))
    }

    @Test
    fun shellMetacharactersInHostCannotReachAProfile() {
        val hostile = ProxyConfig(ProxyKind.HTTP, "h'; echo pwned > \$HOME/pwned; #", 8080)
        assertFalse(hostile.isUsable)
        val env = mutableMapOf<String, String>()
        ProxyEnv.apply(hostile, true, env)
        assertTrue(env.isEmpty())
        val profile = ProxyEnv.updateProfile("# existing\nexport OK=1\n", hostile, true)
        assertFalse(profile.contains("pwned"))
        assertTrue(profile.contains("export OK=1"))
    }

    @Test
    fun socks5hAndLiteralPlusInPasswordSurviveParsing() {
        val parsed = ProxyLinkParser.parse("socks5h://alice:b+c@proxy.example:1080")
        assertEquals("b+c", parsed?.password)
        assertEquals(ProxyKind.SOCKS5, parsed?.kind)
        assertTrue(parsed!!.url().startsWith("socks5h://"))
    }

    @Test
    fun profileBlockReplacesAnOldServerAndSurvivesNoMarker() {
        val old = ProxyEnv.updateProfile("", ProxyConfig(ProxyKind.HTTP, "old", 8080), true)
        val new = ProxyEnv.updateProfile(old, ProxyConfig(ProxyKind.SOCKS5, "new", 1080), true)
        assertTrue(new.contains("socks5://new:1080"))
        assertFalse(new.contains("old:8080"))
        assertEquals(1, new.lines().count { it.trim() == ProxyEnv.BLOCK_BEGIN })

        val withoutEnd = "${ProxyEnv.BLOCK_BEGIN}\nexport HTTP_PROXY=http://old:8080\n"
        val repaired = ProxyEnv.updateProfile(withoutEnd, null, false)
        assertFalse(repaired.contains("HTTP_PROXY"))
    }
}
