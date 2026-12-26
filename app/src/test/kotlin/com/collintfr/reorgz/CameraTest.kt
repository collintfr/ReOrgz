package com.collintfr.reorgz

import com.collintfr.reorgz.camera.CodeReader
import com.collintfr.reorgz.camera.GUIDE_SHARE
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.google.zxing.common.BitMatrix
import org.junit.Test
import kotlin.test.assertEquals

class CameraTest {
    private val width = 640
    private val height = 480
    private val rowStride = 672

    /** What the camera sees: one code in the middle of a white wall, or only the wall. */
    private fun picture(code: BitMatrix? = null, isTurned: Boolean = false, isDark: Boolean = false) = ByteArray(rowStride * height) { i ->
        val x = i % rowStride - width / 2 + 150
        val y = i / rowStride - height / 2 + 150
        val isBlack = code != null && x in 0 until 300 && y in 0 until 300 && if (isTurned) code[y, x] else code[x, y]
        if (isBlack != isDark) 20 else -36
    }

    /** The first frame has no code in it when you open the camera and then point it. That stopped the app. */
    @Test
    fun `the camera waits for a code, and reads it upright, on its side or in white on black`() {
        val reader = CodeReader(careful = false) {}
        fun read(gray: ByteArray) = reader.find(gray, rowStride, width, height)?.first
        check(minOf(width, height) * GUIDE_SHARE > 300)
        assertEquals(null, read(picture()))
        val link = "reorgz:http://100.64.0.7:8630#a-long-token-for-this-test-only"
        val square = MultiFormatWriter().encode(link, BarcodeFormat.QR_CODE, 300, 300)
        assertEquals(listOf(link, link), listOf(read(picture(square)), read(picture(square, isDark = true))))
        val stripes = MultiFormatWriter().encode("4006381333931", BarcodeFormat.EAN_13, 300, 300)
        assertEquals(listOf("4006381333931", "4006381333931"), listOf(read(picture(stripes)), read(picture(stripes, isTurned = true))))
    }
}
