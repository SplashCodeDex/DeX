package com.dexstudios.dex.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp
import com.dexstudios.dex.core.designsystem.theme.PaletteGray
import com.dexstudios.dex.core.designsystem.theme.PaletteAccent
import com.dexstudios.dex.core.designsystem.theme.PaletteInk

/**
 * Official Material Symbols Rounded icon repository for DeX.
 * Converted directly from Google Material Symbols Rounded font specifications.
 */
object MaterialSymbols {
    val AccountCircle: ImageVector
        get() = _accountCircle ?: ImageVector.Builder(
            name = "account_circle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(5.85f, 17.1f)
                quadToRelative(1.275f, -0.975f, 2.85f, -1.5375f)
                reflectiveQuadTo(12f, 15f)
                quadToRelative(1.725f, 0f, 3.3f, 0.5625f)
                reflectiveQuadTo(18.15f, 17.1f)
                quadToRelative(0.875f, -1.025f, 1.3625f, -2.325f)
                reflectiveQuadTo(20f, 12f)
                quadToRelative(0f, -3.325f, -2.3375f, -5.6625f)
                reflectiveQuadTo(12f, 4f)
                quadToRelative(-3.325f, 0f, -5.6625f, 2.3375f)
                reflectiveQuadTo(4f, 12f)
                quadToRelative(0f, 1.475f, 0.4875f, 2.775f)
                reflectiveQuadToRelative(1.3625f, 2.325f)
                close()
                moveToRelative(6.15f, -4.1f)
                quadToRelative(-1.475f, 0f, -2.4875f, -1.0125f)
                reflectiveQuadTo(8.5f, 9.5f)
                quadToRelative(0f, -1.475f, 1.0125f, -2.4875f)
                reflectiveQuadTo(12f, 6f)
                quadToRelative(1.475f, 0f, 2.4875f, 1.0125f)
                reflectiveQuadTo(15.5f, 9.5f)
                quadToRelative(0f, 1.475f, -1.0125f, 2.4875f)
                reflectiveQuadTo(12f, 13f)
                close()
                moveToRelative(0f, 9f)
                quadToRelative(-2.075f, 0f, -3.9f, -0.7875f)
                reflectiveQuadTo(4.925f, 19.075f)
                quadToRelative(-1.35f, -1.35f, -2.1375f, -3.175f)
                reflectiveQuadTo(2f, 12f)
                quadToRelative(0f, -2.075f, 0.7875f, -3.9f)
                reflectiveQuadTo(4.925f, 4.925f)
                quadToRelative(1.35f, -1.35f, 3.175f, -2.1375f)
                reflectiveQuadTo(12f, 2f)
                quadToRelative(2.075f, 0f, 3.9f, 0.7875f)
                reflectiveQuadTo(19.075f, 4.925f)
                quadToRelative(1.35f, 1.35f, 2.1375f, 3.175f)
                reflectiveQuadTo(22f, 12f)
                quadToRelative(0f, 2.075f, -0.7875f, 3.9f)
                reflectiveQuadTo(19.075f, 19.075f)
                quadToRelative(-1.35f, 1.35f, -3.175f, 2.1375f)
                reflectiveQuadTo(12f, 22f)
                close()
                moveToRelative(0f, -2f)
                quadToRelative(1.325f, 0f, 2.5f, -0.3875f)
                reflectiveQuadToRelative(2.15f, -1.1125f)
                quadToRelative(-0.975f, -0.725f, -2.15f, -1.1125f)
                reflectiveQuadTo(12f, 17f)
                quadToRelative(-1.325f, 0f, -2.5f, 0.3875f)
                reflectiveQuadTo(7.35f, 18.5f)
                quadToRelative(0.975f, 0.725f, 2.15f, 1.1125f)
                reflectiveQuadTo(12f, 20f)
                close()
                moveToRelative(0f, -9f)
                quadToRelative(0.65f, 0f, 1.075f, -0.425f)
                reflectiveQuadToRelative(0.425f, -1.075f)
                quadToRelative(0f, -0.65f, -0.425f, -1.075f)
                reflectiveQuadToRelative(-1.075f, -0.425f)
                quadToRelative(-0.65f, 0f, -1.075f, 0.425f)
                reflectiveQuadToRelative(-0.425f, 1.075f)
                quadToRelative(0f, 0.65f, 0.425f, 1.075f)
                reflectiveQuadToRelative(1.075f, 0.425f)
                close()
                moveToRelative(0f, -1.5f)
                close()
                moveToRelative(0f, 9f)
                close()
            }
        }.build().also { _accountCircle = it }

    val Article: ImageVector
        get() = _article ?: ImageVector.Builder(
            name = "article",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(5f, 21f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(3f, 19f)
                verticalLineToRelative(-14f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(5f, 3f)
                horizontalLineToRelative(14f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(21f, 5f)
                verticalLineToRelative(14f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(19f, 21f)
                horizontalLineTo(5f)
                close()
                moveToRelative(0f, -2f)
                horizontalLineToRelative(14f)
                verticalLineToRelative(-14f)
                horizontalLineTo(5f)
                verticalLineToRelative(14f)
                close()
                moveToRelative(0f, -14f)
                verticalLineToRelative(14f)
                verticalLineToRelative(-14f)
                close()
                moveToRelative(3f, 12f)
                horizontalLineToRelative(5f)
                quadToRelative(0.425f, 0f, 0.7125f, -0.2875f)
                reflectiveQuadTo(14f, 16f)
                quadToRelative(0f, -0.425f, -0.2875f, -0.7125f)
                reflectiveQuadTo(13f, 15f)
                horizontalLineTo(8f)
                quadToRelative(-0.425f, 0f, -0.7125f, 0.2875f)
                reflectiveQuadTo(7f, 16f)
                quadToRelative(0f, 0.425f, 0.2875f, 0.7125f)
                reflectiveQuadTo(8f, 17f)
                close()
                moveToRelative(0f, -4f)
                horizontalLineToRelative(8f)
                quadToRelative(0.425f, 0f, 0.7125f, -0.2875f)
                reflectiveQuadTo(17f, 12f)
                quadToRelative(0f, -0.425f, -0.2875f, -0.7125f)
                reflectiveQuadTo(16f, 11f)
                horizontalLineTo(8f)
                quadToRelative(-0.425f, 0f, -0.7125f, 0.2875f)
                reflectiveQuadTo(7f, 12f)
                quadToRelative(0f, 0.425f, 0.2875f, 0.7125f)
                reflectiveQuadTo(8f, 13f)
                close()
                moveToRelative(0f, -4f)
                horizontalLineToRelative(8f)
                quadToRelative(0.425f, 0f, 0.7125f, -0.2875f)
                reflectiveQuadTo(17f, 8f)
                quadToRelative(0f, -0.425f, -0.2875f, -0.7125f)
                reflectiveQuadTo(16f, 7f)
                horizontalLineTo(8f)
                quadToRelative(-0.425f, 0f, -0.7125f, 0.2875f)
                reflectiveQuadTo(7f, 8f)
                quadToRelative(0f, 0.425f, 0.2875f, 0.7125f)
                reflectiveQuadTo(8f, 9f)
                close()
            }
        }.build().also { _article = it }

    val Check: ImageVector
        get() = _check ?: ImageVector.Builder(
            name = "check",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveToRelative(9.55f, -8.85f)
                lineToRelative(8.475f, -8.475f)
                quadToRelative(0.3f, -0.3f, 0.7f, -0.3f)
                reflectiveQuadToRelative(0.7f, 0.3f)
                quadToRelative(0.3f, 0.3f, 0.3f, 0.7125f)
                reflectiveQuadTo(19.425f, 8.1f)
                lineTo(10.25f, 17.3f)
                quadToRelative(-0.3f, 0.3f, -0.7f, 0.3f)
                reflectiveQuadToRelative(-0.7f, -0.3f)
                lineTo(4.55f, 13f)
                quadToRelative(-0.3f, -0.3f, -0.2875f, -0.7125f)
                reflectiveQuadTo(4.575f, 11.575f)
                quadToRelative(0.3f, -0.3f, 0.7125f, -0.3f)
                reflectiveQuadToRelative(0.7125f, 0.3f)
                lineToRelative(3.55f, 3.575f)
                close()
            }
        }.build().also { _check = it }

    val CheckCircle: ImageVector
        get() = _checkCircle ?: ImageVector.Builder(
            name = "check_circle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveToRelative(10.6f, -10.2f)
                lineToRelative(-2.15f, -2.15f)
                quadToRelative(-0.275f, -0.275f, -0.7f, -0.275f)
                reflectiveQuadToRelative(-0.7f, 0.275f)
                quadToRelative(-0.275f, 0.275f, -0.275f, 0.7f)
                reflectiveQuadToRelative(0.275f, 0.7f)
                lineToRelative(2.85f, 2.85f)
                quadToRelative(0.3f, 0.3f, 0.7f, 0.3f)
                reflectiveQuadToRelative(0.7f, -0.3f)
                lineToRelative(5.65f, -5.65f)
                quadToRelative(0.275f, -0.275f, 0.275f, -0.7f)
                reflectiveQuadToRelative(-0.275f, -0.7f)
                quadToRelative(-0.275f, -0.275f, -0.7f, -0.275f)
                reflectiveQuadToRelative(-0.7f, 0.275f)
                lineTo(10.6f, 13.8f)
                close()
                moveToRelative(1.4f, 8.2f)
                quadToRelative(-2.075f, 0f, -3.9f, -0.7875f)
                reflectiveQuadTo(4.925f, 19.075f)
                quadToRelative(-1.35f, -1.35f, -2.1375f, -3.175f)
                reflectiveQuadTo(2f, 12f)
                quadToRelative(0f, -2.075f, 0.7875f, -3.9f)
                reflectiveQuadTo(4.925f, 4.925f)
                quadToRelative(1.35f, -1.35f, 3.175f, -2.1375f)
                reflectiveQuadTo(12f, 2f)
                quadToRelative(2.075f, 0f, 3.9f, 0.7875f)
                reflectiveQuadTo(19.075f, 4.925f)
                quadToRelative(1.35f, 1.35f, 2.1375f, 3.175f)
                reflectiveQuadTo(22f, 12f)
                quadToRelative(0f, 2.075f, -0.7875f, 3.9f)
                reflectiveQuadTo(19.075f, 19.075f)
                quadToRelative(-1.35f, 1.35f, -3.175f, 2.1375f)
                reflectiveQuadTo(12f, 22f)
                close()
            }
        }.build().also { _checkCircle = it }

    val CheckCircleOutlined: ImageVector
        get() = _checkCircleOutlined ?: ImageVector.Builder(
            name = "check_circle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveToRelative(10.6f, -10.2f)
                lineToRelative(-2.15f, -2.15f)
                quadToRelative(-0.275f, -0.275f, -0.7f, -0.275f)
                reflectiveQuadToRelative(-0.7f, 0.275f)
                quadToRelative(-0.275f, 0.275f, -0.275f, 0.7f)
                reflectiveQuadToRelative(0.275f, 0.7f)
                lineToRelative(2.85f, 2.85f)
                quadToRelative(0.3f, 0.3f, 0.7f, 0.3f)
                reflectiveQuadToRelative(0.7f, -0.3f)
                lineToRelative(5.65f, -5.65f)
                quadToRelative(0.275f, -0.275f, 0.275f, -0.7f)
                reflectiveQuadToRelative(-0.275f, -0.7f)
                quadToRelative(-0.275f, -0.275f, -0.7f, -0.275f)
                reflectiveQuadToRelative(-0.7f, 0.275f)
                lineTo(10.6f, 13.8f)
                close()
                moveToRelative(1.4f, 8.2f)
                quadToRelative(-2.075f, 0f, -3.9f, -0.7875f)
                reflectiveQuadTo(4.925f, 19.075f)
                quadToRelative(-1.35f, -1.35f, -2.1375f, -3.175f)
                reflectiveQuadTo(2f, 12f)
                quadToRelative(0f, -2.075f, 0.7875f, -3.9f)
                reflectiveQuadTo(4.925f, 4.925f)
                quadToRelative(1.35f, -1.35f, 3.175f, -2.1375f)
                reflectiveQuadTo(12f, 2f)
                quadToRelative(2.075f, 0f, 3.9f, 0.7875f)
                reflectiveQuadTo(19.075f, 4.925f)
                quadToRelative(1.35f, 1.35f, 2.1375f, 3.175f)
                reflectiveQuadTo(22f, 12f)
                quadToRelative(0f, 2.075f, -0.7875f, 3.9f)
                reflectiveQuadTo(19.075f, 19.075f)
                quadToRelative(-1.35f, 1.35f, -3.175f, 2.1375f)
                reflectiveQuadTo(12f, 22f)
                close()
                moveToRelative(0f, -2f)
                quadToRelative(3.35f, 0f, 5.675f, -2.325f)
                reflectiveQuadToRelative(2.325f, -5.675f)
                quadToRelative(0f, -3.35f, -2.325f, -5.675f)
                reflectiveQuadToRelative(-5.675f, -2.325f)
                quadToRelative(-3.35f, 0f, -5.675f, 2.325f)
                reflectiveQuadToRelative(-2.325f, 5.675f)
                quadToRelative(0f, 3.35f, 2.325f, 5.675f)
                reflectiveQuadToRelative(5.675f, 2.325f)
                close()
                moveToRelative(0f, -8f)
                close()
            }
        }.build().also { _checkCircleOutlined = it }

    val Close: ImageVector
        get() = _close ?: ImageVector.Builder(
            name = "close",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 13.4f)
                lineTo(7.1f, 18.3f)
                quadToRelative(-0.275f, 0.275f, -0.7f, 0.275f)
                reflectiveQuadToRelative(-0.7f, -0.275f)
                quadToRelative(-0.275f, -0.275f, -0.275f, -0.7f)
                reflectiveQuadToRelative(0.275f, -0.7f)
                lineToRelative(4.9f, -4.9f)
                lineToRelative(-4.9f, -4.9f)
                quadToRelative(-0.275f, -0.275f, -0.275f, -0.7f)
                reflectiveQuadToRelative(0.275f, -0.7f)
                quadToRelative(0.275f, -0.275f, 0.7f, -0.275f)
                reflectiveQuadToRelative(0.7f, 0.275f)
                lineToRelative(4.9f, 4.9f)
                lineToRelative(4.9f, -4.9f)
                quadToRelative(0.275f, -0.275f, 0.7f, -0.275f)
                reflectiveQuadToRelative(0.7f, 0.275f)
                quadToRelative(0.275f, 0.275f, 0.275f, 0.7f)
                reflectiveQuadToRelative(-0.275f, 0.7f)
                lineTo(13.4f, 12f)
                lineToRelative(4.9f, 4.9f)
                quadToRelative(0.275f, 0.275f, 0.275f, 0.7f)
                reflectiveQuadToRelative(-0.275f, 0.7f)
                quadToRelative(-0.275f, 0.275f, -0.7f, 0.275f)
                reflectiveQuadToRelative(-0.7f, -0.275f)
                lineTo(12f, 13.4f)
                close()
            }
        }.build().also { _close = it }

    val Computer: ImageVector
        get() = _computer ?: ImageVector.Builder(
            name = "computer",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(2f, 21f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(1f, 20f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(2f, 19f)
                horizontalLineToRelative(20f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(23f, 20f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(22f, 21f)
                horizontalLineTo(2f)
                close()
                moveToRelative(2f, -3f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(2f, 16f)
                verticalLineToRelative(-11f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(4f, 3f)
                horizontalLineToRelative(16f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(22f, 5f)
                verticalLineToRelative(11f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(20f, 18f)
                horizontalLineTo(4f)
                close()
                moveToRelative(0f, -2f)
                horizontalLineToRelative(16f)
                verticalLineToRelative(-11f)
                horizontalLineTo(4f)
                verticalLineToRelative(11f)
                close()
                moveToRelative(0f, 0f)
                verticalLineToRelative(-11f)
                verticalLineToRelative(11f)
                close()
            }
        }.build().also { _computer = it }

    val Delete: ImageVector
        get() = _delete ?: ImageVector.Builder(
            name = "delete",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(7f, 21f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(5f, 19f)
                verticalLineToRelative(-13f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(4f, 5f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(5f, 4f)
                horizontalLineToRelative(4f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(10f, 3f)
                horizontalLineToRelative(4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(15f, 4f)
                horizontalLineToRelative(4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(20f, 5f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(19f, 6f)
                verticalLineToRelative(13f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(17f, 21f)
                horizontalLineTo(7f)
                close()
                moveToRelative(10f, -15f)
                horizontalLineTo(7f)
                verticalLineToRelative(13f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(-13f)
                close()
                moveTo(10f, 17f)
                quadToRelative(0.425f, 0f, 0.7125f, -0.2875f)
                reflectiveQuadTo(11f, 16f)
                verticalLineToRelative(-7f)
                quadToRelative(0f, -0.425f, -0.2875f, -0.7125f)
                reflectiveQuadTo(10f, 8f)
                quadToRelative(-0.425f, 0f, -0.7125f, 0.2875f)
                reflectiveQuadTo(9f, 9f)
                verticalLineToRelative(7f)
                quadToRelative(0f, 0.425f, 0.2875f, 0.7125f)
                reflectiveQuadTo(10f, 17f)
                close()
                moveToRelative(4f, 0f)
                quadToRelative(0.425f, 0f, 0.7125f, -0.2875f)
                reflectiveQuadTo(15f, 16f)
                verticalLineToRelative(-7f)
                quadToRelative(0f, -0.425f, -0.2875f, -0.7125f)
                reflectiveQuadTo(14f, 8f)
                quadToRelative(-0.425f, 0f, -0.7125f, 0.2875f)
                reflectiveQuadTo(13f, 9f)
                verticalLineToRelative(7f)
                quadToRelative(0f, 0.425f, 0.2875f, 0.7125f)
                reflectiveQuadTo(14f, 17f)
                close()
                moveTo(7f, 6f)
                verticalLineToRelative(13f)
                verticalLineToRelative(-13f)
                close()
            }
        }.build().also { _delete = it }

    val Devices: ImageVector
        get() = _devices ?: ImageVector.Builder(
            name = "devices",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(3.5f, 20f)
                quadToRelative(-0.625f, 0f, -1.0625f, -0.4375f)
                reflectiveQuadTo(2f, 18.5f)
                quadToRelative(0f, -0.625f, 0.4375f, -1.0625f)
                reflectiveQuadTo(3.5f, 17f)
                horizontalLineToRelative(0.5f)
                verticalLineToRelative(-11f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(6f, 4f)
                horizontalLineToRelative(14f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(21f, 5f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(20f, 6f)
                horizontalLineTo(6f)
                verticalLineToRelative(11f)
                horizontalLineToRelative(4.5f)
                quadToRelative(0.625f, 0f, 1.0625f, 0.4375f)
                reflectiveQuadTo(12f, 18.5f)
                quadToRelative(0f, 0.625f, -0.4375f, 1.0625f)
                reflectiveQuadTo(10.5f, 20f)
                horizontalLineTo(3.5f)
                close()
                moveToRelative(11.5f, 0f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(14f, 19f)
                verticalLineToRelative(-10f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(15f, 8f)
                horizontalLineToRelative(6f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(22f, 9f)
                verticalLineToRelative(10f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(21f, 20f)
                horizontalLineTo(15f)
                close()
                moveToRelative(1f, -3f)
                horizontalLineToRelative(4f)
                verticalLineToRelative(-7f)
                horizontalLineTo(16f)
                verticalLineToRelative(7f)
                close()
                moveToRelative(0f, 0f)
                horizontalLineToRelative(4f)
                horizontalLineToRelative(-4f)
                close()
            }
        }.build().also { _devices = it }

    val ExpandMore: ImageVector
        get() = _expandMore ?: ImageVector.Builder(
            name = "expand_more",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 14.95f)
                quadToRelative(-0.2f, 0f, -0.375f, -0.0625f)
                reflectiveQuadToRelative(-0.325f, -0.2125f)
                lineTo(6.7f, 10.075f)
                quadToRelative(-0.275f, -0.275f, -0.275f, -0.7f)
                reflectiveQuadToRelative(0.275f, -0.7f)
                quadToRelative(0.275f, -0.275f, 0.7f, -0.275f)
                reflectiveQuadToRelative(0.7f, 0.275f)
                lineToRelative(3.9f, 3.9f)
                lineToRelative(3.9f, -3.9f)
                quadToRelative(0.275f, -0.275f, 0.7f, -0.275f)
                reflectiveQuadToRelative(0.7f, 0.275f)
                quadToRelative(0.275f, 0.275f, 0.275f, 0.7f)
                reflectiveQuadToRelative(-0.275f, 0.7f)
                lineTo(12.7f, 14.675f)
                quadToRelative(-0.15f, 0.15f, -0.325f, 0.2125f)
                reflectiveQuadToRelative(-0.375f, 0.0625f)
                close()
            }
        }.build().also { _expandMore = it }

    val FileDownload: ImageVector
        get() = _fileDownload ?: ImageVector.Builder(
            name = "file_download",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(0.3f, 24.3894f)
                quadToRelative(-0.005f, 0f, -0.009375f, -0.001575f)
                quadToRelative(-0.004375f, -0.00155f, -0.008125f, -0.0053f)
                lineToRelative(-0.09f, -0.09f)
                quadToRelative(-0.006875f, -0.006875f, -0.006875f, -0.0175f)
                quadToRelative(0f, -0.010625f, 0.006875f, -0.0175f)
                quadToRelative(0.006875f, -0.006875f, 0.0178f, -0.0072f)
                quadToRelative(0.01095f, -0.0003f, 0.017825f, 0.006575f)
                lineTo(0.275f, 24.3038f)
                verticalLineTo(24.125f)
                quadToRelative(0f, -0.010625f, 0.0072f, -0.017825f)
                quadTo(0.289375f, 24.1f, 0.3f, 24.1f)
                reflectiveQuadToRelative(0.017825f, 0.007175f)
                quadTo(0.325f, 24.1144f, 0.325f, 24.125f)
                verticalLineToRelative(0.17875f)
                lineToRelative(0.046875f, -0.046875f)
                quadToRelative(0.006875f, -0.006875f, 0.017825f, -0.006575f)
                quadToRelative(0.010925f, 0.000325f, 0.0178f, 0.0072f)
                quadToRelative(0.006875f, 0.006875f, 0.006875f, 0.0175f)
                quadToRelative(0f, 0.010625f, -0.006875f, 0.0175f)
                lineToRelative(-0.09f, 0.09f)
                quadToRelative(-0.00375f, 0.00375f, -0.008125f, 0.0053f)
                quadToRelative(-0.004375f, 0.001575f, -0.009375f, 0.001575f)
                close()
                moveTo(0.15f, 24.5f)
                quadToRelative(-0.020625f, 0f, -0.0353f, -0.014675f)
                quadTo(0.1f, 24.4706f, 0.1f, 24.45f)
                verticalLineToRelative(-0.05f)
                quadToRelative(0f, -0.010625f, 0.007175f, -0.017825f)
                quadTo(0.114375f, 24.375f, 0.125f, 24.375f)
                reflectiveQuadToRelative(0.017825f, 0.007175f)
                quadTo(0.15f, 24.3894f, 0.15f, 24.4f)
                verticalLineToRelative(0.05f)
                horizontalLineToRelative(0.3f)
                verticalLineToRelative(-0.05f)
                quadToRelative(0f, -0.010625f, 0.0072f, -0.017825f)
                quadTo(0.464375f, 24.375f, 0.475f, 24.375f)
                reflectiveQuadToRelative(0.0178f, 0.007175f)
                quadTo(0.5f, 24.3894f, 0.5f, 24.4f)
                verticalLineToRelative(0.05f)
                quadToRelative(0f, 0.020625f, -0.014675f, 0.035325f)
                quadTo(0.470625f, 24.5f, 0.45f, 24.5f)
                close()
            }
        }.build().also { _fileDownload = it }

    val FileUpload: ImageVector
        get() = _fileUpload ?: ImageVector.Builder(
            name = "file_upload",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(0.3f, 24.4f)
                quadToRelative(-0.010625f, 0f, -0.0178f, -0.0072f)
                quadTo(0.275f, 24.3856f, 0.275f, 24.375f)
                verticalLineTo(24.1962f)
                lineTo(0.228125f, 24.2431f)
                quadToRelative(-0.0075f, 0.0075f, -0.0175f, 0.0075f)
                quadToRelative(-0.01f, 0f, -0.018125f, -0.008125f)
                quadToRelative(-0.0075f, -0.0075f, -0.007175f, -0.017825f)
                quadToRelative(0.0003f, -0.0103f, 0.007175f, -0.017175f)
                lineToRelative(0.09f, -0.09f)
                quadToRelative(0.00375f, -0.00375f, 0.008125f, -0.005325f)
                quadToRelative(0.004375f, -0.00155f, 0.009375f, -0.00155f)
                reflectiveQuadToRelative(0.009375f, 0.00155f)
                quadToRelative(0.004375f, 0.001575f, 0.008125f, 0.005325f)
                lineToRelative(0.09f, 0.09f)
                quadToRelative(0.0075f, 0.0075f, 0.007175f, 0.0178f)
                quadToRelative(-0.0003f, 0.010325f, -0.007175f, 0.0172f)
                quadToRelative(-0.0075f, 0.0075f, -0.0178f, 0.0078f)
                quadToRelative(-0.010325f, 0.000325f, -0.017825f, -0.007175f)
                lineTo(0.325f, 24.1962f)
                verticalLineTo(24.375f)
                quadToRelative(0f, 0.010625f, -0.007175f, 0.0178f)
                quadTo(0.310625f, 24.4f, 0.3f, 24.4f)
                close()
                moveToRelative(-0.15f, 0.1f)
                quadToRelative(-0.020625f, 0f, -0.0353f, -0.014675f)
                quadTo(0.1f, 24.4706f, 0.1f, 24.45f)
                verticalLineToRelative(-0.05f)
                quadToRelative(0f, -0.010625f, 0.007175f, -0.017825f)
                quadTo(0.114375f, 24.375f, 0.125f, 24.375f)
                reflectiveQuadToRelative(0.017825f, 0.007175f)
                quadTo(0.15f, 24.3894f, 0.15f, 24.4f)
                verticalLineToRelative(0.05f)
                horizontalLineToRelative(0.3f)
                verticalLineToRelative(-0.05f)
                quadToRelative(0f, -0.010625f, 0.0072f, -0.017825f)
                quadTo(0.464375f, 24.375f, 0.475f, 24.375f)
                reflectiveQuadToRelative(0.0178f, 0.007175f)
                quadTo(0.5f, 24.3894f, 0.5f, 24.4f)
                verticalLineToRelative(0.05f)
                quadToRelative(0f, 0.020625f, -0.014675f, 0.035325f)
                quadTo(0.470625f, 24.5f, 0.45f, 24.5f)
                close()
            }
        }.build().also { _fileUpload = it }

    val FilterList: ImageVector
        get() = _filterList ?: ImageVector.Builder(
            name = "filter_list",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(11f, 18f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(10f, 17f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(11f, 16f)
                horizontalLineToRelative(2f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(14f, 17f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(13f, 18f)
                horizontalLineToRelative(-2f)
                close()
                moveTo(7f, 13f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(6f, 12f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(7f, 11f)
                horizontalLineToRelative(10f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(18f, 12f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(17f, 13f)
                horizontalLineTo(7f)
                close()
                moveTo(4f, 8f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(3f, 7f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineToRelative(16f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(21f, 7f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(20f, 8f)
                horizontalLineTo(4f)
                close()
            }
        }.build().also { _filterList = it }

    val Folder: ImageVector
        get() = _folder ?: ImageVector.Builder(
            name = "folder",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 20f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(2f, 18f)
                verticalLineToRelative(-12f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(4f, 4f)
                horizontalLineToRelative(5.175f)
                quadToRelative(0.4f, 0f, 0.7625f, 0.15f)
                reflectiveQuadToRelative(0.6375f, 0.425f)
                lineToRelative(1.425f, 1.425f)
                horizontalLineToRelative(8f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(22f, 8f)
                verticalLineToRelative(10f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(20f, 20f)
                horizontalLineTo(4f)
                close()
                moveToRelative(0f, -2f)
                horizontalLineToRelative(16f)
                verticalLineToRelative(-10f)
                horizontalLineTo(11.175f)
                lineToRelative(-2f, -2f)
                horizontalLineTo(4f)
                verticalLineToRelative(12f)
                close()
                moveToRelative(0f, 0f)
                verticalLineToRelative(-12f)
                verticalLineToRelative(12f)
                close()
            }
        }.build().also { _folder = it }

    val GridView: ImageVector
        get() = _gridView ?: ImageVector.Builder(
            name = "grid_view",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(5f, 11f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(5f, 3f)
                horizontalLineToRelative(4f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(11f, 5f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(9f, 11f)
                horizontalLineTo(5f)
                close()
                moveToRelative(0f, 10f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(3f, 19f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(5f, 13f)
                horizontalLineToRelative(4f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(11f, 15f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(9f, 21f)
                horizontalLineTo(5f)
                close()
                moveToRelative(10f, -10f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(13f, 9f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(15f, 3f)
                horizontalLineToRelative(4f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(21f, 5f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(19f, 11f)
                horizontalLineTo(15f)
                close()
                moveToRelative(0f, 10f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(13f, 19f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(15f, 13f)
                horizontalLineToRelative(4f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(21f, 15f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(19f, 21f)
                horizontalLineTo(15f)
                close()
                moveTo(5f, 9f)
                horizontalLineToRelative(4f)
                verticalLineToRelative(-4f)
                horizontalLineTo(5f)
                verticalLineToRelative(4f)
                close()
                moveToRelative(10f, 0f)
                horizontalLineToRelative(4f)
                verticalLineToRelative(-4f)
                horizontalLineTo(15f)
                verticalLineToRelative(4f)
                close()
                moveToRelative(0f, 10f)
                horizontalLineToRelative(4f)
                verticalLineToRelative(-4f)
                horizontalLineTo(15f)
                verticalLineToRelative(4f)
                close()
                moveToRelative(-10f, 0f)
                horizontalLineToRelative(4f)
                verticalLineToRelative(-4f)
                horizontalLineTo(5f)
                verticalLineToRelative(4f)
                close()
                moveToRelative(10f, -10f)
                close()
                moveToRelative(0f, 6f)
                close()
                moveToRelative(-6f, 0f)
                close()
                moveToRelative(0f, -6f)
                close()
            }
        }.build().also { _gridView = it }

    val History: ImageVector
        get() = _history ?: ImageVector.Builder(
            name = "history",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 21f)
                quadToRelative(-3.15f, 0f, -5.575f, -1.9125f)
                reflectiveQuadTo(3.275f, 14.2f)
                quadToRelative(-0.1f, -0.375f, 0.15f, -0.6875f)
                reflectiveQuadToRelative(0.675f, -0.3625f)
                quadToRelative(0.4f, -0.05f, 0.725f, 0.15f)
                reflectiveQuadToRelative(0.45f, 0.6f)
                quadToRelative(0.6f, 2.25f, 2.475f, 3.675f)
                reflectiveQuadToRelative(4.25f, 1.425f)
                quadToRelative(2.925f, 0f, 4.9625f, -2.0375f)
                reflectiveQuadTo(19f, 12f)
                quadToRelative(0f, -2.925f, -2.0375f, -4.9625f)
                reflectiveQuadTo(12f, 5f)
                quadToRelative(-1.725f, 0f, -3.225f, 0.8f)
                reflectiveQuadToRelative(-2.525f, 2.2f)
                horizontalLineToRelative(1.75f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(9f, 9f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(8f, 10f)
                horizontalLineTo(4f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(4f, 4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(5f, 5f)
                verticalLineToRelative(1.35f)
                quadToRelative(1.275f, -1.6f, 3.1125f, -2.475f)
                reflectiveQuadTo(12f, 3f)
                quadToRelative(1.875f, 0f, 3.5125f, 0.7125f)
                reflectiveQuadToRelative(2.85f, 1.925f)
                quadToRelative(1.2125f, 1.2125f, 1.925f, 2.85f)
                reflectiveQuadTo(21f, 12f)
                quadToRelative(0f, 1.875f, -0.7125f, 3.5125f)
                reflectiveQuadToRelative(-1.925f, 2.85f)
                quadToRelative(-1.2125f, 1.2125f, -2.85f, 1.925f)
                reflectiveQuadTo(12f, 21f)
                close()
                moveToRelative(1f, -9.4f)
                lineToRelative(2.5f, 2.5f)
                quadToRelative(0.275f, 0.275f, 0.275f, 0.7f)
                reflectiveQuadToRelative(-0.275f, 0.7f)
                quadToRelative(-0.275f, 0.275f, -0.7f, 0.275f)
                reflectiveQuadToRelative(-0.7f, -0.275f)
                lineTo(11.3f, 12.7f)
                quadToRelative(-0.15f, -0.15f, -0.225f, -0.3375f)
                reflectiveQuadToRelative(-0.075f, -0.3875f)
                verticalLineToRelative(-3.975f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(12f, 7f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(13f, 8f)
                verticalLineToRelative(3.6f)
                close()
            }
        }.build().also { _history = it }

    val Inventory: ImageVector
        get() = _inventory ?: ImageVector.Builder(
            name = "inventory",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveToRelative(15.5f, -6.875f)
                lineToRelative(4.95f, -4.95f)
                quadToRelative(0.275f, -0.275f, 0.7f, -0.275f)
                reflectiveQuadToRelative(0.7f, 0.275f)
                quadToRelative(0.275f, 0.275f, 0.275f, 0.7f)
                reflectiveQuadToRelative(-0.275f, 0.7f)
                lineTo(16.2f, 19.225f)
                quadToRelative(-0.3f, 0.3f, -0.7f, 0.3f)
                reflectiveQuadToRelative(-0.7f, -0.3f)
                lineTo(11.95f, 16.375f)
                quadToRelative(-0.275f, -0.275f, -0.275f, -0.7f)
                reflectiveQuadToRelative(0.275f, -0.7f)
                quadToRelative(0.275f, -0.275f, 0.7f, -0.275f)
                reflectiveQuadToRelative(0.7f, 0.275f)
                lineToRelative(2.15f, 2.15f)
                close()
                moveTo(5f, 21f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(3f, 19f)
                verticalLineToRelative(-14f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(5f, 3f)
                horizontalLineToRelative(4.175f)
                quadToRelative(0.275f, -0.875f, 1.075f, -1.4375f)
                reflectiveQuadToRelative(1.75f, -0.5625f)
                quadToRelative(1f, 0f, 1.7875f, 0.5625f)
                reflectiveQuadTo(14.85f, 3f)
                horizontalLineToRelative(4.15f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(21f, 5f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(20f, 10f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(19f, 9f)
                verticalLineToRelative(-4f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(2f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(16f, 8f)
                horizontalLineTo(8f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(7f, 7f)
                verticalLineToRelative(-2f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(14f)
                horizontalLineToRelative(5f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(11f, 20f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(10f, 21f)
                horizontalLineTo(5f)
                close()
                moveToRelative(7f, -16f)
                quadToRelative(0.425f, 0f, 0.7125f, -0.2875f)
                reflectiveQuadTo(13f, 4f)
                quadToRelative(0f, -0.425f, -0.2875f, -0.7125f)
                reflectiveQuadTo(12f, 3f)
                quadToRelative(-0.425f, 0f, -0.7125f, 0.2875f)
                reflectiveQuadTo(11f, 4f)
                quadToRelative(0f, 0.425f, 0.2875f, 0.7125f)
                reflectiveQuadTo(12f, 5f)
                close()
            }
        }.build().also { _inventory = it }

    val IosShare: ImageVector
        get() = _iosShare ?: ImageVector.Builder(
            name = "ios_share",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(6f, 23f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(4f, 21f)
                verticalLineToRelative(-11f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(6f, 8f)
                horizontalLineToRelative(2f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(9f, 9f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(8f, 10f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(11f)
                horizontalLineToRelative(12f)
                verticalLineToRelative(-11f)
                horizontalLineToRelative(-2f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(15f, 9f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(16f, 8f)
                horizontalLineToRelative(2f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(20f, 10f)
                verticalLineToRelative(11f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(18f, 23f)
                horizontalLineTo(6f)
                close()
                moveToRelative(5f, -18.175f)
                lineToRelative(-0.9f, 0.9f)
                quadToRelative(-0.3f, 0.3f, -0.7f, 0.2875f)
                reflectiveQuadTo(8.7f, 5.7f)
                quadToRelative(-0.275f, -0.3f, -0.2875f, -0.7f)
                reflectiveQuadToRelative(0.2875f, -0.7f)
                lineToRelative(2.6f, -2.6f)
                quadToRelative(0.3f, -0.3f, 0.7f, -0.3f)
                reflectiveQuadToRelative(0.7f, 0.3f)
                lineToRelative(2.6f, 2.6f)
                quadToRelative(0.275f, 0.275f, 0.275f, 0.6875f)
                reflectiveQuadTo(15.3f, 5.7f)
                quadToRelative(-0.3f, 0.3f, -0.7125f, 0.3f)
                reflectiveQuadTo(13.875f, 5.7f)
                lineToRelative(-0.875f, -0.875f)
                verticalLineToRelative(10.175f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(12f, 16f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(11f, 15f)
                verticalLineToRelative(-10.175f)
                close()
            }
        }.build().also { _iosShare = it }

    val MoreVert: ImageVector
        get() = _moreVert ?: ImageVector.Builder(
            name = "more_vert",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 20f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(10f, 18f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(12f, 16f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(14f, 18f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(12f, 20f)
                close()
                moveToRelative(0f, -6f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(10f, 12f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(12f, 10f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(14f, 12f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(12f, 14f)
                close()
                moveToRelative(0f, -6f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(10f, 6f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(12f, 4f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(14f, 6f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(12f, 8f)
                close()
            }
        }.build().also { _moreVert = it }

    val MusicNote: ImageVector
        get() = _musicNote ?: ImageVector.Builder(
            name = "music_note",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(10f, 21f)
                quadToRelative(-1.65f, 0f, -2.825f, -1.175f)
                reflectiveQuadToRelative(-1.175f, -2.825f)
                quadToRelative(0f, -1.65f, 1.175f, -2.825f)
                reflectiveQuadToRelative(2.825f, -1.175f)
                quadToRelative(0.575f, 0f, 1.0625f, 0.1375f)
                reflectiveQuadTo(12f, 13.55f)
                verticalLineToRelative(-9.55f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(13f, 3f)
                horizontalLineToRelative(4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(18f, 4f)
                verticalLineToRelative(2f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(17f, 7f)
                horizontalLineTo(14f)
                verticalLineToRelative(10f)
                quadToRelative(0f, 1.65f, -1.175f, 2.825f)
                reflectiveQuadToRelative(-2.825f, 1.175f)
                close()
            }
        }.build().also { _musicNote = it }

    val Notifications: ImageVector
        get() = _notifications ?: ImageVector.Builder(
            name = "notifications",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(5f, 19f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(4f, 18f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(5f, 17f)
                horizontalLineToRelative(1f)
                verticalLineToRelative(-7f)
                quadToRelative(0f, -2.075f, 1.25f, -3.6875f)
                reflectiveQuadTo(10.5f, 4.2f)
                verticalLineToRelative(-0.7f)
                quadToRelative(0f, -0.625f, 0.4375f, -1.0625f)
                reflectiveQuadTo(12f, 2f)
                quadToRelative(0.625f, 0f, 1.0625f, 0.4375f)
                reflectiveQuadTo(13.5f, 3.5f)
                verticalLineToRelative(0.7f)
                quadToRelative(2f, 0.5f, 3.25f, 2.1125f)
                reflectiveQuadTo(18f, 10f)
                verticalLineToRelative(7f)
                horizontalLineToRelative(1f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(20f, 18f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(19f, 19f)
                horizontalLineTo(5f)
                close()
                moveToRelative(7f, -7.5f)
                close()
                moveToRelative(0f, 10.5f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(10f, 20f)
                horizontalLineToRelative(4f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(12f, 22f)
                close()
                moveTo(8f, 17f)
                horizontalLineToRelative(8f)
                verticalLineToRelative(-7f)
                quadToRelative(0f, -1.65f, -1.175f, -2.825f)
                reflectiveQuadToRelative(-2.825f, -1.175f)
                quadToRelative(-1.65f, 0f, -2.825f, 1.175f)
                reflectiveQuadToRelative(-1.175f, 2.825f)
                verticalLineToRelative(7f)
                close()
            }
        }.build().also { _notifications = it }

    val Pause: ImageVector
        get() = _pause ?: ImageVector.Builder(
            name = "pause",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(15f, 19f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(13f, 17f)
                verticalLineToRelative(-10f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(15f, 5f)
                horizontalLineToRelative(2f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(19f, 7f)
                verticalLineToRelative(10f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(17f, 19f)
                horizontalLineToRelative(-2f)
                close()
                moveToRelative(-8f, 0f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(5f, 17f)
                verticalLineToRelative(-10f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(7f, 5f)
                horizontalLineToRelative(2f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(11f, 7f)
                verticalLineToRelative(10f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(9f, 19f)
                horizontalLineToRelative(-2f)
                close()
                moveToRelative(8f, -2f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(-10f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(10f)
                close()
                moveToRelative(-8f, 0f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(-10f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(10f)
                close()
                moveToRelative(0f, -10f)
                verticalLineToRelative(10f)
                verticalLineToRelative(-10f)
                close()
                moveToRelative(8f, 0f)
                verticalLineToRelative(10f)
                verticalLineToRelative(-10f)
                close()
            }
        }.build().also { _pause = it }

    val Photo: ImageVector
        get() = _photo ?: ImageVector.Builder(
            name = "image",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(5f, 21f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(3f, 19f)
                verticalLineToRelative(-14f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(5f, 3f)
                horizontalLineToRelative(14f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(21f, 5f)
                verticalLineToRelative(14f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(19f, 21f)
                horizontalLineTo(5f)
                close()
                moveToRelative(0f, -2f)
                horizontalLineToRelative(14f)
                verticalLineToRelative(-14f)
                horizontalLineTo(5f)
                verticalLineToRelative(14f)
                close()
                moveToRelative(0f, 0f)
                verticalLineToRelative(-14f)
                verticalLineToRelative(14f)
                close()
                moveToRelative(2f, -2f)
                horizontalLineToRelative(10f)
                quadToRelative(0.3f, 0f, 0.45f, -0.275f)
                reflectiveQuadToRelative(-0.05f, -0.525f)
                lineTo(14.65f, 12.525f)
                quadToRelative(-0.15f, -0.2f, -0.4f, -0.2f)
                reflectiveQuadToRelative(-0.4f, 0.2f)
                lineTo(11.25f, 16f)
                lineToRelative(-1.85f, -2.475f)
                quadToRelative(-0.15f, -0.2f, -0.4f, -0.2f)
                reflectiveQuadToRelative(-0.4f, 0.2f)
                lineToRelative(-2f, 2.675f)
                quadToRelative(-0.2f, 0.25f, -0.05f, 0.525f)
                reflectiveQuadToRelative(0.45f, 0.275f)
                close()
            }
        }.build().also { _photo = it }

    val PhotoCamera: ImageVector
        get() = _photoCamera ?: ImageVector.Builder(
            name = "photo_camera",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 17.5f)
                quadToRelative(1.875f, 0f, 3.1875f, -1.3125f)
                reflectiveQuadTo(16.5f, 13f)
                quadToRelative(0f, -1.875f, -1.3125f, -3.1875f)
                reflectiveQuadTo(12f, 8.5f)
                quadToRelative(-1.875f, 0f, -3.1875f, 1.3125f)
                reflectiveQuadTo(7.5f, 13f)
                quadToRelative(0f, 1.875f, 1.3125f, 3.1875f)
                reflectiveQuadTo(12f, 17.5f)
                close()
                moveToRelative(0f, -2f)
                quadToRelative(-1.05f, 0f, -1.775f, -0.725f)
                reflectiveQuadToRelative(-0.725f, -1.775f)
                quadToRelative(0f, -1.05f, 0.725f, -1.775f)
                reflectiveQuadToRelative(1.775f, -0.725f)
                quadToRelative(1.05f, 0f, 1.775f, 0.725f)
                reflectiveQuadToRelative(0.725f, 1.775f)
                quadToRelative(0f, 1.05f, -0.725f, 1.775f)
                reflectiveQuadToRelative(-1.775f, 0.725f)
                close()
                moveTo(4f, 21f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(2f, 19f)
                verticalLineToRelative(-12f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(4f, 5f)
                horizontalLineToRelative(3.15f)
                lineToRelative(1.25f, -1.35f)
                quadToRelative(0.275f, -0.3f, 0.6625f, -0.475f)
                reflectiveQuadToRelative(0.8125f, -0.175f)
                horizontalLineToRelative(4.25f)
                quadToRelative(0.425f, 0f, 0.8125f, 0.175f)
                reflectiveQuadToRelative(0.6625f, 0.475f)
                lineToRelative(1.25f, 1.35f)
                horizontalLineToRelative(3.15f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(22f, 7f)
                verticalLineToRelative(12f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(20f, 21f)
                horizontalLineTo(4f)
                close()
                moveToRelative(0f, -2f)
                horizontalLineToRelative(16f)
                verticalLineToRelative(-12f)
                horizontalLineTo(15.95f)
                lineToRelative(-1.825f, -2f)
                horizontalLineTo(9.875f)
                lineToRelative(-1.825f, 2f)
                horizontalLineTo(4f)
                verticalLineToRelative(12f)
                close()
                moveToRelative(8f, -6f)
                close()
            }
        }.build().also { _photoCamera = it }

    val Pin: ImageVector
        get() = _pin ?: ImageVector.Builder(
            name = "keep",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(16f, 5f)
                verticalLineToRelative(7f)
                lineToRelative(1.7f, 1.7f)
                quadToRelative(0.15f, 0.15f, 0.225f, 0.3375f)
                reflectiveQuadToRelative(0.075f, 0.3875f)
                verticalLineToRelative(0.575f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(17f, 16f)
                horizontalLineTo(13f)
                verticalLineToRelative(5.575f)
                quadToRelative(0f, 0.2f, -0.075f, 0.3875f)
                reflectiveQuadTo(12.7f, 22.3f)
                lineToRelative(-0.35f, 0.35f)
                quadToRelative(-0.15f, 0.15f, -0.35f, 0.15f)
                reflectiveQuadToRelative(-0.35f, -0.15f)
                lineToRelative(-0.35f, -0.35f)
                quadToRelative(-0.15f, -0.15f, -0.225f, -0.3375f)
                reflectiveQuadTo(11f, 21.575f)
                verticalLineToRelative(-5.575f)
                horizontalLineTo(7f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(6f, 15f)
                verticalLineToRelative(-0.575f)
                quadToRelative(0f, -0.2f, 0.075f, -0.3875f)
                reflectiveQuadToRelative(0.225f, -0.3375f)
                lineToRelative(1.7f, -1.7f)
                verticalLineToRelative(-7f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(7f, 4f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(8f, 3f)
                horizontalLineToRelative(8f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(17f, 4f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(16f, 5f)
                close()
                moveTo(8.85f, 14f)
                horizontalLineToRelative(6.3f)
                lineToRelative(-1.15f, -1.15f)
                verticalLineToRelative(-7.85f)
                horizontalLineTo(10f)
                verticalLineToRelative(7.85f)
                lineToRelative(-1.15f, 1.15f)
                close()
                moveToRelative(3.15f, 0f)
                close()
            }
        }.build().also { _pin = it }

    val PlayArrow: ImageVector
        get() = _playArrow ?: ImageVector.Builder(
            name = "play_arrow",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(8f, 17.175f)
                verticalLineToRelative(-10.35f)
                quadToRelative(0f, -0.425f, 0.3f, -0.7125f)
                reflectiveQuadToRelative(0.7f, -0.2875f)
                quadToRelative(0.125f, 0f, 0.2625f, 0.0375f)
                reflectiveQuadTo(9.525f, 5.975f)
                lineToRelative(8.15f, 5.175f)
                quadToRelative(0.225f, 0.15f, 0.3375f, 0.375f)
                reflectiveQuadToRelative(0.1125f, 0.475f)
                quadToRelative(0f, 0.25f, -0.1125f, 0.475f)
                reflectiveQuadTo(17.675f, 12.85f)
                lineTo(9.525f, 18.025f)
                quadToRelative(-0.125f, 0.075f, -0.2625f, 0.1125f)
                reflectiveQuadTo(9f, 18.175f)
                quadToRelative(-0.4f, 0f, -0.7f, -0.2875f)
                reflectiveQuadTo(8f, 17.175f)
                close()
                moveToRelative(2f, -5.175f)
                close()
                moveToRelative(0f, 3.35f)
                lineToRelative(5.25f, -3.35f)
                lineToRelative(-5.25f, -3.35f)
                verticalLineToRelative(6.7f)
                close()
            }
        }.build().also { _playArrow = it }

    val QrCodeScanner: ImageVector
        get() = _qrCodeScanner ?: ImageVector.Builder(
            name = "qr_code_scanner",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(3f, 7f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(2f, 6f)
                verticalLineToRelative(-3f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(3f, 2f)
                horizontalLineToRelative(3f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(7f, 3f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(6f, 4f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(2f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(3f, 7f)
                close()
                moveToRelative(0f, 15f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(2f, 21f)
                verticalLineToRelative(-3f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(3f, 17f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(4f, 18f)
                verticalLineToRelative(2f)
                horizontalLineToRelative(2f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(7f, 21f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(6f, 22f)
                horizontalLineTo(3f)
                close()
                moveToRelative(15f, 0f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(17f, 21f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(18f, 20f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(-2f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(21f, 17f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(22f, 18f)
                verticalLineToRelative(3f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(21f, 22f)
                horizontalLineTo(18f)
                close()
                moveToRelative(3f, -15f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(20f, 6f)
                verticalLineToRelative(-2f)
                horizontalLineToRelative(-2f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(17f, 3f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(18f, 2f)
                horizontalLineToRelative(3f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(22f, 3f)
                verticalLineToRelative(3f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(21f, 7f)
                close()
                moveTo(17.5f, 19f)
                verticalLineToRelative(-1.5f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(1.5f)
                horizontalLineToRelative(-1.5f)
                close()
                moveToRelative(0f, -3f)
                verticalLineToRelative(-1.5f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(1.5f)
                horizontalLineToRelative(-1.5f)
                close()
                moveToRelative(-1.5f, 1.5f)
                verticalLineToRelative(-1.5f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(1.5f)
                horizontalLineToRelative(-1.5f)
                close()
                moveToRelative(-1.5f, 1.5f)
                verticalLineToRelative(-1.5f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(1.5f)
                horizontalLineToRelative(-1.5f)
                close()
                moveToRelative(-1.5f, -1.5f)
                verticalLineToRelative(-1.5f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(1.5f)
                horizontalLineToRelative(-1.5f)
                close()
                moveToRelative(3f, -3f)
                verticalLineToRelative(-1.5f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(1.5f)
                horizontalLineToRelative(-1.5f)
                close()
                moveToRelative(-1.5f, 1.5f)
                verticalLineToRelative(-1.5f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(1.5f)
                horizontalLineToRelative(-1.5f)
                close()
                moveToRelative(-1.5f, -1.5f)
                verticalLineToRelative(-1.5f)
                horizontalLineToRelative(1.5f)
                verticalLineToRelative(1.5f)
                horizontalLineToRelative(-1.5f)
                close()
                moveToRelative(1f, -3.5f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(13f, 10f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(14f, 5f)
                horizontalLineToRelative(4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(19f, 6f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(18f, 11f)
                horizontalLineTo(14f)
                close()
                moveTo(6f, 19f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(5f, 18f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(6f, 13f)
                horizontalLineToRelative(4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(11f, 14f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(10f, 19f)
                horizontalLineTo(6f)
                close()
                moveToRelative(0f, -8f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(5f, 10f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(6f, 5f)
                horizontalLineToRelative(4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(11f, 6f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(10f, 11f)
                horizontalLineTo(6f)
                close()
                moveToRelative(0.5f, 6.5f)
                horizontalLineToRelative(3f)
                verticalLineToRelative(-3f)
                horizontalLineTo(6.5f)
                verticalLineToRelative(3f)
                close()
                moveToRelative(0f, -8f)
                horizontalLineToRelative(3f)
                verticalLineToRelative(-3f)
                horizontalLineTo(6.5f)
                verticalLineToRelative(3f)
                close()
                moveToRelative(8f, 0f)
                horizontalLineToRelative(3f)
                verticalLineToRelative(-3f)
                horizontalLineTo(14.5f)
                verticalLineToRelative(3f)
                close()
            }
        }.build().also { _qrCodeScanner = it }

    val Search: ImageVector
        get() = _search ?: ImageVector.Builder(
            name = "search",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(9.5f, 16f)
                quadToRelative(-2.725f, 0f, -4.6125f, -1.8875f)
                reflectiveQuadTo(3f, 9.5f)
                quadToRelative(0f, -2.725f, 1.8875f, -4.6125f)
                reflectiveQuadTo(9.5f, 3f)
                quadToRelative(2.725f, 0f, 4.6125f, 1.8875f)
                reflectiveQuadTo(16f, 9.5f)
                quadToRelative(0f, 1.1f, -0.35f, 2.075f)
                reflectiveQuadToRelative(-0.95f, 1.725f)
                lineToRelative(5.6f, 5.6f)
                quadToRelative(0.275f, 0.275f, 0.275f, 0.7f)
                reflectiveQuadToRelative(-0.275f, 0.7f)
                quadToRelative(-0.275f, 0.275f, -0.7f, 0.275f)
                reflectiveQuadToRelative(-0.7f, -0.275f)
                lineTo(13.3f, 14.7f)
                quadToRelative(-0.75f, 0.6f, -1.725f, 0.95f)
                reflectiveQuadToRelative(-2.075f, 0.35f)
                close()
                moveToRelative(0f, -2f)
                quadToRelative(1.875f, 0f, 3.1875f, -1.3125f)
                reflectiveQuadTo(14f, 9.5f)
                quadToRelative(0f, -1.875f, -1.3125f, -3.1875f)
                reflectiveQuadTo(9.5f, 5f)
                quadToRelative(-1.875f, 0f, -3.1875f, 1.3125f)
                reflectiveQuadTo(5f, 9.5f)
                quadToRelative(0f, 1.875f, 1.3125f, 3.1875f)
                reflectiveQuadTo(9.5f, 14f)
                close()
            }
        }.build().also { _search = it }

    val Send: ImageVector
        get() = _send ?: ImageVector.Builder(
            name = "send",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(19.8f, 12.925f)
                lineTo(4.4f, 19.425f)
                quadToRelative(-0.5f, 0.2f, -0.95f, -0.0875f)
                reflectiveQuadTo(3f, 18.5f)
                verticalLineToRelative(-13f)
                quadToRelative(0f, -0.55f, 0.45f, -0.8375f)
                reflectiveQuadToRelative(0.95f, -0.0875f)
                lineToRelative(15.4f, 6.5f)
                quadToRelative(0.625f, 0.275f, 0.625f, 0.925f)
                reflectiveQuadToRelative(-0.625f, 0.925f)
                close()
                moveTo(5f, 17f)
                lineToRelative(11.85f, -5f)
                lineToRelative(-11.85f, -5f)
                verticalLineToRelative(3.5f)
                lineToRelative(6f, 1.5f)
                lineToRelative(-6f, 1.5f)
                verticalLineToRelative(3.5f)
                close()
                moveToRelative(0f, 0f)
                verticalLineToRelative(-10f)
                verticalLineToRelative(10f)
                close()
            }
        }.build().also { _send = it }

    val Smartphone: ImageVector
        get() = _smartphone ?: ImageVector.Builder(
            name = "smartphone",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(7f, 23f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(5f, 21f)
                verticalLineToRelative(-18f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(7f, 1f)
                horizontalLineToRelative(10f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(19f, 3f)
                verticalLineToRelative(18f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(17f, 23f)
                horizontalLineTo(7f)
                close()
                moveToRelative(0f, -3f)
                verticalLineToRelative(1f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(-1f)
                horizontalLineTo(7f)
                close()
                moveToRelative(0f, -2f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(-12f)
                horizontalLineTo(7f)
                verticalLineToRelative(12f)
                close()
                moveToRelative(0f, -14f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(-1f)
                horizontalLineTo(7f)
                verticalLineToRelative(1f)
                close()
                moveToRelative(0f, 0f)
                verticalLineToRelative(-1f)
                verticalLineToRelative(1f)
                close()
                moveToRelative(0f, 16f)
                verticalLineToRelative(1f)
                verticalLineToRelative(-1f)
                close()
            }
        }.build().also { _smartphone = it }

    val Sort: ImageVector
        get() = _sort ?: ImageVector.Builder(
            name = "sort",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 18f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(3f, 17f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(4f, 16f)
                horizontalLineToRelative(4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(9f, 17f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(8f, 18f)
                horizontalLineTo(4f)
                close()
                moveToRelative(0f, -5f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(3f, 12f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(4f, 11f)
                horizontalLineToRelative(10f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(15f, 12f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(14f, 13f)
                horizontalLineTo(4f)
                close()
                moveToRelative(0f, -5f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(3f, 7f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineToRelative(16f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(21f, 7f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(20f, 8f)
                horizontalLineTo(4f)
                close()
            }
        }.build().also { _sort = it }

    val Tune: ImageVector
        get() = _tune ?: ImageVector.Builder(
            name = "tune",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 21f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(11f, 20f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(12f, 15f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(13f, 16f)
                verticalLineToRelative(1f)
                horizontalLineToRelative(7f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(21f, 18f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(20f, 19f)
                horizontalLineTo(13f)
                verticalLineToRelative(1f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(12f, 21f)
                close()
                moveToRelative(-8f, -2f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(3f, 18f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(4f, 17f)
                horizontalLineToRelative(4f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(9f, 18f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(8f, 19f)
                horizontalLineTo(4f)
                close()
                moveToRelative(4f, -4f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(7f, 14f)
                verticalLineToRelative(-1f)
                horizontalLineTo(4f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(3f, 12f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(4f, 11f)
                horizontalLineToRelative(3f)
                verticalLineToRelative(-1f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(8f, 9f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(9f, 10f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(8f, 15f)
                close()
                moveToRelative(4f, -2f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(11f, 12f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(12f, 11f)
                horizontalLineToRelative(8f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(21f, 12f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(20f, 13f)
                horizontalLineTo(12f)
                close()
                moveToRelative(4f, -4f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(15f, 8f)
                verticalLineToRelative(-4f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(16f, 3f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(17f, 4f)
                verticalLineToRelative(1f)
                horizontalLineToRelative(3f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(21f, 6f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(20f, 7f)
                horizontalLineTo(17f)
                verticalLineToRelative(1f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(16f, 9f)
                close()
                moveToRelative(-12f, -2f)
                quadToRelative(-0.425f, 0f, -0.7125f, -0.2875f)
                reflectiveQuadTo(3f, 6f)
                quadToRelative(0f, -0.425f, 0.2875f, -0.7125f)
                reflectiveQuadTo(4f, 5f)
                horizontalLineToRelative(8f)
                quadToRelative(0.425f, 0f, 0.7125f, 0.2875f)
                reflectiveQuadTo(13f, 6f)
                quadToRelative(0f, 0.425f, -0.2875f, 0.7125f)
                reflectiveQuadTo(12f, 7f)
                horizontalLineTo(4f)
                close()
            }
        }.build().also { _tune = it }

    val VideoCamera: ImageVector
        get() = _videoCamera ?: ImageVector.Builder(
            name = "videocam",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 20f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(2f, 18f)
                verticalLineToRelative(-12f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(4f, 4f)
                horizontalLineToRelative(12f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(18f, 6f)
                verticalLineToRelative(4.5f)
                lineToRelative(3.15f, -3.15f)
                quadToRelative(0.25f, -0.25f, 0.55f, -0.125f)
                reflectiveQuadToRelative(0.3f, 0.475f)
                verticalLineToRelative(8.6f)
                quadToRelative(0f, 0.35f, -0.3f, 0.475f)
                reflectiveQuadToRelative(-0.55f, -0.125f)
                lineTo(18f, 13.5f)
                verticalLineToRelative(4.5f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(16f, 20f)
                horizontalLineTo(4f)
                close()
                moveToRelative(0f, -2f)
                horizontalLineToRelative(12f)
                verticalLineToRelative(-12f)
                horizontalLineTo(4f)
                verticalLineToRelative(12f)
                close()
                moveToRelative(0f, 0f)
                verticalLineToRelative(-12f)
                verticalLineToRelative(12f)
                close()
            }
        }.build().also { _videoCamera = it }

    val ViewList: ImageVector
        get() = _viewList ?: ImageVector.Builder(
            name = "view_list",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(3f, 17f)
                verticalLineToRelative(-10f)
                quadToRelative(0f, -0.825f, 0.5875f, -1.4125f)
                reflectiveQuadTo(5f, 5f)
                horizontalLineToRelative(14f)
                quadToRelative(0.825f, 0f, 1.4125f, 0.5875f)
                reflectiveQuadTo(21f, 7f)
                verticalLineToRelative(10f)
                quadToRelative(0f, 0.825f, -0.5875f, 1.4125f)
                reflectiveQuadTo(19f, 19f)
                horizontalLineTo(5f)
                quadToRelative(-0.825f, 0f, -1.4125f, -0.5875f)
                reflectiveQuadTo(3f, 17f)
                close()
                moveToRelative(2f, -8f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(-2f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(2f)
                close()
                moveToRelative(4f, 0f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(-2f)
                horizontalLineTo(9f)
                verticalLineToRelative(2f)
                close()
                moveToRelative(0f, 4f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(-2f)
                horizontalLineTo(9f)
                verticalLineToRelative(2f)
                close()
                moveToRelative(0f, 4f)
                horizontalLineToRelative(10f)
                verticalLineToRelative(-2f)
                horizontalLineTo(9f)
                verticalLineToRelative(2f)
                close()
                moveToRelative(-4f, 0f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(-2f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(2f)
                close()
                moveToRelative(0f, -4f)
                horizontalLineToRelative(2f)
                verticalLineToRelative(-2f)
                horizontalLineToRelative(-2f)
                verticalLineToRelative(2f)
                close()
            }
        }.build().also { _viewList = it }

    val Wifi: ImageVector
        get() = _wifi ?: ImageVector.Builder(
            name = "wifi",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(12f, 21f)
                quadToRelative(-1.05f, 0f, -1.775f, -0.725f)
                reflectiveQuadToRelative(-0.725f, -1.775f)
                quadToRelative(0f, -1.05f, 0.725f, -1.775f)
                reflectiveQuadToRelative(1.775f, -0.725f)
                quadToRelative(1.05f, 0f, 1.775f, 0.725f)
                reflectiveQuadToRelative(0.725f, 1.775f)
                quadToRelative(0f, 1.05f, -0.725f, 1.775f)
                reflectiveQuadToRelative(-1.775f, 0.725f)
                close()
                moveToRelative(0f, -11f)
                quadToRelative(1.875f, 0f, 3.5625f, 0.6f)
                reflectiveQuadTo(18.625f, 12.25f)
                quadToRelative(0.5f, 0.375f, 0.5125f, 0.9875f)
                reflectiveQuadTo(18.7f, 14.3f)
                quadToRelative(-0.425f, 0.425f, -1.05f, 0.4375f)
                reflectiveQuadTo(16.525f, 14.4f)
                quadToRelative(-0.95f, -0.65f, -2.1f, -1.025f)
                reflectiveQuadToRelative(-2.425f, -0.375f)
                quadToRelative(-1.275f, 0f, -2.425f, 0.375f)
                reflectiveQuadToRelative(-2.1f, 1.025f)
                quadToRelative(-0.5f, 0.35f, -1.125f, 0.325f)
                reflectiveQuadToRelative(-1.05f, -0.45f)
                quadToRelative(-0.425f, -0.45f, -0.425f, -1.0625f)
                reflectiveQuadToRelative(0.5f, -0.9875f)
                quadToRelative(1.375f, -1.05f, 3.0625f, -1.6375f)
                reflectiveQuadTo(12f, 10f)
                close()
                moveToRelative(0f, -6f)
                quadToRelative(3.125f, 0f, 5.8875f, 1.025f)
                reflectiveQuadTo(22.85f, 7.925f)
                quadToRelative(0.5f, 0.425f, 0.525f, 1.05f)
                reflectiveQuadToRelative(-0.425f, 1.075f)
                quadToRelative(-0.425f, 0.425f, -1.05f, 0.4375f)
                reflectiveQuadTo(20.775f, 10.1f)
                quadToRelative(-1.8f, -1.475f, -4.0375f, -2.2875f)
                reflectiveQuadTo(12f, 7f)
                quadToRelative(-2.5f, 0f, -4.7375f, 0.8125f)
                reflectiveQuadTo(3.225f, 10.1f)
                quadToRelative(-0.5f, 0.4f, -1.125f, 0.3875f)
                reflectiveQuadTo(1.05f, 10.05f)
                quadToRelative(-0.45f, -0.45f, -0.425f, -1.075f)
                reflectiveQuadToRelative(0.525f, -1.05f)
                quadToRelative(2.2f, -1.875f, 4.9625f, -2.9f)
                reflectiveQuadTo(12f, 4f)
                close()
            }
        }.build().also { _wifi = it }





    val ArrowUploadCircle: ImageVector
        get() = _arrowUploadCircle ?: ImageVector.Builder(
            name = "arrow_upload_circle",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4.25f, 14f)
                quadToRelative(0.15f, 0.57f, 0.36f, 1.1f)
                quadToRelative(0.21f, 0.53f, 0.49f, 1f)
                quadToRelative(0.22f, 0.38f, 0.17f, 0.8f)
                quadTo(5.23f, 17.33f, 4.95f, 17.6f)
                reflectiveQuadTo(4.26f, 17.86f)
                reflectiveQuadTo(3.63f, 17.5f)
                quadTo(3.1f, 16.7f, 2.74f, 15.85f)
                reflectiveQuadTo(2.18f, 14.05f)
                quadToRelative(-0.1f, -0.4f, 0.16f, -0.72f)
                reflectiveQuadTo(3.03f, 13f)
                reflectiveQuadToRelative(0.76f, 0.27f)
                reflectiveQuadTo(4.25f, 14f)
                close()
                moveTo(5.1f, 7.9f)
                quadTo(4.83f, 8.38f, 4.61f, 8.9f)
                reflectiveQuadTo(4.25f, 10f)
                quadTo(4.13f, 10.45f, 3.79f, 10.73f)
                reflectiveQuadTo(3.03f, 11f)
                reflectiveQuadTo(2.34f, 10.7f)
                quadTo(2.08f, 10.4f, 2.18f, 10f)
                quadTo(2.38f, 9.02f, 2.75f, 8.13f)
                quadTo(3.13f, 7.22f, 3.65f, 6.47f)
                quadTo(3.88f, 6.15f, 4.28f, 6.14f)
                reflectiveQuadTo(4.95f, 6.4f)
                quadTo(5.23f, 6.68f, 5.28f, 7.1f)
                reflectiveQuadTo(5.1f, 7.9f)
                close()
                moveTo(7.88f, 18.85f)
                quadToRelative(0.5f, 0.3f, 1.03f, 0.52f)
                reflectiveQuadToRelative(1.08f, 0.38f)
                quadToRelative(0.42f, 0.13f, 0.7f, 0.45f)
                reflectiveQuadToRelative(0.28f, 0.75f)
                reflectiveQuadToRelative(-0.3f, 0.68f)
                reflectiveQuadTo(9.95f, 21.8f)
                quadTo(9.03f, 21.6f, 8.16f, 21.25f)
                reflectiveQuadTo(6.5f, 20.38f)
                quadTo(6.15f, 20.15f, 6.11f, 19.74f)
                reflectiveQuadTo(6.35f, 19.02f)
                quadToRelative(0.3f, -0.3f, 0.72f, -0.35f)
                reflectiveQuadToRelative(0.8f, 0.18f)
                close()
                moveTo(10.03f, 4.25f)
                quadTo(9.48f, 4.4f, 8.96f, 4.61f)
                reflectiveQuadTo(7.95f, 5.13f)
                quadTo(7.55f, 5.35f, 7.11f, 5.31f)
                quadTo(6.68f, 5.27f, 6.38f, 4.97f)
                quadTo(6.08f, 4.67f, 6.1f, 4.27f)
                reflectiveQuadTo(6.48f, 3.65f)
                quadTo(7.3f, 3.13f, 8.19f, 2.76f)
                quadTo(9.08f, 2.4f, 10.03f, 2.2f)
                quadTo(10.4f, 2.13f, 10.7f, 2.38f)
                reflectiveQuadTo(11f, 3.05f)
                reflectiveQuadTo(10.73f, 3.8f)
                quadToRelative(-0.28f, 0.33f, -0.7f, 0.45f)
                close()
                moveToRelative(6.05f, 14.63f)
                quadToRelative(0.38f, -0.23f, 0.81f, -0.19f)
                reflectiveQuadToRelative(0.74f, 0.34f)
                quadToRelative(0.3f, 0.3f, 0.28f, 0.71f)
                reflectiveQuadToRelative(-0.38f, 0.61f)
                quadToRelative(-0.8f, 0.52f, -1.7f, 0.89f)
                reflectiveQuadTo(13.98f, 21.8f)
                quadToRelative(-0.4f, 0.07f, -0.71f, -0.18f)
                reflectiveQuadTo(12.95f, 20.95f)
                reflectiveQuadTo(13.24f, 20.2f)
                reflectiveQuadToRelative(0.71f, -0.45f)
                quadToRelative(0.57f, -0.15f, 1.1f, -0.36f)
                quadToRelative(0.53f, -0.21f, 1.02f, -0.51f)
                close()
                moveTo(13.98f, 4.25f)
                quadTo(13.55f, 4.13f, 13.28f, 3.8f)
                reflectiveQuadTo(13f, 3.05f)
                quadTo(13f, 2.63f, 13.3f, 2.38f)
                reflectiveQuadTo(13.98f, 2.2f)
                quadToRelative(0.95f, 0.2f, 1.85f, 0.56f)
                reflectiveQuadToRelative(1.7f, 0.89f)
                quadToRelative(0.35f, 0.23f, 0.38f, 0.63f)
                reflectiveQuadToRelative(-0.25f, 0.7f)
                quadToRelative(-0.3f, 0.3f, -0.73f, 0.35f)
                reflectiveQuadTo(16.1f, 5.15f)
                quadTo(15.58f, 4.85f, 15.05f, 4.63f)
                reflectiveQuadTo(13.98f, 4.25f)
                close()
                moveToRelative(5.77f, 9.73f)
                quadToRelative(0.13f, -0.43f, 0.46f, -0.7f)
                reflectiveQuadTo(20.98f, 13f)
                reflectiveQuadToRelative(0.69f, 0.32f)
                reflectiveQuadToRelative(0.16f, 0.72f)
                quadTo(21.63f, 15f, 21.24f, 15.88f)
                reflectiveQuadTo(20.35f, 17.5f)
                quadToRelative(-0.23f, 0.32f, -0.63f, 0.35f)
                reflectiveQuadTo(19.05f, 17.6f)
                quadTo(18.78f, 17.33f, 18.73f, 16.89f)
                reflectiveQuadTo(18.9f, 16.08f)
                quadToRelative(0.27f, -0.5f, 0.49f, -1.01f)
                reflectiveQuadToRelative(0.36f, -1.09f)
                close()
                moveTo(18.9f, 7.9f)
                quadTo(18.68f, 7.52f, 18.73f, 7.1f)
                quadTo(18.78f, 6.68f, 19.05f, 6.4f)
                quadTo(19.33f, 6.13f, 19.73f, 6.15f)
                quadToRelative(0.4f, 0.03f, 0.63f, 0.35f)
                quadToRelative(0.55f, 0.8f, 0.93f, 1.67f)
                reflectiveQuadTo(21.85f, 10f)
                quadToRelative(0.07f, 0.4f, -0.19f, 0.7f)
                reflectiveQuadTo(20.98f, 11f)
                reflectiveQuadTo(20.21f, 10.73f)
                reflectiveQuadTo(19.75f, 10f)
                quadTo(19.6f, 9.42f, 19.39f, 8.9f)
                quadTo(19.18f, 8.38f, 18.9f, 7.9f)
                close()
            }
        }.build().also { _arrowUploadCircle = it }





    val ArrowUploadArrow: ImageVector
        get() = _arrowUploadArrow ?: ImageVector.Builder(
            name = "arrow_upload_arrow",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(PaletteInk)) {
                moveTo(11.3f, 17f)
                curveTo(11.3f, 17.4f, 11.6f, 17.7f, 12f, 17.7f)
                curveTo(12.4f, 17.7f, 12.7f, 17.4f, 12.7f, 17f)
                verticalLineTo(10.4f)
                lineTo(14.9f, 12.6f)
                curveTo(15.2f, 12.9f, 15.7f, 12.9f, 16f, 12.6f)
                curveTo(16.3f, 12.3f, 16.3f, 11.8f, 16f, 11.5f)
                lineTo(12.7f, 8.2f)
                curveTo(12.3f, 7.8f, 11.7f, 7.8f, 11.3f, 8.2f)
                lineTo(8f, 11.5f)
                curveTo(7.7f, 11.8f, 7.7f, 12.3f, 8f, 12.6f)
                curveTo(8.3f, 12.9f, 8.8f, 12.9f, 9.1f, 12.6f)
                lineTo(11.3f, 10.4f)
                verticalLineTo(17f)
                close()
            }
        }.build().also { _arrowUploadArrow = it }





    val ArrowDownloadArrow: ImageVector
        get() = _arrowDownloadArrow ?: ImageVector.Builder(
            name = "arrow_download_arrow",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(PaletteInk)) {
                moveTo(12.7f, 7f)
                curveTo(12.7f, 6.6f, 12.4f, 6.3f, 12f, 6.3f)
                curveTo(11.6f, 6.3f, 11.3f, 6.6f, 11.3f, 7f)
                verticalLineTo(13.6f)
                lineTo(9.1f, 11.4f)
                curveTo(8.8f, 11.1f, 8.3f, 11.1f, 8f, 11.4f)
                curveTo(7.7f, 11.7f, 7.7f, 12.2f, 8f, 12.5f)
                lineTo(11.3f, 15.8f)
                curveTo(11.7f, 16.2f, 12.3f, 16.2f, 12.7f, 15.8f)
                lineTo(16f, 12.5f)
                curveTo(16.3f, 12.2f, 16.3f, 11.7f, 16f, 11.4f)
                curveTo(15.7f, 11.1f, 15.2f, 11.1f, 14.9f, 11.4f)
                lineTo(12.7f, 13.6f)
                verticalLineTo(7f)
                close()
            }
        }.build().also { _arrowDownloadArrow = it }





    val Battery1: ImageVector
        get() = _battery1 ?: ImageVector.Builder(
            name = "battery_1",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 18f)
                quadTo(2.75f, 18f, 1.88f, 17.13f)
                reflectiveQuadTo(1f, 15f)
                verticalLineTo(9f)
                quadTo(1f, 7.75f, 1.88f, 6.88f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineTo(17.5f)
                quadToRelative(1.25f, 0f, 2.13f, 0.88f)
                reflectiveQuadTo(20.5f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 1.25f, -0.88f, 2.13f)
                reflectiveQuadTo(17.5f, 18f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 16f)
                horizontalLineTo(17.5f)
                quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                reflectiveQuadTo(18.5f, 15f)
                verticalLineTo(9f)
                quadToRelative(0f, -0.43f, -0.29f, -0.71f)
                reflectiveQuadTo(17.5f, 8f)
                horizontalLineTo(4f)
                quadTo(3.58f, 8f, 3.29f, 8.29f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                reflectiveQuadTo(4f, 16f)
                close()
                moveTo(21.5f, 14.5f)
                verticalLineToRelative(-5f)
                horizontalLineTo(22f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(23f, 10.5f)
                verticalLineToRelative(3f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(22f, 14.5f)
                horizontalLineTo(21.5f)
                close()
                moveTo(4.29f, 14.71f)
                quadTo(4f, 14.43f, 4f, 14f)
                verticalLineTo(10f)
                quadTo(4f, 9.57f, 4.29f, 9.29f)
                reflectiveQuadTo(5f, 9f)
                reflectiveQuadTo(5.71f, 9.29f)
                reflectiveQuadTo(6f, 10f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(5f, 15f)
                quadTo(4.58f, 15f, 4.29f, 14.71f)
                close()
            }
        }.build().also { _battery1 = it }





    val Battery2: ImageVector
        get() = _battery2 ?: ImageVector.Builder(
            name = "battery_2",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 18f)
                quadTo(2.75f, 18f, 1.88f, 17.13f)
                reflectiveQuadTo(1f, 15f)
                verticalLineTo(9f)
                quadTo(1f, 7.75f, 1.88f, 6.88f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineTo(17.5f)
                quadToRelative(1.25f, 0f, 2.13f, 0.88f)
                reflectiveQuadTo(20.5f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 1.25f, -0.88f, 2.13f)
                reflectiveQuadTo(17.5f, 18f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 16f)
                horizontalLineTo(17.5f)
                quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                reflectiveQuadTo(18.5f, 15f)
                verticalLineTo(9f)
                quadToRelative(0f, -0.43f, -0.29f, -0.71f)
                reflectiveQuadTo(17.5f, 8f)
                horizontalLineTo(4f)
                quadTo(3.58f, 8f, 3.29f, 8.29f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                reflectiveQuadTo(4f, 16f)
                close()
                moveTo(21.5f, 14.5f)
                verticalLineToRelative(-5f)
                horizontalLineTo(22f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(23f, 10.5f)
                verticalLineToRelative(3f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(22f, 14.5f)
                horizontalLineTo(21.5f)
                close()
                moveTo(4f, 14f)
                verticalLineTo(10f)
                quadTo(4f, 9.57f, 4.29f, 9.29f)
                reflectiveQuadTo(5f, 9f)
                horizontalLineTo(7f)
                quadTo(7.43f, 9f, 7.71f, 9.29f)
                reflectiveQuadTo(8f, 10f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(7f, 15f)
                horizontalLineTo(5f)
                quadTo(4.58f, 15f, 4.29f, 14.71f)
                reflectiveQuadTo(4f, 14f)
                close()
            }
        }.build().also { _battery2 = it }





    val Battery3: ImageVector
        get() = _battery3 ?: ImageVector.Builder(
            name = "battery_3",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 18f)
                quadTo(2.75f, 18f, 1.88f, 17.13f)
                reflectiveQuadTo(1f, 15f)
                verticalLineTo(9f)
                quadTo(1f, 7.75f, 1.88f, 6.88f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineTo(17.5f)
                quadToRelative(1.25f, 0f, 2.13f, 0.88f)
                reflectiveQuadTo(20.5f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 1.25f, -0.88f, 2.13f)
                reflectiveQuadTo(17.5f, 18f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 16f)
                horizontalLineTo(17.5f)
                quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                reflectiveQuadTo(18.5f, 15f)
                verticalLineTo(9f)
                quadToRelative(0f, -0.43f, -0.29f, -0.71f)
                reflectiveQuadTo(17.5f, 8f)
                horizontalLineTo(4f)
                quadTo(3.58f, 8f, 3.29f, 8.29f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                reflectiveQuadTo(4f, 16f)
                close()
                moveTo(21.5f, 14.5f)
                verticalLineToRelative(-5f)
                horizontalLineTo(22f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(23f, 10.5f)
                verticalLineToRelative(3f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(22f, 14.5f)
                horizontalLineTo(21.5f)
                close()
                moveTo(4f, 14f)
                verticalLineTo(10f)
                quadTo(4f, 9.57f, 4.29f, 9.29f)
                reflectiveQuadTo(5f, 9f)
                horizontalLineTo(9f)
                quadTo(9.43f, 9f, 9.71f, 9.29f)
                reflectiveQuadTo(10f, 10f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(9f, 15f)
                horizontalLineTo(5f)
                quadTo(4.58f, 15f, 4.29f, 14.71f)
                reflectiveQuadTo(4f, 14f)
                close()
            }
        }.build().also { _battery3 = it }





    val Battery4: ImageVector
        get() = _battery4 ?: ImageVector.Builder(
            name = "battery_4",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 18f)
                quadTo(2.75f, 18f, 1.88f, 17.13f)
                reflectiveQuadTo(1f, 15f)
                verticalLineTo(9f)
                quadTo(1f, 7.75f, 1.88f, 6.88f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineTo(17.5f)
                quadToRelative(1.25f, 0f, 2.13f, 0.88f)
                reflectiveQuadTo(20.5f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 1.25f, -0.88f, 2.13f)
                reflectiveQuadTo(17.5f, 18f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 16f)
                horizontalLineTo(17.5f)
                quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                reflectiveQuadTo(18.5f, 15f)
                verticalLineTo(9f)
                quadToRelative(0f, -0.43f, -0.29f, -0.71f)
                reflectiveQuadTo(17.5f, 8f)
                horizontalLineTo(4f)
                quadTo(3.58f, 8f, 3.29f, 8.29f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                reflectiveQuadTo(4f, 16f)
                close()
                moveTo(21.5f, 14.5f)
                verticalLineToRelative(-5f)
                horizontalLineTo(22f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(23f, 10.5f)
                verticalLineToRelative(3f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(22f, 14.5f)
                horizontalLineTo(21.5f)
                close()
                moveTo(4f, 14f)
                verticalLineTo(10f)
                quadTo(4f, 9.57f, 4.29f, 9.29f)
                reflectiveQuadTo(5f, 9f)
                horizontalLineToRelative(6f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(12f, 10f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(11f, 15f)
                horizontalLineTo(5f)
                quadTo(4.58f, 15f, 4.29f, 14.71f)
                reflectiveQuadTo(4f, 14f)
                close()
            }
        }.build().also { _battery4 = it }





    val Battery5: ImageVector
        get() = _battery5 ?: ImageVector.Builder(
            name = "battery_5",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 18f)
                quadTo(2.75f, 18f, 1.88f, 17.13f)
                reflectiveQuadTo(1f, 15f)
                verticalLineTo(9f)
                quadTo(1f, 7.75f, 1.88f, 6.88f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineTo(17.5f)
                quadToRelative(1.25f, 0f, 2.13f, 0.88f)
                reflectiveQuadTo(20.5f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 1.25f, -0.88f, 2.13f)
                reflectiveQuadTo(17.5f, 18f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 16f)
                horizontalLineTo(17.5f)
                quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                reflectiveQuadTo(18.5f, 15f)
                verticalLineTo(9f)
                quadToRelative(0f, -0.43f, -0.29f, -0.71f)
                reflectiveQuadTo(17.5f, 8f)
                horizontalLineTo(4f)
                quadTo(3.58f, 8f, 3.29f, 8.29f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                reflectiveQuadTo(4f, 16f)
                close()
                moveTo(21.5f, 14.5f)
                verticalLineToRelative(-5f)
                horizontalLineTo(22f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(23f, 10.5f)
                verticalLineToRelative(3f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(22f, 14.5f)
                horizontalLineTo(21.5f)
                close()
                moveTo(4f, 14f)
                verticalLineTo(10f)
                quadTo(4f, 9.57f, 4.29f, 9.29f)
                reflectiveQuadTo(5f, 9f)
                horizontalLineToRelative(8f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(14f, 10f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(13f, 15f)
                horizontalLineTo(5f)
                quadTo(4.58f, 15f, 4.29f, 14.71f)
                reflectiveQuadTo(4f, 14f)
                close()
            }
        }.build().also { _battery5 = it }





    val BatteryFull: ImageVector
        get() = _batteryFull ?: ImageVector.Builder(
            name = "battery_full",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 18f)
                quadTo(2.75f, 18f, 1.88f, 17.13f)
                reflectiveQuadTo(1f, 15f)
                verticalLineTo(9f)
                quadTo(1f, 7.75f, 1.88f, 6.88f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineTo(17.5f)
                quadToRelative(1.25f, 0f, 2.13f, 0.88f)
                reflectiveQuadTo(20.5f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 1.25f, -0.88f, 2.13f)
                reflectiveQuadTo(17.5f, 18f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 16f)
                horizontalLineTo(17.5f)
                quadToRelative(0.43f, 0f, 0.71f, -0.29f)
                reflectiveQuadTo(18.5f, 15f)
                verticalLineTo(9f)
                quadToRelative(0f, -0.43f, -0.29f, -0.71f)
                reflectiveQuadTo(17.5f, 8f)
                horizontalLineTo(4f)
                quadTo(3.58f, 8f, 3.29f, 8.29f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                reflectiveQuadTo(4f, 16f)
                close()
                moveTo(21.5f, 14.5f)
                verticalLineToRelative(-5f)
                horizontalLineTo(22f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(23f, 10.5f)
                verticalLineToRelative(3f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(22f, 14.5f)
                horizontalLineTo(21.5f)
                close()
                moveTo(4f, 14f)
                verticalLineTo(10f)
                quadTo(4f, 9.57f, 4.29f, 9.29f)
                reflectiveQuadTo(5f, 9f)
                horizontalLineTo(16.5f)
                quadToRelative(0.43f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(17.5f, 10f)
                verticalLineToRelative(4f)
                quadToRelative(0f, 0.42f, -0.29f, 0.71f)
                reflectiveQuadTo(16.5f, 15f)
                horizontalLineTo(5f)
                quadTo(4.58f, 15f, 4.29f, 14.71f)
                reflectiveQuadTo(4f, 14f)
                close()
            }
        }.build().also { _batteryFull = it }






    val BatteryCharging: ImageVector
        get() = _batteryCharging ?: ImageVector.Builder(
            name = "battery_charging",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(
                fill = SolidColor(PaletteInk),
                fillAlpha = 1f,
                stroke = null,
                strokeAlpha = 1f,
                strokeLineWidth = 1f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                strokeLineMiter = 1f,
                pathFillType = PathFillType.NonZero,
            ) {
                moveTo(4f, 18f)
                quadTo(2.75f, 18f, 1.88f, 17.13f)
                reflectiveQuadTo(1f, 15f)
                verticalLineTo(9f)
                quadTo(1f, 7.75f, 1.88f, 6.88f)
                reflectiveQuadTo(4f, 6f)
                horizontalLineTo(15.45f)
                quadToRelative(0.42f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(16.45f, 7f)
                reflectiveQuadTo(16.16f, 7.71f)
                reflectiveQuadTo(15.45f, 8f)
                horizontalLineTo(4f)
                quadTo(3.58f, 8f, 3.29f, 8.29f)
                reflectiveQuadTo(3f, 9f)
                verticalLineToRelative(6f)
                quadToRelative(0f, 0.42f, 0.29f, 0.71f)
                reflectiveQuadTo(4f, 16f)
                horizontalLineTo(14.45f)
                quadToRelative(0.42f, 0f, 0.71f, 0.29f)
                reflectiveQuadTo(15.45f, 17f)
                reflectiveQuadToRelative(-0.29f, 0.71f)
                reflectiveQuadTo(14.45f, 18f)
                horizontalLineTo(4f)
                close()
                moveTo(4f, 14f)
                verticalLineTo(10f)
                quadTo(4f, 9.57f, 4.29f, 9.29f)
                reflectiveQuadTo(5f, 9f)
                horizontalLineToRelative(8.58f)
                quadToRelative(0.65f, 0f, 0.91f, 0.56f)
                reflectiveQuadToRelative(-0.14f, 1.06f)
                lineToRelative(-2.9f, 3.63f)
                quadTo(11.18f, 14.6f, 10.76f, 14.8f)
                reflectiveQuadTo(9.9f, 15f)
                horizontalLineTo(5f)
                quadTo(4.58f, 15f, 4.29f, 14.71f)
                reflectiveQuadTo(4f, 14f)
                close()
                moveToRelative(14.15f, 3.07f)
                quadToRelative(-0.13f, 0.15f, -0.31f, 0.07f)
                quadTo(17.65f, 17.08f, 17.7f, 16.88f)
                lineTo(18.38f, 13f)
                horizontalLineTo(16.05f)
                quadToRelative(-0.32f, 0f, -0.46f, -0.28f)
                reflectiveQuadTo(15.65f, 12.2f)
                lineToRelative(4.2f, -5.27f)
                quadTo(19.98f, 6.77f, 20.16f, 6.85f)
                quadToRelative(0.19f, 0.08f, 0.14f, 0.28f)
                lineTo(19.63f, 11f)
                horizontalLineToRelative(2.33f)
                quadToRelative(0.32f, 0f, 0.46f, 0.27f)
                reflectiveQuadTo(22.35f, 11.8f)
                lineToRelative(-4.2f, 5.28f)
                close()
            }
        }.build().also { _batteryCharging = it }





    val Google: ImageVector
        get() = _google ?: ImageVector.Builder(
            name = "google",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        ).apply {
            path(fill = SolidColor(PaletteAccent)) {
                moveTo(23.49f, 12.27f)
                curveTo(23.49f, 11.48f, 23.42f, 10.73f, 23.3f, 10f)
                horizontalLineTo(12f)
                verticalLineToRelative(4.51f)
                horizontalLineToRelative(6.5f)
                curveTo(18.22f, 15.67f, 17.5f, 16.73f, 16.5f, 17.39f)
                verticalLineToRelative(2.98f)
                horizontalLineToRelative(3.24f)
                curveTo(21.64f, 18.58f, 23.49f, 15.68f, 23.49f, 12.27f)
                close()
            }
            path(fill = SolidColor(PaletteGray)) {
                moveTo(12f, 24f)
                curveTo(15.24f, 24f, 17.96f, 22.93f, 19.74f, 20.37f)
                lineToRelative(-3.24f, -2.98f)
                curveTo(15.54f, 18.06f, 13.94f, 18.5f, 12f, 18.5f)
                curveTo(8.87f, 18.5f, 6.23f, 16.38f, 5.28f, 13.53f)
                horizontalLineTo(1.92f)
                verticalLineToRelative(3.11f)
                curveTo(3.91f, 20.59f, 7.73f, 24f, 12f, 24f)
                close()
            }
            path(fill = SolidColor(PaletteGray)) {
                moveTo(5.28f, 13.53f)
                curveTo(5.03f, 12.78f, 4.89f, 11.99f, 4.89f, 11.16f)
                curveTo(4.89f, 10.33f, 5.03f, 9.54f, 5.28f, 8.79f)
                verticalLineTo(5.68f)
                horizontalLineTo(1.92f)
                curveTo(1.1f, 7.33f, 0.63f, 9.19f, 0.63f, 11.16f)
                curveTo(0.63f, 13.13f, 1.1f, 14.99f, 1.92f, 16.64f)
                lineToRelative(3.36f, -3.11f)
                close()
            }
            path(fill = SolidColor(PaletteGray)) {
                moveTo(12f, 4.32f)
                curveTo(13.76f, 4.32f, 15.34f, 4.93f, 16.59f, 6.13f)
                lineToRelative(3.24f, -3.24f)
                curveTo(17.96f, 0.88f, 15.24f, 0f, 12f, 0f)
                curveTo(7.73f, 0f, 3.91f, 3.41f, 1.92f, 7.55f)
                lineToRelative(3.36f, 3.11f)
                curveTo(6.23f, 7.92f, 8.87f, 5.8f, 12f, 5.8f)
                close()
            }
        }.build().also { _google = it }

    private var _accountCircle: ImageVector? = null
    private var _article: ImageVector? = null
    private var _check: ImageVector? = null
    private var _checkCircle: ImageVector? = null
    private var _checkCircleOutlined: ImageVector? = null
    private var _close: ImageVector? = null
    private var _computer: ImageVector? = null
    private var _delete: ImageVector? = null
    private var _devices: ImageVector? = null
    private var _expandMore: ImageVector? = null
    private var _fileDownload: ImageVector? = null
    private var _fileUpload: ImageVector? = null
    private var _filterList: ImageVector? = null
    private var _folder: ImageVector? = null
    private var _gridView: ImageVector? = null
    private var _history: ImageVector? = null
    private var _inventory: ImageVector? = null
    private var _iosShare: ImageVector? = null
    private var _moreVert: ImageVector? = null
    private var _musicNote: ImageVector? = null
    private var _notifications: ImageVector? = null
    private var _pause: ImageVector? = null
    private var _photo: ImageVector? = null
    private var _photoCamera: ImageVector? = null
    private var _pin: ImageVector? = null
    private var _playArrow: ImageVector? = null
    private var _qrCodeScanner: ImageVector? = null
    private var _search: ImageVector? = null
    private var _send: ImageVector? = null
    private var _smartphone: ImageVector? = null
    private var _sort: ImageVector? = null
    private var _tune: ImageVector? = null
    private var _videoCamera: ImageVector? = null
    private var _viewList: ImageVector? = null
    private var _wifi: ImageVector? = null
    private var _arrowUploadCircle: ImageVector? = null
    private var _arrowUploadArrow: ImageVector? = null
    private var _arrowDownloadArrow: ImageVector? = null
    private var _battery1: ImageVector? = null
    private var _battery2: ImageVector? = null
    private var _battery3: ImageVector? = null
    private var _battery4: ImageVector? = null
    private var _battery5: ImageVector? = null
    private var _batteryFull: ImageVector? = null
    private var _batteryCharging: ImageVector? = null
    private var _google: ImageVector? = null
}
