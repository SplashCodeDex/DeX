package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.ui.graphics.Color

// ============================================================================
// File-type colours — shared by Android and Desktop.
//
// WHY THIS TABLE EXISTS
// Both apps colour file badges and file-explorer icons by file type, and they
// used to disagree: the same `pdf` was red on Android and emerald on Desktop,
// `zip` was orange on Android and amber on Desktop, and the Android picker had
// no image/video/audio categories at all while the Desktop explorer did. A user
// moving between the two apps saw two different colour languages for the same
// thing. This table is the single answer for both.
//
// The Android picker previously had no mapping for images, video or audio (they
// fell through to `primary`). The Desktop values were carried over for those
// three categories, so adopting this table adds categories to the Android picker
// rather than removing any.
//
// Like every other colour in the product, these are tuning candidates for the
// full brand palette. They live here so that pass is a one-file edit.
// ============================================================================

/**
 * The colour categories a file can be tagged with. Callers that need to style by
 * category (rather than by a single extension) should switch on this.
 */
enum class FileCategory {
    Image,
    Video,
    Audio,
    Document,
    Text,
    Spreadsheet,
    Presentation,
    Archive,
    Package,
    Source,
    Folder,
    Generic,
}

/**
 * Canonical colour per [FileCategory].
 *
 * Distinct hues on purpose: a user scanning a grid should be able to tell a
 * spreadsheet from a slide deck without reading the extension.
 */
val FileCategoryColors: Map<FileCategory, Color> = mapOf(
    FileCategory.Image to Color(0xFF60A5FA),
    FileCategory.Video to Color(0xFFF472B6),
    FileCategory.Audio to Color(0xFFA78BFA),
    FileCategory.Document to Color(0xFFE53935),
    FileCategory.Text to Color(0xFF1E88E5),
    FileCategory.Spreadsheet to Color(0xFF43A047),
    FileCategory.Presentation to Color(0xFFF4511E),
    FileCategory.Archive to Color(0xFFFB8C00),
    FileCategory.Package to Color(0xFF00897B),
    FileCategory.Source to Color(0xFF5E35B1),
    FileCategory.Folder to Color(0xFFFBBF24),
    FileCategory.Generic to Color(0xFF9CA3AF),
)

/** Colour for the "add folder" affordance, which is an action rather than a file. */
val AddFolderColor: Color = Color(0xFF10B981)

private val CATEGORY_BY_EXTENSION: Map<String, FileCategory> = buildMap {
    fun put(category: FileCategory, vararg extensions: String) {
        extensions.forEach { put(it, category) }
    }

    put(FileCategory.Image, "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic", "svg", "avif")
    put(FileCategory.Video, "mp4", "mkv", "avi", "mov", "webm", "m4v", "wmv")
    put(FileCategory.Audio, "mp3", "wav", "flac", "m4a", "aac", "ogg", "opus")
    put(FileCategory.Document, "pdf", "epub", "mobi")
    put(FileCategory.Text, "doc", "docx", "txt", "md", "rtf", "pages", "odt")
    put(FileCategory.Spreadsheet, "xls", "xlsx", "csv", "tsv", "ods", "numbers")
    put(FileCategory.Presentation, "ppt", "pptx", "key", "odp")
    put(FileCategory.Archive, "zip", "rar", "7z", "tar", "gz", "bz2", "xz")
    put(FileCategory.Package, "apk", "aab", "ipa", "msi", "dmg", "deb")
    put(
        FileCategory.Source,
        "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "json", "xml", "html", "htm",
        "css", "cpp", "c", "h", "hpp", "cs", "go", "rs", "rb", "php", "swift", "sql", "sh",
    )
}

/**
 * Resolves [extension] to its [FileCategory].
 *
 * @param extension a file extension with or without a leading dot, in any case.
 * @return the matching category, or [FileCategory.Generic] for unknown/empty.
 */
fun fileCategoryOf(extension: String): FileCategory = CATEGORY_BY_EXTENSION[extension.trimStart('.').lowercase()] ?: FileCategory.Generic

/**
 * The colour for a file extension, for both apps.
 *
 * @param extension a file extension with or without a leading dot, in any case.
 * @return the category's colour, or [FileCategory.Generic]'s colour if unknown.
 */
fun fileTypeColor(extension: String): Color = FileCategoryColors.getValue(fileCategoryOf(extension))

/** The colour for an already-resolved [FileCategory]. */
fun fileCategoryColor(category: FileCategory): Color = FileCategoryColors.getValue(category)
