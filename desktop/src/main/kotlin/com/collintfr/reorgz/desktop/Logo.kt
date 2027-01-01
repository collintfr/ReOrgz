package com.collintfr.reorgz.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp

/** The app's sign for the window, the same as in com.collintfr.reorgz.svg. */
val LOGO: ImageVector = ImageVector.Builder("ReOrgz", 48.dp, 48.dp, 48f, 48f)
    .addPath(addPathNodes("M13 2h22a11 11 0 0 1 11 11v22a11 11 0 0 1-11 11H13A11 11 0 0 1 2 35V13A11 11 0 0 1 13 2z"), fill = SolidColor(Color.Black))
    .group(scaleX = 1.45f, scaleY = 1.45f, translationX = 6.6f, translationY = 6.6f) {
        addPath(addPathNodes("M12 2l2.2 6.2 6.3-1.7-4.1 5.5 4.1 5.5-6.3-1.7L12 22l-2.2-6.2-6.3 1.7L7.6 12 3.5 6.5l6.3 1.7z"), fill = SolidColor(Color(0xFF4ADE80)))
    }.build()
