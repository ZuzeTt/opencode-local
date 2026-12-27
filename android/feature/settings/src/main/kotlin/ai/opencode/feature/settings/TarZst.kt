package ai.opencode.feature.settings

/**
 * Streaming extractor for `.tar.zst` toolchain packs, backed by the small native library
 * `libtarzst.so` (zstd decoder-only amalgamation + path-safe tar extractor).
 */
object TarZst {
    init {
        System.loadLibrary("tarzst")
    }

    @Suppress("unused")
    private external fun nativeExtract(archivePath: String, destDir: String): String?

    /** Extracts [archivePath] into [destDir]; throws with the native error on failure. */
    fun extract(archivePath: String, destDir: String) {
        val error = nativeExtract(archivePath, destDir)
        if (error != null) throw IllegalStateException("Could not extract tar.zst: $error")
    }
}
