package dev.clavent.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.Instant

class AuditLogTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun oneLinePerEntryAndRotates() {
        val f = File(tmp.root, "logs/audit.log")
        val log = AuditLog(f, maxBytes = 60, now = { Instant.EPOCH })
        log.write("dsh tool=bash ALLOW\nforged line")
        assertEquals(listOf("1970-01-01T00:00:00Z dsh tool=bash ALLOW forged line"), f.readLines())
        log.write("second entry that pushes the file over the limit")
        log.write("third")
        assertTrue(File(f.parentFile, "audit.log.1").exists())
        assertEquals(listOf("1970-01-01T00:00:00Z third"), f.readLines())
    }
}
