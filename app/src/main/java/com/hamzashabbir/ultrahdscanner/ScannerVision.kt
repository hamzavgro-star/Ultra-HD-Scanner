package com.hamzashabbir.ultrahdscanner

import android.graphics.Bitmap
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * On-device document vision powered by the official OpenCV Android SDK.
 * All operations are local; no image is uploaded.
 */
object ScannerVision {
    @Volatile private var ready = false

    @Synchronized fun initialize(): Boolean {
        if (!ready) ready = try { OpenCVLoader.initLocal() } catch (_: Throwable) { false }
        return ready
    }

    fun autoCrop(input: Bitmap): Bitmap? {
        if (!initialize()) return null
        val rgba = Mat()
        val small = Mat()
        val gray = Mat()
        val blurred = Mat()
        val edges = Mat()
        val hierarchy = Mat()
        val contours = ArrayList<MatOfPoint>()
        try {
            Utils.bitmapToMat(input, rgba)
            val scale = min(1.0, 1100.0 / max(rgba.cols(), rgba.rows()))
            if (scale < 1.0) Imgproc.resize(rgba, small, Size(rgba.cols() * scale, rgba.rows() * scale)) else rgba.copyTo(small)
            Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.GaussianBlur(gray, blurred, Size(5.0, 5.0), 0.0)
            Imgproc.Canny(blurred, edges, 45.0, 140.0)
            val morphologyKernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
            try {
                Imgproc.dilate(edges, edges, morphologyKernel)
            } finally {
                morphologyKernel.release()
            }
            Imgproc.findContours(edges, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            var best: MatOfPoint2f? = null
            var bestArea = 0.0
            for (contour in contours) {
                val curve = MatOfPoint2f(*contour.toArray())
                val perimeter = Imgproc.arcLength(curve, true)
                val approx = MatOfPoint2f()
                Imgproc.approxPolyDP(curve, approx, perimeter * 0.02, true)
                val area = abs(Imgproc.contourArea(approx))
                if (approx.total() == 4L && area > bestArea && area > small.rows() * small.cols() * 0.12) {
                    best?.release()
                    best = approx
                    bestArea = area
                } else approx.release()
                curve.release()
            }
            val quad = best ?: return null
            val pts = quad.toArray()
            quad.release()
            val ordered = orderCorners(pts) ?: return null
            val sx = input.width.toDouble() / small.cols()
            val sy = input.height.toDouble() / small.rows()
            val srcPts = MatOfPoint2f(*ordered.map { Point(it.x * sx, it.y * sy) }.toTypedArray())
            val tl = ordered[0]; val tr = ordered[1]; val br = ordered[2]; val bl = ordered[3]
            val outW = max(distance(tl, tr), distance(bl, br)).toInt().coerceIn(300, input.width * 2)
            val outH = max(distance(tl, bl), distance(tr, br)).toInt().coerceIn(300, input.height * 2)
            val dstPts = MatOfPoint2f(Point(0.0, 0.0), Point((outW - 1).toDouble(), 0.0),
                Point((outW - 1).toDouble(), (outH - 1).toDouble()), Point(0.0, (outH - 1).toDouble()))
            val transform = Imgproc.getPerspectiveTransform(srcPts, dstPts)
            val warped = Mat()
            Imgproc.warpPerspective(rgba, warped, transform, Size(outW.toDouble(), outH.toDouble()),
                Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE)
            val result = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(warped, result)
            srcPts.release(); dstPts.release(); transform.release(); warped.release()
            return result
        } catch (_: Throwable) {
            return null
        } finally {
            rgba.release(); small.release(); gray.release(); blurred.release(); edges.release(); hierarchy.release()
            contours.forEach { it.release() }
        }
    }

    private fun orderCorners(points: Array<Point>): Array<Point>? {
        if (points.size != 4) return null
        val tl = points.minByOrNull { it.x + it.y } ?: return null
        val br = points.maxByOrNull { it.x + it.y } ?: return null
        val tr = points.minByOrNull { it.y - it.x } ?: return null
        val bl = points.maxByOrNull { it.y - it.x } ?: return null
        if (setOf(tl, tr, br, bl).size != 4) return null
        return arrayOf(tl, tr, br, bl)
    }

    private fun distance(a: Point, b: Point): Double {
        val dx = a.x - b.x; val dy = a.y - b.y
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }

    fun enhance(input: Bitmap): Bitmap? = process(input) { rgba, output ->
        val lab = Mat()
        val channels = ArrayList<Mat>()
        val clahe = Imgproc.createCLAHE(2.2, Size(8.0, 8.0))
        val smooth = Mat()
        val sharpened = Mat()
        try {
            val rgb = Mat()
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            rgb.release()
            Core.split(lab, channels)
            clahe.apply(channels[0], channels[0])
            Core.merge(channels, lab)
            val enhancedRgb = Mat()
            Imgproc.cvtColor(lab, enhancedRgb, Imgproc.COLOR_Lab2RGB)
            Imgproc.cvtColor(enhancedRgb, smooth, Imgproc.COLOR_RGB2RGBA)
            enhancedRgb.release()
            Imgproc.bilateralFilter(smooth, smooth, 5, 28.0, 28.0)
            val blur = Mat()
            Imgproc.GaussianBlur(smooth, blur, Size(0.0, 0.0), 1.1)
            Core.addWeighted(smooth, 1.55, blur, -0.55, 0.0, sharpened)
            sharpened.copyTo(output)
            blur.release()
        } finally {
            lab.release()
            channels.forEach { it.release() }
            smooth.release()
            sharpened.release()
            clahe.collectGarbage()
        }
    }

    fun magicColor(input: Bitmap): Bitmap? = process(input) { rgba, output ->
        val lab = Mat()
        val channels = ArrayList<Mat>()
        try {
            val rgb = Mat()
            Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
            Imgproc.cvtColor(rgb, lab, Imgproc.COLOR_RGB2Lab)
            rgb.release()
            Core.split(lab, channels)
            val clahe = Imgproc.createCLAHE(1.6, Size(8.0, 8.0))
            try {
                clahe.apply(channels[0], channels[0])
            } finally {
                clahe.collectGarbage()
            }
            Core.merge(channels, lab)
            val enhancedRgb = Mat()
            Imgproc.cvtColor(lab, enhancedRgb, Imgproc.COLOR_Lab2RGB)
            Imgproc.cvtColor(enhancedRgb, output, Imgproc.COLOR_RGB2RGBA)
            enhancedRgb.release()
        } finally { lab.release(); channels.forEach { it.release() } }
    }

    fun blackWhite(input: Bitmap): Bitmap? = process(input) { rgba, output ->
        val gray = Mat()
        val clean = Mat()
        try {
            Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.GaussianBlur(gray, clean, Size(3.0, 3.0), 0.0)
            Imgproc.adaptiveThreshold(clean, output, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C,
                Imgproc.THRESH_BINARY, 31, 12.0)
            Imgproc.cvtColor(output, output, Imgproc.COLOR_GRAY2RGBA)
        } finally { gray.release(); clean.release() }
    }

    private inline fun process(input: Bitmap, operation: (Mat, Mat) -> Unit): Bitmap? {
        if (!initialize()) return null
        val rgba = Mat()
        val output = Mat()
        try {
            Utils.bitmapToMat(input, rgba)
            operation(rgba, output)
            val result = Bitmap.createBitmap(output.cols(), output.rows(), Bitmap.Config.ARGB_8888)
            Utils.matToBitmap(output, result)
            return result
        } catch (_: Throwable) { return null }
        finally { rgba.release(); output.release() }
    }
}
