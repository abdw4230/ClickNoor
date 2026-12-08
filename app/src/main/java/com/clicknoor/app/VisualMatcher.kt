package com.clicknoor.app

import android.graphics.Bitmap
import android.graphics.PointF
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDMatch
import org.opencv.core.MatOfKeyPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.features2d.DescriptorMatcher
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc

/**
 * On-device visual target matcher:
 * ORB keypoints + Hamming KNN + Lowe ratio filtering + RANSAC homography.
 * Screen frames and reference images remain on the device.
 */
object VisualMatcher {
    @Volatile private var initialized = false

    @Synchronized
    private fun ensureOpenCv(): Boolean {
        if (initialized) return true
        return try {
            initialized = OpenCVLoader.initLocal()
            initialized
        } catch (_: Throwable) {
            false
        }
    }

    fun locate(screen: Bitmap, target: Bitmap): PointF? {
        if (!ensureOpenCv() || target.width < 18 || target.height < 18 ||
            target.width > screen.width || target.height > screen.height) return null

        val screenRgba = Mat()
        val targetRgba = Mat()
        val screenGray = Mat()
        val targetGray = Mat()
        val screenKeys = MatOfKeyPoint()
        val targetKeys = MatOfKeyPoint()
        val screenDescriptors = Mat()
        val targetDescriptors = Mat()
        val emptyMask = Mat()
        val homographyMask = Mat()
        val sourcePoints = MatOfPoint2f()
        val destinationPoints = MatOfPoint2f()
        val corners = MatOfPoint2f()
        val mappedCorners = MatOfPoint2f()
        val knn = ArrayList<MatOfDMatch>()

        try {
            Utils.bitmapToMat(screen, screenRgba)
            Utils.bitmapToMat(target, targetRgba)
            Imgproc.cvtColor(screenRgba, screenGray, Imgproc.COLOR_RGBA2GRAY)
            Imgproc.cvtColor(targetRgba, targetGray, Imgproc.COLOR_RGBA2GRAY)

            val orb = ORB.create(1400)
            orb.detectAndCompute(screenGray, emptyMask, screenKeys, screenDescriptors)
            orb.detectAndCompute(targetGray, emptyMask, targetKeys, targetDescriptors)
            if (screenDescriptors.empty() || targetDescriptors.empty() ||
                screenKeys.rows() < 5 || targetKeys.rows() < 5) return null

            val matcher = DescriptorMatcher.create(DescriptorMatcher.BRUTEFORCE_HAMMING)
            matcher.knnMatch(targetDescriptors, screenDescriptors, knn, 2)
            val good = ArrayList<org.opencv.core.DMatch>()
            for (pair in knn) {
                val matches = pair.toArray()
                if (matches.size >= 2 && matches[0].distance < 0.74f * matches[1].distance) {
                    good.add(matches[0])
                }
            }
            if (good.size < 6) return null

            val targetPoints = targetKeys.toArray()
            val screenPoints = screenKeys.toArray()
            val src = ArrayList<Point>()
            val dst = ArrayList<Point>()
            for (match in good) {
                src.add(targetPoints[match.queryIdx].pt)
                dst.add(screenPoints[match.trainIdx].pt)
            }
            sourcePoints.fromList(src)
            destinationPoints.fromList(dst)
            val homography = Calib3d.findHomography(
                sourcePoints, destinationPoints, Calib3d.RANSAC, 4.0, homographyMask
            )
            try {
                if (homography.empty()) return null
                val maskBytes = ByteArray(homographyMask.rows() * homographyMask.cols())
                homographyMask.get(0, 0, maskBytes)
                val inliers = maskBytes.count { (it.toInt() and 0xff) != 0 }
                if (inliers < 5 || inliers.toFloat() / good.size < 0.42f) return null

                corners.fromArray(
                    Point(0.0, 0.0),
                    Point(target.width.toDouble(), 0.0),
                    Point(target.width.toDouble(), target.height.toDouble()),
                    Point(0.0, target.height.toDouble())
                )
                Core.perspectiveTransform(corners, mappedCorners, homography)
                val points = mappedCorners.toArray()
                if (points.size != 4 || points.any { !it.x.isFinite() || !it.y.isFinite() }) return null
                val minX = points.minOf { it.x }
                val maxX = points.maxOf { it.x }
                val minY = points.minOf { it.y }
                val maxY = points.maxOf { it.y }
                val boxWidth = maxX - minX
                val boxHeight = maxY - minY
                if (boxWidth < 8.0 || boxHeight < 8.0 ||
                    boxWidth > screen.width * 0.8 || boxHeight > screen.height * 0.8) return null
                val centerX = points.map { it.x }.average()
                val centerY = points.map { it.y }.average()
                if (centerX < 0 || centerY < 0 ||
                    centerX >= screen.width || centerY >= screen.height) return null
                return PointF(centerX.toFloat(), centerY.toFloat())
            } finally {
                homography.release()
            }
        } catch (_: Throwable) {
            return null
        } finally {
            screenRgba.release()
            targetRgba.release()
            screenGray.release()
            targetGray.release()
            screenKeys.release()
            targetKeys.release()
            screenDescriptors.release()
            targetDescriptors.release()
            emptyMask.release()
            homographyMask.release()
            sourcePoints.release()
            destinationPoints.release()
            corners.release()
            mappedCorners.release()
            knn.forEach { it.release() }
        }
    }
}
