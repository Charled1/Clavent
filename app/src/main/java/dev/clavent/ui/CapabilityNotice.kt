package dev.clavent.ui

import dev.clavent.engine.CapabilityFailure
import dev.clavent.engine.CapabilityResult
import dev.clavent.engine.DshRoute
import dev.clavent.engine.ModelCheckFailure
import dev.clavent.engine.ModelCheckResult
import dev.clavent.engine.ModelFeature
import java.net.HttpURLConnection.HTTP_BAD_METHOD
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import java.net.HttpURLConnection.HTTP_UNSUPPORTED_TYPE

/**
 * The unverified model a capability card warns about: the assigned one, or — for vision with
 * nothing assigned — the first candidate. Never a bystander when another model holds the role.
 */
internal fun profileNotice(
    unknown: List<ProfileModel>,
    assigned: DshRoute?,
    feature: ModelFeature,
): ProfileModel? =
    if (assigned != null) {
        unknown.find { it.route == assigned }
    } else {
        unknown.firstOrNull()?.takeIf { feature == ModelFeature.VISION }
    }

private const val HTTP_UNPROCESSABLE = 422

// A missing endpoint or a rejected request shape: the model does not offer the capability.
private val unsupportedCodes =
    setOf(HTTP_BAD_REQUEST, HTTP_NOT_FOUND, HTTP_BAD_METHOD, HTTP_UNSUPPORTED_TYPE, HTTP_UNPROCESSABLE)

internal fun CapabilityResult.Failed.unsupported(): Boolean =
    kind == CapabilityFailure.UNSUPPORTED || (kind == CapabilityFailure.HTTP && code in unsupportedCodes)

internal fun ModelCheckResult.Failed.unsupported(): Boolean = kind == ModelCheckFailure.HTTP && code in unsupportedCodes
