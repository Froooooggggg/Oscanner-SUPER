package dev.olaf.oscanner.core.imaging

import org.junit.Assert.assertEquals
import org.junit.Test
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Point
import org.opencv.imgproc.Imgproc

class BookSplitterTest {

    @Test
    fun findsShadowedGutter() {
        // Bright pages with a dark gutter at 55%.
        val profile = DoubleArray(200) { i -> if (i in 106..114) 120.0 else 230.0 }
        assertEquals(0.55, BookSplitter.valley(profile), 0.02)
    }

    @Test
    fun ignoresGutterOutsideTheMiddle() {
        // A dark page edge at 10% is not a spine.
        val profile = DoubleArray(200) { i -> if (i < 25) 60.0 else 230.0 }
        assertEquals(0.5, BookSplitter.valley(profile), 1e-9)
    }

    @Test
    fun flatSpreadSplitsInTheMiddle() {
        val profile = DoubleArray(200) { 228.0 + (it % 3) }
        assertEquals(0.5, BookSplitter.valley(profile), 1e-9)
    }

    @Test
    fun followsSlopingFoldDespiteOneDarkIllustration() {
        nu.pattern.OpenCV.loadLocally()
        val page = Mat(500, 900, CvType.CV_8UC1, Scalar(230.0))
        try {
            Imgproc.line(page, Point(390.0, 0.0), Point(510.0, 499.0), Scalar(130.0), 18)
            Imgproc.rectangle(page, Point(350.0, 230.0), Point(540.0, 270.0), Scalar(40.0), -1)
            val (top, bottom) = BookSplitter.spineEnds(page)
            assertEquals(390.0 / 900, top, 0.025)
            assertEquals(510.0 / 900, bottom, 0.025)
        } finally {
            page.release()
        }
    }
}
