package com.mobileharness.code.ui

/**
 * A failure whose [message] is already **user-visible copy** resolved from a string resource.
 *
 * The signing and cloud flows signal expected conditions (missing passphrase, key removed from the
 * vault, closed keystore) by throwing with a localised `str(...)` message. Everything else that can
 * escape those flows is a platform/JCA failure whose message is internal diagnostics — file paths,
 * algorithm names, English stack fragments — and must never be rendered.
 *
 * [SigningErrorText] therefore only forwards a message for this type; every other unclassified
 * throwable is mapped to a generic sentence. Extending [IllegalStateException] keeps existing
 * `catch (IllegalStateException)` handlers working unchanged, so this changes presentation only.
 */
class UserFacingException(message: String) : IllegalStateException(message)
