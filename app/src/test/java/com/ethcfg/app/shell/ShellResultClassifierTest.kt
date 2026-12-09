package com.ethcfg.app.shell

import com.ethcfg.app.domain.FailureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellResultClassifierTest {

    @Test
    fun successHasNoFailure() {
        assertNull(ShellResultClassifier.classify(ShellResult(0, "ok", "")))
    }

    @Test
    fun timeoutIsClassifiedSeparately() {
        val result = ShellResult(-1, "", "", timedOut = true)

        assertEquals(FailureKind.TIMEOUT, ShellResultClassifier.classify(result))
    }

    @Test
    fun permissionDeniedIsRecognisedFromStderr() {
        val result = ShellResult(1, "", "ip: RTNETLINK answers: Operation not permitted")

        assertEquals(FailureKind.PERMISSION_DENIED, ShellResultClassifier.classify(result))
    }

    @Test
    fun missingBinaryIsRecognised() {
        val result = ShellResult(127, "", "/system/bin/sh: cmd: not found")

        assertEquals(FailureKind.COMMAND_ABSENT, ShellResultClassifier.classify(result))
    }

    @Test
    fun usageErrorIsRecognisedAsUnsupportedSyntax() {
        val result = ShellResult(1, "", "usage: ip addr add ...")

        assertEquals(
            FailureKind.COMMAND_UNSUPPORTED_SYNTAX,
            ShellResultClassifier.classify(result),
        )
    }

    @Test
    fun unknownErrorsStayUnknownInsteadOfBeingGuessed() {
        val result = ShellResult(3, "", "something strange happened")

        assertEquals(FailureKind.UNKNOWN, ShellResultClassifier.classify(result))
    }

    @Test
    fun describeKeepsExitCodeAndFirstLine() {
        val description = ShellResultClassifier.describe(ShellResult(2, "out", "line1\nline2"))

        assertTrue(description.startsWith("exit=2"))
        assertTrue(description.contains("line1"))
    }

    @Test
    fun describeMarksTimeouts() {
        assertTrue(ShellResultClassifier.describe(ShellResult(-1, "", "", timedOut = true)).startsWith("timeout"))
    }
}
