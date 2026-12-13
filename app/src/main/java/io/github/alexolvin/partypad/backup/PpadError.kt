package io.github.alexolvin.partypad.backup

/**
 * Why a `.ppad` operation was rejected (UX3 §2.3). The UI maps each kind to a
 * localized message; the kinds stay string-free here so the archive mechanics
 * stay pure JVM.
 */
enum class PpadErrorKind {
    /** Not a PartyPad archive: bad zip, bad manifest, zip-slip, a missing
     *  referenced file, or a structurally wrong tile list. */
    INVALID_ARCHIVE,

    /** `format_version` is higher than this build understands (§2.3). */
    NEWER_VERSION,

    /** The uncompressed size exceeds [io.github.alexolvin.partypad.config.Tunables.ppadMaxUncompressedBytes]. */
    TOO_LARGE,

    /** The document was denied: an expired SAF grant, or a provider that
     *  refuses to open it (UX11 §4 — the Downloads provider on One UI denies
     *  its own MediaStore hop with a SecurityException). */
    NO_ACCESS,

    /** The document is gone: moved, deleted, or the provider lost the row. */
    NOT_FOUND,

    /** The cache or the app files ran out of space while staging/exporting. */
    NO_SPACE,

    /** Reading the document or writing the app files failed. */
    IO_FAILED,
}

/** A typed `.ppad` failure; [kind] is what the user-facing layer renders. */
class PpadException(
    val kind: PpadErrorKind,
    cause: Throwable? = null,
) : Exception("ppad ${kind.name}", cause)