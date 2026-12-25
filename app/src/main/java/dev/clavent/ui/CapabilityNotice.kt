package dev.clavent.ui

import dev.clavent.engine.CapabilityFailure
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.ModelCheckFailure
import dev.clavent.engine.ModelCheckResult
import java.net.HttpURLConnection.HTTP_BAD_METHOD
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.net.HttpURLConnection.HTTP_UNSUPPORTED_TYPE

private const val HTTP_UNPROCESSABLE = 422

// A missing endpoint or a rejected request shape: the model does not offer the capability.
private val unsupportedCodes =
    setOf(HTTP_BAD_REQUEST, HTTP_NOT_FOUND, HTTP_BAD_METHOD, HTTP_UNSUPPORTED_TYPE, HTTP_UNPROCESSABLE)

internal fun CapabilityResult.Failed.unsupported(): Boolean =
    kind == CapabilityFailure.UNSUPPORTED || (kind == CapabilityFailure.HTTP && code in unsupportedCodes)

internal fun ModelCheckResult.Failed.unsupported(): Boolean = kind == ModelCheckFailure.HTTP && code in unsupportedCodes
