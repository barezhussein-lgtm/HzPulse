package com.example.ui

import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Immutable
enum class AdaptiveWidthClass {
    COMPACT,
    MEDIUM,
    EXPANDED
}

@Immutable
enum class AdaptiveHeightClass {
    COMPACT,
    MEDIUM,
    EXPANDED
}

/**
 * Container-driven adaptive layout descriptor supporting narrow foldable cover screens (< 380 dp),
 * standard portrait phones, rotated compact-height landscape phones (< 480 dp height),
 * unfolded foldables (>= 680 dp two-pane canonical layout), and large tablets (>= 840 dp).
 */
@Immutable
data class AdaptiveLayoutInfo(
    val widthDp: Int,
    val heightDp: Int,
    val widthClass: AdaptiveWidthClass,
    val heightClass: AdaptiveHeightClass,
    val isNarrowCoverScreen: Boolean,
    val isLandscape: Boolean,
    val isCompactHeight: Boolean,
    val useNavRail: Boolean,
    val useTwoPaneControl: Boolean,
    val horizontalPaddingDp: Int,
    val sectionSpacingDp: Int,
    val paneGutterDp: Int,
    val fixedProfileColumns: Int,
    val singlePaneMaxWidthDp: Int,
    val twoPaneMaxWidthDp: Int
) {
    val horizontalPadding: Dp get() = horizontalPaddingDp.dp
    val sectionSpacing: Dp get() = sectionSpacingDp.dp
    val paneGutter: Dp get() = paneGutterDp.dp
    val singlePaneMaxWidth: Dp get() = singlePaneMaxWidthDp.dp
    val twoPaneMaxWidth: Dp get() = twoPaneMaxWidthDp.dp

    companion object {
        val Default = fromDimensions(widthDp = 412, heightDp = 915)

        fun fromDimensions(widthDp: Int, heightDp: Int): AdaptiveLayoutInfo {
            val safeW = widthDp.coerceAtLeast(240)
            val safeH = heightDp.coerceAtLeast(240)

            val widthClass = when {
                safeW >= 840 -> AdaptiveWidthClass.EXPANDED
                safeW >= 600 -> AdaptiveWidthClass.MEDIUM
                else -> AdaptiveWidthClass.COMPACT
            }
            val heightClass = when {
                safeH >= 900 -> AdaptiveHeightClass.EXPANDED
                safeH >= 480 -> AdaptiveHeightClass.MEDIUM
                else -> AdaptiveHeightClass.COMPACT
            }

            val isNarrowCoverScreen = safeW < 380
            val isLandscape = safeW > safeH
            val isCompactHeight = heightClass == AdaptiveHeightClass.COMPACT

            // Use a side navigation rail on wide screens (foldables/tablets) AND on rotated phones
            // with compact vertical height so content gets maximum vertical breathing room.
            val useNavRail = widthClass != AdaptiveWidthClass.COMPACT || isCompactHeight

            // Canonical two-pane Control layout activates on unfolded foldables, landscape phones,
            // and tablets (>= 680 dp total container width).
            val useTwoPaneControl = safeW >= 680

            val horizontalPaddingDp = when {
                isNarrowCoverScreen -> 12
                widthClass == AdaptiveWidthClass.EXPANDED -> 20
                else -> 16
            }
            val sectionSpacingDp = if (isNarrowCoverScreen || isCompactHeight) 12 else 14
            val paneGutterDp = if (widthClass == AdaptiveWidthClass.EXPANDED) 20 else 16

            val fixedProfileColumns = if (useTwoPaneControl) {
                val railAllowance = if (useNavRail) 80 else 0
                val contentWidth = (safeW - railAllowance - horizontalPaddingDp * 2 - paneGutterDp).coerceAtLeast(320)
                val rightPaneWidth = (contentWidth * 0.55f).toInt()
                if (rightPaneWidth >= 440) 3 else 2
            } else {
                if (safeW >= 540) 3 else 2
            }

            return AdaptiveLayoutInfo(
                widthDp = safeW,
                heightDp = safeH,
                widthClass = widthClass,
                heightClass = heightClass,
                isNarrowCoverScreen = isNarrowCoverScreen,
                isLandscape = isLandscape,
                isCompactHeight = isCompactHeight,
                useNavRail = useNavRail,
                useTwoPaneControl = useTwoPaneControl,
                horizontalPaddingDp = horizontalPaddingDp,
                sectionSpacingDp = sectionSpacingDp,
                paneGutterDp = paneGutterDp,
                fixedProfileColumns = fixedProfileColumns,
                singlePaneMaxWidthDp = 880,
                twoPaneMaxWidthDp = 1240
            )
        }
    }
}
