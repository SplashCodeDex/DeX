package com.dexstudios.dex.core.designsystem.theme

import androidx.compose.ui.graphics.Color

// ============================================================================
// File-type colours. The multi-hue table is purged; categories step through the
// six seeds in Palette.kt so a scan still has tonal variety without foreign hues.
// Reintroduce real category hues by adding seeds to Palette.kt first.
// ============================================================================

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

val FileCategoryColors: Map<FileCategory, Color> = mapOf(
    FileCategory.Image to PaletteAccent,
    FileCategory.Video to PaletteAccent,
    FileCategory.Audio to PaletteCharcoal,
    FileCategory.Document to PaletteInk,
    FileCategory.Text to PaletteGray,
    FileCategory.Spreadsheet to PaletteCharcoal,
    FileCategory.Presentation to PaletteInk,
    FileCategory.Archive to PaletteGray,
    FileCategory.Package to PaletteAccent,
    FileCategory.Source to PaletteInk,
    FileCategory.Folder to PaletteGray,
    FileCategory.Generic to PaletteGray,
)

val AddFolderColor: Color = PaletteAccent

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
