package dev.clavent.siteapi

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteRobotsTest {
    @Test fun `wildcard group disallow blocks the path prefix`() {
        val rules = SiteRobots.parse("User-agent: *\nDisallow: /private\n")
        assertFalse(rules.allowed("/private/x"))
        assertTrue(rules.allowed("/fikstur"))
    }

    @Test fun `the longest matching rule wins and allow beats disallow on a tie`() {
        val rules = SiteRobots.parse("User-agent: *\nDisallow: /api\nAllow: /api/public\nDisallow: /api/public/secret\n")
        assertFalse(rules.allowed("/api/x"))
        assertTrue(rules.allowed("/api/public/data"))
        assertFalse(rules.allowed("/api/public/secret/a"))
        val tie = SiteRobots.parse("User-agent: *\nDisallow: /x\nAllow: /x\n")
        assertTrue(tie.allowed("/x"))
    }

    @Test fun `a group for this agent beats the wildcard group`() {
        val rules = SiteRobots.parse("User-agent: *\nDisallow: /\n\nUser-agent: ClaventSiteApi\nAllow: /\n")
        assertTrue(rules.allowed("/fikstur"))
        val other = SiteRobots.parse("User-agent: *\nDisallow: /\n\nUser-agent: GoogleBot\nAllow: /\n")
        assertFalse(other.allowed("/fikstur"))
    }

    @Test fun `comments, blank disallow and wildcards are read`() {
        val rules = SiteRobots.parse("# note\nUser-agent: *\nDisallow:   # nothing\nDisallow: /*.json$\n")
        assertTrue(rules.allowed("/fon.html"))
        assertFalse(rules.allowed("/data/fon.json"))
        // "$" anchors the pattern at the end of path and query, so a query string escapes the rule.
        assertTrue(rules.allowed("/data/fon.json?x=1"))
    }

    @Test fun `an empty file allows everything`() {
        assertTrue(SiteRobots.parse("").allowed("/anything"))
    }
}
